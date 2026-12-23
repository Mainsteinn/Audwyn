package dev.mainstein.audwyn.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale
import kotlin.math.pow

/**
 * Text formats other EQ apps use. Export: Equalizer APO / AutoEq "ParametricEQ" (also read by Peace, Poweramp,
 * Wavelet's parametric import and many others) and AutoEq "GraphicEQ" (Wavelet, Equalizer APO's graphic EQ).
 * Import: both of them and Poweramp Equalizer's JSON presets. Input is untrusted text, so its size, line count and every value are bounded.
 */
object EqText {
    const val MAX_CHARS = 64 * 1024

    /**
     * One headset's sound as readable text: '#' lines describe it, the rest is the parametric curve (bass and treble
     * included), so the text imports anywhere Equalizer APO text does, Audwyn too.
     */
    fun profileText(name: String, model: String?, preset: String, bass: Float, treble: Float, balance: Float, curve: EqCurve, tilt: Float = curve.tilt): String = buildString {
        append("# Audwyn sound profile\n")
        append("# Headset: ").append(name.replace('\n', ' ')).append('\n')
        model?.let { append("# Model: ").append(it.replace('\n', ' ')).append('\n') }
        append("# Preset: ").append(preset.replace('\n', ' ')).append('\n')
        append("# Bass ").append(num(bass)).append(" dB, treble ").append(num(treble)).append(" dB")
        if (balance != 0f) append(", balance ").append(if (balance > 0) "right " else "left ").append(num(kotlin.math.abs(balance))).append(" dB")
        append('\n')
        if (tilt != 0f) append("# Tilt ").append(String.format(Locale.ROOT, "%.2f", tilt)).append(" dB/octave\n")
        append(toParametric(curve))
    }

    /** The format has no tilt, so that goes in as a few wide shelves. */
    fun toParametric(curve: EqCurve): String = buildString {
        val (shelves, offset) = Tilt.filters(curve.tilt)
        append("Preamp: ").append(num(curve.preamp + offset)).append(" dB\n")
        // Equalizer APO applies a "Channel:" line to everything below it. A curve for both ears needs none.
        var channel = FilterChannel.BOTH
        (curve.filters + shelves).forEachIndexed { i, f ->
            if (f.channel != channel) {
                channel = f.channel
                append("Channel: ").append(when (channel) { FilterChannel.BOTH -> "all"; FilterChannel.LEFT -> "L"; FilterChannel.RIGHT -> "R" }).append('\n')
            }
            val type = when (f.type) { FilterType.PEAK -> "PK"; FilterType.LOW_SHELF -> "LSC"; FilterType.HIGH_SHELF -> "HSC" }
            append("Filter ").append(i + 1).append(if (f.on) ": ON " else ": OFF ").append(type)
                .append(" Fc ").append(f.freq.toInt()).append(" Hz Gain ").append(num(f.gain)).append(" dB Q ")
                .append(String.format(Locale.ROOT, "%.2f", f.q)).append('\n')
        }
    }

    /** The curve (with its preamp) sampled at 127 log-spaced points, like AutoEq's GraphicEQ.txt. One curve only: ears that differ are averaged. */
    fun toGraphic(curve: EqCurve): String {
        val n = 127
        return "GraphicEQ: " + (0 until n).joinToString("; ") { i ->
            val f = 20.0 * 1000.0.pow(i / (n - 1.0))
            "${f.toInt()} ${num((curve.averageDb(f) + curve.preamp).toFloat())}"
        }
    }

    /** Reads any of the formats above; null when the text has no usable filter. Filters beyond the app's limit are dropped. */
    fun parse(text: String): EqCurve? {
        if (text.length > MAX_CHARS) return null
        // Windows editors put a mark at the start, which would hide the first line.
        val json = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (json.startsWith('{') || json.startsWith('[')) return parsePoweramp(json)
        parseGraphic(json)?.let { return it }
        var preamp = 0f
        // A preamp for one ear: the lower one goes to both, which is always safe from clipping.
        var earPreamp = 0f
        // Null while the lines are for speakers headphones don't have.
        var channel: FilterChannel? = FilterChannel.BOTH
        val filters = ArrayList<EqFilter>()
        for (raw in json.lineSequence().take(500)) {
            val line = raw.trim()
            if (line.startsWith("Channel:", ignoreCase = true)) { channel = channelOf(line.substringAfter(':')); continue }
            val ear = channel ?: continue
            if (line.startsWith("Preamp:", ignoreCase = true)) {
                NUMBER.find(points(line.substringAfter(':')))?.value?.toFloatOrNull()?.let {
                    if (it.isFinite()) { if (ear == FilterChannel.BOTH) preamp = it else earPreamp = minOf(earPreamp, it) }
                }
                continue
            }
            val m = FILTER.find(points(line)) ?: continue
            val on = m.groupValues[1].equals("ON", ignoreCase = true)
            val type = when (m.groupValues[2].uppercase()) {
                "PK", "PEQ" -> FilterType.PEAK
                "LSC", "LS", "LSQ" -> FilterType.LOW_SHELF
                "HSC", "HS", "HSQ" -> FilterType.HIGH_SHELF
                else -> continue
            }
            val fc = m.groupValues[3].toFloatOrNull() ?: continue
            val gain = m.groupValues[4].toFloatOrNull() ?: continue
            val q = m.groupValues[5].takeIf { it.isNotEmpty() }?.toFloatOrNull() ?: if (type == FilterType.PEAK) 1f else 0.71f
            if (!fc.isFinite() || !gain.isFinite() || !q.isFinite() || q <= 0f) continue
            filters += EqFilter(type, fc, gain, q, on, ear).sanitized()
            if (filters.size == EqCurve.MAX_FILTERS) break
        }
        if (filters.isEmpty()) return null
        return EqCurve(preamp + earPreamp, filters).sanitized()
    }

