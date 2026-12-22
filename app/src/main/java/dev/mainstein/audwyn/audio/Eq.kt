package dev.mainstein.audwyn.audio

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
enum class FilterType { PEAK, LOW_SHELF, HIGH_SHELF }

/** The ear a filter plays in. */
@Serializable
enum class FilterChannel { BOTH, LEFT, RIGHT }

/** One parametric filter. Values are clamped on creation so stored or imported data can't produce NaNs. */
@Serializable
data class EqFilter(val type: FilterType, val freq: Float, val gain: Float, val q: Float, val on: Boolean = true, val channel: FilterChannel = FilterChannel.BOTH) {
    fun sanitized() = EqFilter(
        type,
        if (freq.isNaN()) 1000f else freq.coerceIn(MIN_FREQ, MAX_FREQ),
        if (gain.isNaN()) 0f else gain.coerceIn(-MAX_GAIN, MAX_GAIN),
        if (q.isNaN()) 1f else q.coerceIn(MIN_Q, MAX_Q),
        on,
        channel,
    )

    /** b0..b2, a0..a2: the same for every frequency, so a graph works them out once. Volatile publishes the array safely. */
    @kotlinx.serialization.Transient @Volatile private var biquad: DoubleArray? = null

    private fun coefficients(): DoubleArray {
        val a = 10.0.pow(gain / 40.0)
        val w0 = 2 * PI * freq / SAMPLE_RATE
        val alpha = sin(w0) / (2 * q)
        val c = cos(w0)
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        when (type) {
            FilterType.PEAK -> {
                b0 = 1 + alpha * a; b1 = -2 * c; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * c; a2 = 1 - alpha / a
            }
            FilterType.LOW_SHELF -> {
                val s = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) - (a - 1) * c + s); b1 = 2 * a * ((a - 1) - (a + 1) * c); b2 = a * ((a + 1) - (a - 1) * c - s)
                a0 = (a + 1) + (a - 1) * c + s; a1 = -2 * ((a - 1) + (a + 1) * c); a2 = (a + 1) + (a - 1) * c - s
            }
            FilterType.HIGH_SHELF -> {
                val s = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) + (a - 1) * c + s); b1 = -2 * a * ((a - 1) + (a + 1) * c); b2 = a * ((a + 1) + (a - 1) * c - s)
                a0 = (a + 1) - (a - 1) * c + s; a1 = 2 * ((a - 1) - (a + 1) * c); a2 = (a + 1) - (a - 1) * c - s
            }
        }
        return doubleArrayOf(b0, b1, b2, a0, a1, a2)
    }

    /** Gain in dB of this filter at [f] Hz (RBJ audio EQ cookbook, evaluated at [SAMPLE_RATE]). */
    fun responseDb(f: Double): Double {
        if (!on) return 0.0
        val k = biquad ?: coefficients().also { biquad = it }
        val b0 = k[0]; val b1 = k[1]; val b2 = k[2]; val a0 = k[3]; val a1 = k[4]; val a2 = k[5]
        val w = 2 * PI * f / SAMPLE_RATE
        val cw = cos(w); val c2w = cos(2 * w); val sw = sin(w); val s2w = sin(2 * w)
        val nr = b0 + b1 * cw + b2 * c2w; val ni = -(b1 * sw + b2 * s2w)
        val dr = a0 + a1 * cw + a2 * c2w; val di = -(a1 * sw + a2 * s2w)
        val mag2 = (nr * nr + ni * ni) / (dr * dr + di * di)
        return 10 * log10(mag2.coerceAtLeast(1e-12))
    }

    companion object {
        const val SAMPLE_RATE = 48000.0
        const val MIN_FREQ = 20f
        const val MAX_FREQ = 20000f
        const val MAX_GAIN = 24f
        const val MIN_Q = 0.1f
        const val MAX_Q = 12f
    }
}

