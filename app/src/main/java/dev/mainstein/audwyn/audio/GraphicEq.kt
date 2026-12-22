package dev.mainstein.audwyn.audio

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The simple 10-band view of a custom curve: one peak filter per octave, 31 Hz to 16 kHz. A curve made here edits
 * exactly; any other curve (AutoEq, imported, parametric) is approximated by solving for the band gains that best
 * reproduce its response at the band centres.
 */
object GraphicEq {
    val FREQS = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    const val Q = 1.41f
    const val RANGE = 12f

    fun curve(gains: FloatArray, preamp: Float = 0f): EqCurve =
        EqCurve(preamp, FREQS.indices.map { EqFilter(FilterType.PEAK, FREQS[it], snap(gains.getOrElse(it) { 0f }), Q) }).sanitized()

    /** The band gains when [c] is already a 10-band curve, else null. */
    fun exact(c: EqCurve): FloatArray? {
        if (c.filters.size != FREQS.size || c.split) return null
        c.filters.forEachIndexed { i, f ->
            if (f.type != FilterType.PEAK || !f.on || abs(f.freq - FREQS[i]) > 0.5f || abs(f.q - Q) > 0.01f) return null
        }
        return FloatArray(FREQS.size) { c.filters[it].gain }
    }

    /** Band gains for any curve: exact when possible, otherwise fitted to its response. */
    fun gainsOf(c: EqCurve): FloatArray {
        exact(c)?.let { return it }
        val target = DoubleArray(FREQS.size) { c.averageDb(FREQS[it].toDouble()) }
        val g = FloatArray(FREQS.size) { target[it].toFloat().coerceIn(-RANGE, RANGE) }
        // Neighbouring bands overlap, so correct the guess a few times against the response it produces.
        repeat(6) {
            val now = curve(g, 0f)
            for (i in g.indices) {
                val err = target[i] - now.responseDb(FREQS[i].toDouble())
                g[i] = (g[i] + 0.7f * err.toFloat()).coerceIn(-RANGE, RANGE)
            }
        }
        return FloatArray(g.size) { snap(g[it]) }
    }

    fun snap(v: Float) = ((v * 2).roundToInt() / 2f).coerceIn(-RANGE, RANGE)

    /** Starting points for a custom curve, as band gains. */
    val TEMPLATES: List<Pair<String, FloatArray>> = listOf(
        "Flat" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Bass boost" to floatArrayOf(6f, 5f, 3.5f, 1.5f, 0f, 0f, 0f, 0f, 0f, 0f),
        "V-shape" to floatArrayOf(5f, 4f, 2f, 0f, -1.5f, -1.5f, 0f, 2f, 3.5f, 4f),
        "Vocal" to floatArrayOf(-2f, -1.5f, -1f, 0f, 1.5f, 3f, 3f, 2f, 0f, -1f),
        "Bright" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 2.5f, 4f, 4.5f),
        "Warm" to floatArrayOf(3f, 3f, 2f, 1f, 0f, 0f, -0.5f, -1.5f, -2f, -2.5f),
        "Podcast" to floatArrayOf(-4f, -3f, -1.5f, 0f, 1.5f, 2.5f, 3f, 2f, 0f, -2f),
        "Low volume" to floatArrayOf(5f, 4f, 2f, 0f, 0f, 0f, 0f, 1.5f, 3f, 3.5f),
        "Less harsh" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, -1f, -2.5f, -3.5f, -4f),
        "Gaming" to floatArrayOf(-3f, -2f, -1f, 0f, 0f, 1f, 3f, 4f, 2f, 0f),
    )
}