    /** Equalizer APO's channel list: names or positions, of which only left and right mean something here. */
    private fun channelOf(names: String): FilterChannel? {
        val all = names.trim().take(100).uppercase(Locale.ROOT).split(' ', ',', '\t').filter { it.isNotEmpty() }
        val left = all.any { it == "L" || it == "1" || it == "ALL" }
        val right = all.any { it == "R" || it == "2" || it == "ALL" }
        return when { left && right -> FilterChannel.BOTH; left -> FilterChannel.LEFT; right -> FilterChannel.RIGHT; else -> null }
    }

    /**
     * A preset exported by Poweramp Equalizer: one object, or a list of which the first usable one is taken. The format
     * isn't documented; these meanings come from exported files and other apps that read them.
     */
    private fun parsePoweramp(text: String): EqCurve? = runCatching {
        val root = Json.parseToJsonElement(text)
        val presets = if (root is JsonArray) root.asSequence().take(MAX_PRESETS) else sequenceOf(root)
        presets.firstNotNullOfOrNull { (it as? JsonObject)?.let(::powerampPreset) }
    }.getOrNull()

    private fun powerampPreset(preset: JsonObject): EqCurve? {
        fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        val filters = (preset["bands"] as? JsonArray ?: return null).asSequence().take(500).mapNotNull { item ->
            val band = item as? JsonObject ?: return@mapNotNull null
            val gain = band.text("gain")?.toFloatOrNull() ?: return@mapNotNull null
            val type = when (band.text("type")?.uppercase(Locale.ROOT)?.filter { it.isLetterOrDigit() }) {
                "3", "PEAK", "PEAKING", "PK", "BELL" -> FilterType.PEAK
                "4", "LOWSHELF", "LS", "LSC" -> FilterType.LOW_SHELF
                "5", "HIGHSHELF", "HS", "HSC" -> FilterType.HIGH_SHELF
                // Every export starts with the Bass and Treble knobs, 0 and 1, which stay at 0 dB unless turned.
                "0" -> if (gain == 0f) return@mapNotNull null else FilterType.LOW_SHELF
                "1" -> if (gain == 0f) return@mapNotNull null else FilterType.HIGH_SHELF
                else -> return@mapNotNull null
            }
            val freq = band.text("frequency")?.toFloatOrNull() ?: return@mapNotNull null
            val q = if ("q" in band) band.text("q")?.toFloatOrNull() ?: return@mapNotNull null else if (type == FilterType.PEAK) 1f else 0.71f
            if (!freq.isFinite() || freq <= 0f || !gain.isFinite() || !q.isFinite() || q <= 0f) return@mapNotNull null
            val channel = when (band.text("channels")) { "1" -> FilterChannel.LEFT; "2" -> FilterChannel.RIGHT; else -> FilterChannel.BOTH }
            EqFilter(type, freq, gain, q, band.text("enabled") != "false", channel).sanitized()
        }.take(EqCurve.MAX_FILTERS).toList()
        if (filters.isEmpty()) return null
        return EqCurve(preset.text("preamp")?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f, filters).sanitized()
    }

    private const val MAX_PRESETS = 200