/** A complete EQ: parametric filters plus a preamp, optionally with a personal hearing correction on top. */
@Serializable
data class EqCurve(
    val preamp: Float = 0f,
    val filters: List<EqFilter> = emptyList(),
    /** Slope around 1 kHz in dB per octave, on top of the filters (see [Tilt]). */
    val tilt: Float = 0f,
) {
    /** Every gain (and the preamp) times [k] in 0..1: a gentler version of the same curve. */
    fun scaled(k: Float): EqCurve {
        val f = if (k.isFinite()) k.coerceIn(0f, 1f) else 1f
        if (f == 1f) return this
        return EqCurve(preamp * f, filters.map { it.copy(gain = it.gain * f) }, tilt * f)
    }

    fun sanitized() = EqCurve((if (preamp.isNaN()) 0f else preamp).coerceIn(-EqFilter.MAX_GAIN, EqFilter.MAX_GAIN), filters.take(MAX_FILTERS).map { it.sanitized() }, Tilt.clean(tilt))

    /** Gain in dB at [f] Hz in one ear. BOTH is what the two share, without the filters made for one ear. */
    fun responseDb(f: Double, channel: FilterChannel = FilterChannel.BOTH): Double =
        filters.sumOf { if (it.channel == FilterChannel.BOTH || it.channel == channel) it.responseDb(f) else 0.0 } + Tilt.db(tilt, f)

    /** The middle between the two ears, for formats and editors that know only one curve. */
    fun averageDb(f: Double): Double = if (split) (responseDb(f, FilterChannel.LEFT) + responseDb(f, FilterChannel.RIGHT)) / 2 else responseDb(f)

    /** Whether any filter is for one ear only. */
    val split: Boolean get() = filters.any { it.channel != FilterChannel.BOTH }

    companion object {
        const val MAX_FILTERS = 20
        val FLAT = EqCurve()
    }
}

/** One slope over the whole range, pivoting at 1 kHz: brighter above and leaner below, or the other way round. */
object Tilt {
    /** Steepest slope, in dB per octave. */
    const val RANGE = 1.5f

    fun clean(tilt: Float): Float = if (tilt.isFinite()) tilt.coerceIn(-RANGE, RANGE) else 0f

    fun db(tilt: Float, f: Double): Double {
        val t = clean(tilt)
        return if (t == 0f || !(f > 0.0) || f.isInfinite()) 0.0 else t * log2(f / 1000.0)
    }

    /** The largest boost it causes between 20 Hz and 20 kHz. */
    fun boost(tilt: Float): Float = maxOf(db(tilt, 20.0), db(tilt, 20_000.0)).toFloat()

    /**
     * Nearly the same slope from ordinary filters, for text formats that have no tilt: a staircase of wide high
     * shelves two octaves apart, and the offset in dB that puts 1 kHz back at zero.
     */
    fun filters(tilt: Float): Pair<List<EqFilter>, Float> {
        val t = clean(tilt)
        if (t == 0f) return emptyList<EqFilter>() to 0f
        val shelves = STEPS.map { EqFilter(FilterType.HIGH_SHELF, it, 2 * t, SHELF_Q) }
        return shelves to -shelves.sumOf { it.responseDb(1000.0) }.toFloat()
    }

    private val STEPS = listOf(31.25f, 125f, 500f, 2000f, 8000f)
    private const val SHELF_Q = 0.5f
}

/** Log-spaced band edges shared by the audio engine and the graphs. */
object Bands {
    const val COUNT = 40

    /** Upper cutoff of each band, as DynamicsProcessing expects. */
    val cutoffs: FloatArray = FloatArray(COUNT) { i -> (20.0 * 1000.0.pow((i + 1).toDouble() / COUNT)).toFloat() }

    /** Geometric centre of each band, where the curve is sampled. */
    val centers: DoubleArray = DoubleArray(COUNT) { i -> 20.0 * 1000.0.pow((i + 0.5) / COUNT) }

    /** [curve] at the band centres, before any limit. */
    fun response(curve: EqCurve, channel: FilterChannel = FilterChannel.BOTH): FloatArray = FloatArray(COUNT) { i -> curve.responseDb(centers[i], channel).toFloat() }

    /** Band gains from a [response] plus an optional per-band [extra] correction, kept within range. */
    fun gains(response: FloatArray, extra: FloatArray? = null): FloatArray = FloatArray(COUNT) { i ->
        (response[i] + (extra?.getOrNull(i) ?: 0f)).coerceIn(-EqFilter.MAX_GAIN, EqFilter.MAX_GAIN)
    }

    fun gains(curve: EqCurve, extra: FloatArray? = null): FloatArray = gains(response(curve), extra)
}
