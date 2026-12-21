package dev.mainstein.audwyn.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One day of listening, in seconds: per app (package name) and per headset (profile key).
 * Only durations are kept, never what was played.
 */
@Serializable
data class ListeningDay(
    val day: Long,
    val apps: Map<String, Long> = emptyMap(),
    val headsets: Map<String, Long> = emptyMap(),
) {
    val total: Long get() = apps.values.sum()
}

/** Pure logic over the days, oldest first; testable without Android. */
object ListeningMath {
    const val KEEP_DAYS = 30
    const val MAX_APPS = 40
    const val MAX_HEADSETS = 12
    /** A single report longer than this is a clock jump or a stuck player, not listening. */
    const val MAX_STEP = 6L * 3600

    fun add(days: List<ListeningDay>, day: Long, pkg: String, headset: String, seconds: Long): List<ListeningDay> {
        if (seconds <= 0 || seconds > MAX_STEP || pkg.isEmpty() || pkg.length > 200 || headset.length > 200) return days
        val old = days.firstOrNull { it.day == day } ?: ListeningDay(day)
        var apps = old.apps + (pkg to (old.apps[pkg] ?: 0) + seconds)
        if (apps.size > MAX_APPS) apps = apps.entries.sortedByDescending { it.value }.take(MAX_APPS).associate { it.key to it.value }
        var sets = old.headsets + (headset to (old.headsets[headset] ?: 0) + seconds)
        if (sets.size > MAX_HEADSETS) sets = sets.entries.sortedByDescending { it.value }.take(MAX_HEADSETS).associate { it.key to it.value }
        val next = old.copy(apps = apps, headsets = sets)
        return (days.filter { it.day != day } + next).filter { day - it.day < KEEP_DAYS && it.day <= day }.sortedBy { it.day }
    }

    /** The last [count] days up to [today], zero-filled, oldest first. */
    fun window(days: List<ListeningDay>, today: Long, count: Int): List<ListeningDay> =
        (today - count + 1..today).map { d -> days.firstOrNull { it.day == d } ?: ListeningDay(d) }

    fun byApp(days: List<ListeningDay>): List<Pair<String, Long>> =
        days.flatMap { it.apps.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
            .entries.sortedByDescending { it.value }.map { it.key to it.value }

    fun byHeadset(days: List<ListeningDay>): List<Pair<String, Long>> =
        days.flatMap { it.headsets.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
            .entries.sortedByDescending { it.value }.map { it.key to it.value }

    /** Local calendar day number, so a day starts at the user's midnight. */
    fun dayOf(millis: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long =
        Math.floorDiv(millis + zone.getOffset(millis), 86_400_000L)
}

/** Listening time per day over the last 30 days, in app-private storage. Nothing leaves the phone. */
class ListeningLog private constructor(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "listening.json"))
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val _days = MutableStateFlow(load())
    val days: StateFlow<List<ListeningDay>> = _days.asStateFlow()

    init {
        scope.launch { for (u in dirty) save(_days.value) }
    }

    @Synchronized
    fun add(pkg: String, headset: String, seconds: Long, now: Long = System.currentTimeMillis()) {
        val next = ListeningMath.add(_days.value, ListeningMath.dayOf(now), pkg, headset, seconds)
        if (next === _days.value) return
        _days.value = next
        dirty.trySend(Unit)
    }

    @Synchronized
    fun clear() {
        _days.value = emptyList()
        dirty.trySend(Unit)
    }

    private fun load(): List<ListeningDay> = try {
        if (!file.baseFile.exists()) emptyList()
        else json.decodeFromString<List<ListeningDay>>(file.readFully().decodeToString())
            .take(ListeningMath.KEEP_DAYS * 2)
            .map { d -> d.copy(apps = d.apps.filterValues { it in 0..86_400 }, headsets = d.headsets.filterValues { it in 0..86_400 }) }
            .let { list -> val today = ListeningMath.dayOf(System.currentTimeMillis()); list.filter { today - it.day < ListeningMath.KEEP_DAYS } }
            .sortedBy { it.day }
    } catch (e: Exception) {
        Log.w(TAG, "Listening log unreadable, starting fresh", e)
        emptyList()
    }

    private fun save(list: List<ListeningDay>) {
        if (list.isEmpty()) { file.delete(); return }
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(list).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Log.w(TAG, "Saving listening log failed", e)
        }
    }

    companion object {
        private const val TAG = "ListeningLog"
        @Volatile private var instance: ListeningLog? = null
        fun get(context: Context): ListeningLog = instance ?: synchronized(this) {
            instance ?: ListeningLog(context.applicationContext).also { instance = it }
        }
    }
}