    /**
     * A "GraphicEQ: f g; f g; ..." line (Wavelet, AutoEq) turned into a parametric curve: 20 peak filters half an
     * octave apart, fitted to the points by a few rounds of correction.
     */
    fun parseGraphic(text: String): EqCurve? {
        val line = text.lineSequence().take(500).map { it.trim() }.firstOrNull { it.startsWith("GraphicEQ:", ignoreCase = true) } ?: return null
        val points = line.substringAfter(':').split(';').take(1000).mapNotNull { pair ->
            // Two numbers with a space between them: a comma inside one is a decimal comma.
            val two = pair.trim().split(' ', '\t').filter { it.isNotEmpty() }
            val n = NUMBER.findAll(if (two.size == 2) points(pair) else pair).map { it.value.toFloatOrNull() }.toList()
            if (n.size < 2) return@mapNotNull null
            val f = n[0] ?: return@mapNotNull null; val g = n[1] ?: return@mapNotNull null
            if (!f.isFinite() || !g.isFinite() || f !in 10f..24000f) null else f to g.coerceIn(-EqFilter.MAX_GAIN, EqFilter.MAX_GAIN)
        }.sortedBy { it.first }.distinctBy { it.first }
        if (points.size < 2) return null
        fun target(f: Double): Double {
            if (f <= points.first().first) return points.first().second.toDouble()
            if (f >= points.last().first) return points.last().second.toDouble()
            val j = points.indexOfLast { it.first <= f }
            val (f0, g0) = points[j]; val (f1, g1) = points[j + 1]
            val t = Math.log(f / f0) / Math.log(f1.toDouble() / f0)
            return g0 + (g1 - g0) * t
        }
        val centres = DoubleArray(EqCurve.MAX_FILTERS) { 25.0 * Math.pow(2.0, it / 2.0) }
        val raw = DoubleArray(centres.size) { target(centres[it]) }
        // A file with its preamp baked in sits entirely below 0 dB: move that offset to the preamp so the curve's
        // shape, not its level, goes into the filters.
        val offset = minOf(raw.max(), 0.0)
        val want = DoubleArray(raw.size) { raw[it] - offset }
        val g = FloatArray(centres.size) { want[it].toFloat() }
        fun build() = EqCurve(0f, centres.indices.map { EqFilter(FilterType.PEAK, centres[it].toFloat(), g[it], GRAPHIC_Q).sanitized() })
        repeat(8) {
            val now = build()
            for (i in g.indices) g[i] = (g[i] + 0.6f * (want[i] - now.responseDb(centres[i])).toFloat()).coerceIn(-EqFilter.MAX_GAIN, EqFilter.MAX_GAIN)
        }
        val c = build()
        // Headroom for the loudest point of the fitted response, not of any single filter: neighbours add up.
        val peak = (0..60).maxOf { c.responseDb(20.0 * Math.pow(1000.0, it / 60.0)) }
        return c.copy(preamp = -maxOf(peak.toFloat(), 0f) + offset.toFloat()).sanitized()
    }

    /** Numbers as many European programs write them, "-3,5" and "1.250,0", or in groups, "2,310 Hz", with only a decimal point. */
    private fun points(s: String): String = if (',' !in s) s else GROUPED.replace(s) { m ->
        val v = m.value
        val comma = v.lastIndexOf(','); val point = v.lastIndexOf('.')
        when {
            comma < 0 -> v
            point > comma || v.count { it == ',' } > 1 -> v.replace(",", "")
            point >= 0 -> v.replace(".", "").replace(',', '.')
            v.length - comma == 4 && s.substring(m.range.last + 1).trimStart().startsWith("Hz", ignoreCase = true) -> v.replace(",", "")
            else -> v.replace(',', '.')
        }
    }

    private const val GRAPHIC_Q = 2.87f

    private val GROUPED = Regex("\\d[\\d.,]*\\d")
    private val NUMBER = Regex("[-+]?\\d+(?:\\.\\d+)?")
    private val FILTER = Regex(
        "^Filter\\s*\\d*\\s*:\\s*(ON|OFF)\\s+([A-Z]+)\\s+Fc\\s+([-+]?\\d+(?:\\.\\d+)?)\\s*Hz\\s+Gain\\s+([-+]?\\d+(?:\\.\\d+)?)\\s*dB(?:\\s+Q\\s+(\\d+(?:\\.\\d+)?))?",
        RegexOption.IGNORE_CASE,
    )

    private fun num(v: Float) = String.format(Locale.ROOT, "%.1f", v)
}

/** Quick bass, treble and tilt on top of any preset: a low shelf at 105 Hz, a high shelf at 8 kHz and a slope. */
object Tone {
    const val RANGE = 6f

    fun apply(curve: EqCurve, bass: Float, treble: Float, tilt: Float = 0f): EqCurve {
        val b = if (bass.isNaN()) 0f else bass.coerceIn(-RANGE, RANGE)
        val t = if (treble.isNaN()) 0f else treble.coerceIn(-RANGE, RANGE)
        val slope = Tilt.clean(tilt)
        if (b == 0f && t == 0f && slope == 0f) return curve
        val extra = listOfNotNull(
            EqFilter(FilterType.LOW_SHELF, 105f, b, 0.71f).takeIf { b != 0f },
            EqFilter(FilterType.HIGH_SHELF, 8000f, t, 0.71f).takeIf { t != 0f },
        )
        // Extra boost lowers the preamp to keep headroom.
        return EqCurve(curve.preamp - maxOf(b, t, 0f) - Tilt.boost(slope), curve.filters + extra, Tilt.clean(curve.tilt + slope))
    }
}
