package dev.mainstein.audwyn.audio

import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/** Fine-tuning helpers for the custom EQ editor. Every result is sanitized, so the UI can't produce bad values. */
object EqEdit {
    /** One step of frequency: 1 Hz in the bass, growing with frequency so a step stays a similar fraction of an octave. */
    fun freqStep(f: Float): Float = when {
        f < 200f -> 1f
        f < 1000f -> 5f
        f < 5000f -> 10f
        else -> 50f
    }

    fun stepFreq(f: Float, dir: Int): Float {
        val step = freqStep(if (dir < 0) f - 0.5f else f)
        return next(f, step, dir).coerceIn(EqFilter.MIN_FREQ, EqFilter.MAX_FREQ)
    }

    fun stepGain(g: Float, dir: Int): Float = round1(g + dir * 0.1f).coerceIn(-EqFilter.MAX_GAIN, EqFilter.MAX_GAIN)

    fun qStep(q: Float): Float = if (q < 2f) 0.01f else 0.1f

    fun stepQ(q: Float, dir: Int): Float {
        val s = qStep(if (dir < 0) q - 0.001f else q)
        return (next(q, s, dir) * 100).roundToInt().div(100f).coerceIn(EqFilter.MIN_Q, EqFilter.MAX_Q)
    }

    fun stepPreamp(p: Float, dir: Int): Float = round1(p + dir * 0.1f).coerceIn(-EqFilter.MAX_GAIN, 0f)

    /** The preamp that just keeps the curve's loudest boost, in either ear, from clipping. */
    fun autoPreamp(curve: EqCurve): Float {
        var peak = 0.0
        for (i in 0..240) {
            val f = 20.0 * 1000.0.pow(i / 240.0)
            peak = maxOf(peak, curve.responseDb(f, FilterChannel.LEFT), curve.responseDb(f, FilterChannel.RIGHT))
        }
        if (peak <= 0.0) return 0f
        return -(ceil(peak * 10) / 10).toFloat().coerceAtMost(EqFilter.MAX_GAIN)
    }

    /** Bandwidth in octaves of a peak filter with this Q (RBJ definition). */
    fun octaves(q: Float): Double {
        val x = 1.0 / (2.0 * q)
        return 2.0 / ln(2.0) * asinh(x)
    }

    /** Whether [b] is [a] with a single value moved, as a slider or a held button does. */
    fun slight(a: EqCurve, b: EqCurve): Boolean = a.filters.size == b.filters.size &&
        a.filters.indices.count { a.filters[it] != b.filters[it] } + (if (a.preamp != b.preamp) 1 else 0) <= 1

    fun sortByFreq(curve: EqCurve) = curve.copy(filters = curve.filters.sortedBy { it.freq })

    /** Reads what the user typed: accepts a comma decimal and, for frequency, a "k" suffix ("2.5k"). Null if unusable. */
    fun parse(text: String, allowKilo: Boolean = false): Float? {
        var t = text.trim().replace(',', '.').lowercase().removeSuffix("hz").removeSuffix("db").trim()
        var mul = 1f
        if (allowKilo && t.endsWith("k")) { mul = 1000f; t = t.dropLast(1).trim() }
        if (t.isEmpty() || t.length > 12) return null
        val v = t.toFloatOrNull() ?: return null
        return (v * mul).takeIf { it.isFinite() }
    }

    /** The next multiple of [step] above (dir > 0) or below [v], so off-grid values land on the grid. */
    private fun next(v: Float, step: Float, dir: Int): Float {
        val k = v / step
        val eps = 1e-3f
        return if (dir > 0) (floor(k + eps) + 1) * step else (ceil(k - eps) - 1) * step
    }

    fun round1(v: Float) = (v * 10).roundToInt() / 10f
}
