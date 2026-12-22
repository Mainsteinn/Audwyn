package dev.mainstein.audwyn.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.mainstein.audwyn.bt.Headset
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

/** One battery reading: seconds since the epoch and the lowest level the headset reported then. */
@Serializable
data class BatterySample(val t: Long, val level: Int)

/** Pure logic over one headset's samples, oldest first. */
object BatteryMath {
    const val KEEP_SECONDS = 48L * 3600
    const val MAX_SAMPLES = 600
    private const val MIN_SPAN_SECONDS = 15L * 60
    private const val MIN_DROP = 3

    /** The headset's level for the history: the lower earbud, or the single battery. The case doesn't count. */
    fun levelOf(h: Headset): Int? {
        val b = h.brand
        val buds = listOfNotNull(b?.left, b?.right)
        return (if (buds.isNotEmpty()) buds.min() else b?.single ?: h.battery)?.takeIf { it in 0..100 }
    }

    /** Adds a reading when it changed, or every ten minutes, and drops what is too old or too many. */
    fun add(samples: List<BatterySample>, now: Long, level: Int): List<BatterySample> {
        val last = samples.lastOrNull()
        if (last != null && last.level == level && now - last.t < 600) return samples
        if (last != null && now < last.t) return samples
        val kept = samples.filter { now - it.t <= KEEP_SECONDS } + BatterySample(now, level)
        return if (kept.size > MAX_SAMPLES) kept.takeLast(MAX_SAMPLES) else kept
    }

    /**
     * Minutes until empty, from the slope of the current discharge: the samples since the level last went up.
     * Null until there are at least fifteen minutes and a few percent of drop to go by.
     */
    fun minutesLeft(samples: List<BatterySample>, now: Long): Int? {
        if (samples.size < 3) return null
        var start = samples.lastIndex
        while (start > 0 && samples[start - 1].level >= samples[start].level &&
            // Readings stop when the headset disconnects: a gap of more than an hour ends the run.
            samples[start].t - samples[start - 1].t <= 3600 && now - samples[start - 1].t <= 12 * 3600) start--
        val run = samples.subList(start, samples.size)
        if (run.size < 3) return null
        if (run.last().t - run.first().t < MIN_SPAN_SECONDS || run.first().level - run.last().level < MIN_DROP) return null
        val n = run.size.toDouble()
        val mt = run.sumOf { it.t.toDouble() } / n
        val ml = run.sumOf { it.level.toDouble() } / n
        val cov = run.sumOf { (it.t - mt) * (it.level - ml) }
        val varT = run.sumOf { (it.t - mt) * (it.t - mt) }
        if (varT <= 0.0) return null
        val perSecond = cov / varT
        if (perSecond >= 0) return null
        val minutes = run.last().level / -perSecond / 60.0
        return minutes.takeIf { it.isFinite() && it in 1.0..(7 * 24 * 60.0) }?.toInt()
    }
}

/** Battery readings per headset over the last two days, in app-private storage, for the graph and the estimate. */
class BatteryHistory private constructor(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "battery.json"))
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val _all = MutableStateFlow(load())
    val all: StateFlow<Map<String, List<BatterySample>>> = _all.asStateFlow()

    init {
        scope.launch { for (u in dirty) save(_all.value) }
    }

    @Synchronized fun record(address: String, level: Int, now: Long = System.currentTimeMillis() / 1000) {
        val before = _all.value
        val list = before[address].orEmpty()
        val next = BatteryMath.add(list, now, level)
        if (next === list) return
        // Only the most recently used headsets are kept.
        var map = before + (address to next)
        if (map.size > MAX_DEVICES) map = map.entries.sortedByDescending { it.value.lastOrNull()?.t ?: 0 }.take(MAX_DEVICES).associate { it.key to it.value }
        _all.value = map
        dirty.trySend(Unit)
    }

    @Synchronized fun forget(address: String) {
        _all.value = _all.value - address
        dirty.trySend(Unit)
    }

    private fun load(): Map<String, List<BatterySample>> = try {
        if (!file.baseFile.exists()) emptyMap()
        else json.decodeFromString<Map<String, List<BatterySample>>>(file.readFully().decodeToString())
            .filterValues { it.size <= BatteryMath.MAX_SAMPLES }
            .mapValues { (_, v) -> v.filter { it.level in 0..100 }.sortedBy { it.t } }
    } catch (e: Exception) {
        Log.w(TAG, "Battery history unreadable, starting fresh", e)
        emptyMap()
    }

    private fun save(map: Map<String, List<BatterySample>>) {
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(map).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Log.w(TAG, "Saving battery history failed", e)
        }
    }

    companion object {
        private const val TAG = "BatteryHistory"
        private const val MAX_DEVICES = 8
        @Volatile private var instance: BatteryHistory? = null
        fun get(context: Context): BatteryHistory = instance ?: synchronized(this) {
            instance ?: BatteryHistory(context.applicationContext).also { instance = it }
        }
    }
}
