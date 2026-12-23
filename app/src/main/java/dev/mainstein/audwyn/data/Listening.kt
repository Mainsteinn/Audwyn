package dev.mainstein.audwyn.data

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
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
    /** Stands for players that can't be told apart. */
    const val OTHER = "other"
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
        // Later days stay: they are real when the clock was only set back for a while, as after an empty battery.
        return (days.filter { it.day != day } + next).filter { day - it.day < KEEP_DAYS }.sortedBy { it.day }.takeLast(KEEP_DAYS * 2)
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
class ListeningLog internal constructor(dir: File, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val store = JsonStore(
        File(dir, "listening.json"), ListSerializer(ListeningDay.serializer()), "ListeningLog",
        empty = { emptyList() }, clean = ::checked, isEmpty = { it.isEmpty() },
        async = true, dispatcher = dispatcher,
    )
    val days: StateFlow<List<ListeningDay>> = store.state

    fun add(pkg: String, headset: String, seconds: Long, now: Long = System.currentTimeMillis()) =
        store.update { ListeningMath.add(it, ListeningMath.dayOf(now), pkg, headset, seconds) }

    fun clear() = store.update { emptyList() }

    companion object {
        private fun checked(list: List<ListeningDay>): List<ListeningDay> {
            val today = ListeningMath.dayOf(System.currentTimeMillis())
            return list.sortedBy { it.day }.takeLast(ListeningMath.KEEP_DAYS * 2)
                .map { d -> d.copy(apps = d.apps.filterValues { it in 0..86_400 }, headsets = d.headsets.filterValues { it in 0..86_400 }) }
                .filter { today - it.day < ListeningMath.KEEP_DAYS }
        }

        @Volatile private var instance: ListeningLog? = null
        fun get(context: Context): ListeningLog = instance ?: synchronized(this) {
            instance ?: ListeningLog(context.applicationContext.filesDir).also { instance = it }
        }
    }
}
