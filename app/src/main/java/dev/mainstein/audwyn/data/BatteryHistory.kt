package dev.mainstein.audwyn.data

import android.content.Context
import dev.mainstein.audwyn.bt.AirPodsControl
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.Headset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/**
 * One battery reading: seconds since the epoch, the lowest level the headset reported then, and what that level is
 * [of]: 1 the left earbud, 2 the right, 3 both, 4 a headset with a single battery, 0 what Android itself reads. AirPods'
 * broadcasts, which only know tens, count ten higher.
 */
@Serializable
data class BatterySample(val t: Long, val level: Int, val of: Int = 0)

/** Pure logic over one headset's samples, oldest first. */
object BatteryMath {
    const val KEEP_SECONDS = 48L * 3600
    const val MAX_SAMPLES = 600
    /** How often a level that doesn't change is written down again. */
    const val REPEAT_SECONDS = 600L
    private const val MIN_SPAN_SECONDS = 15L * 60
    private const val MIN_DROP = 3

    /** The headset's level for the history and what it is of: the lower earbud, or the single battery. The case doesn't count. */
    fun reading(h: Headset): Pair<Int, Int>? {
        val b = h.brand
        // Android's own reading is often rounded to tens. While the controls are still connecting, a better one is on its way.
        val rough = b?.protocol == AirPodsParser.PROTOCOL || b?.protocol == AirPodsControl.NAME && h.lost
        if ((b == null || rough) && h.linking) return null
        val (level, of) = when {
            b?.left != null && b.right != null -> minOf(b.left, b.right) to 3
            b?.left != null -> b.left to 1
            b?.right != null -> b.right to 2
            b?.single != null -> b.single to 4
            else -> (h.battery ?: return null) to 0
        }
        return if (level in 0..100) level to (if (rough && of != 0) of + 10 else of) else null
    }

    /** Adds a reading when it changed, or every ten minutes, and drops what is too old or too many. */
    fun add(samples: List<BatterySample>, now: Long, level: Int, of: Int = 0): List<BatterySample> {
        val last = samples.lastOrNull()
        if (last != null && last.level == level && last.of == of && now - last.t in 0 until REPEAT_SECONDS) return samples
        // The clock was set back a little: wait until it catches up. By more, it was wrong before and the readings from then
        // would hold up every new one, for as long as the clock was ahead.
        if (last != null && now < last.t && last.t - now < REPEAT_SECONDS) return samples
        val kept = samples.filter { now - it.t in 0..KEEP_SECONDS } + BatterySample(now, level, of)
        return if (kept.size > MAX_SAMPLES) kept.takeLast(MAX_SAMPLES) else kept
    }

    /**
     * Minutes until empty, from the slope of the current discharge: the samples since the level last went up.
     * Null until there are at least fifteen minutes and a few percent of drop to go by.
     */
    fun minutesLeft(readings: List<BatterySample>, now: Long): Int? {
        // Only levels of the same earbuds compare: with one in the case, the other's level would read as a jump.
        val samples = readings.filter { it.of == readings.last().of }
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
class BatteryHistory internal constructor(dir: File, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val store = JsonStore(
        File(dir, "battery.json"), MapSerializer(String.serializer(), ListSerializer(BatterySample.serializer())), "BatteryHistory",
        empty = { emptyMap() },
        clean = { m -> m.filterValues { it.size <= BatteryMath.MAX_SAMPLES }.mapValues { (_, v) -> v.filter { it.level in 0..100 }.sortedBy { it.t } } },
        async = true, dispatcher = dispatcher,
    )
    val all: StateFlow<Map<String, List<BatterySample>>> = store.state

    fun record(address: String, level: Int, now: Long = System.currentTimeMillis() / 1000, of: Int = 0) = store.update { before ->
        val list = before[address].orEmpty()
        val next = BatteryMath.add(list, now, level, of)
        val map = if (next === list) before else before + (address to next)
        // Only the most recently used headsets are kept.
        if (map.size <= MAX_DEVICES) map
        else map.entries.sortedByDescending { it.value.lastOrNull()?.t ?: 0 }.take(MAX_DEVICES).associate { it.key to it.value }
    }

    fun forget(address: String) = store.update { it - address }

    companion object {
        private const val MAX_DEVICES = 8
        @Volatile private var instance: BatteryHistory? = null
        fun get(context: Context): BatteryHistory = instance ?: synchronized(this) {
            instance ?: BatteryHistory(context.applicationContext.filesDir).also { instance = it }
        }
    }
}
