package dev.mainstein.tunelace.data

import android.content.Context
import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.FilterType
import java.io.DataInputStream
import java.io.InputStream
import java.util.Locale

enum class Form { IN_EAR, OVER_EAR, EARBUD, OTHER }

class AutoEqEntry(val name: String, val source: String, val form: Form, val curve: EqCurve) {
    /** Lower-case letters and digits only, used for matching device names. */
    val key: String = normalize(name)
}

/**
 * The AutoEq presets bundled in assets/autoeq.bin (see tools/autoeq_import.py). The file is read once, on first
 * use, from a background thread; the parser checks every length so a damaged asset fails instead of misreading.
 */
class AutoEqDb(val entries: List<AutoEqEntry>) {

    fun find(name: String): AutoEqEntry? = entries.firstOrNull { it.name == name }

    fun search(query: String, limit: Int = 60): List<AutoEqEntry> {
        val q = normalize(query)
        if (q.isEmpty()) return entries.take(limit)
        val words = query.lowercase(Locale.ROOT).split(' ', '-', '_').map(::normalize).filter { it.isNotEmpty() }
        return entries.asSequence()
            .filter { e -> e.key.contains(q) || words.all { e.key.contains(it) } }
            .sortedBy { if (it.key.startsWith(q) || it.key.endsWith(q)) 0 else 1 }
            .take(limit)
            .toList()
    }

    /**
     * Best preset for a Bluetooth device name such as "WF-1000XM5" or "Galaxy Buds2 Pro", or null when nothing is
     * close. Variants measured in a specific mode ("(ANC On)") are preferred over "(ANC Off)" and plain names win
     * over sample-specific ones.
     */
    fun match(deviceName: String): AutoEqEntry? {
        val d = normalize(stripNoise(deviceName))
        if (d.length < 3) return null
        var best: AutoEqEntry? = null
        var bestScore = 0
        for (e in entries) {
            val base = normalize(stripNoise(e.name.substringBefore('(')))
            val score = when {
                base == d -> 100
                base.endsWith(d) && d.length >= 5 -> 90 - (base.length - d.length).coerceAtMost(40)
                d.endsWith(base) && base.length >= 6 -> 70 - (d.length - base.length).coerceAtMost(40)
                d.length >= 6 && base.contains(d) -> 60 - (base.length - d.length).coerceAtMost(40)
                else -> 0
            } + variantBonus(e.name)
            if (score > bestScore) { best = e; bestScore = score }
        }
        return if (bestScore >= 40) best else null
    }

    private fun variantBonus(name: String): Int {
        val n = name.lowercase(Locale.ROOT)
        return when {
            !n.contains('(') -> 5
            n.contains("anc on") || n.contains("noise cancelling") -> 4
            n.contains("sample") -> -2
            n.contains("anc off") || n.contains("transparency") -> -3
            else -> 0
        }
    }

    companion object {
        private const val MAX_ENTRIES = 50_000

        @Volatile private var cached: AutoEqDb? = null

        fun get(context: Context): AutoEqDb = cached ?: synchronized(this) {
            cached ?: context.assets.open("autoeq.bin").use(::parse).also { cached = it }
        }

        fun parse(input: InputStream): AutoEqDb {
            val s = DataInputStream(input.buffered(64 * 1024))
            val magic = ByteArray(4).also(s::readFully)
            require(String(magic, Charsets.US_ASCII) == "TLEQ") { "Not a preset file" }
            require(s.readUnsignedByte() == 1) { "Unsupported preset file version" }
            val sources = List(s.readUnsignedShort()) { s.readShortString() }
            val count = s.readInt()
            require(count in 0..MAX_ENTRIES) { "Bad preset count" }
            val forms = Form.entries
            val types = FilterType.entries
            val list = ArrayList<AutoEqEntry>(count)
            repeat(count) {
                val name = s.readShortString()
                val source = sources.getOrElse(s.readUnsignedShort()) { error("Bad source") }
                val form = forms.getOrElse(s.readUnsignedByte()) { Form.OTHER }
                val preamp = s.readShort() / 10f
                val filters = List(s.readUnsignedByte().coerceAtMost(EqCurve.MAX_FILTERS)) {
                    val type = types.getOrElse(s.readUnsignedByte()) { error("Bad filter type") }
                    EqFilter(type, s.readUnsignedShort().toFloat(), s.readShort() / 10f, s.readUnsignedShort() / 100f).sanitized()
                }
                list += AutoEqEntry(name, source, form, EqCurve(preamp, filters).sanitized())
            }
            return AutoEqDb(list)
        }

        private fun DataInputStream.readShortString(): String {
            val bytes = ByteArray(readUnsignedByte())
            readFully(bytes)
            return String(bytes, Charsets.UTF_8)
        }
    }
}

internal fun normalize(s: String): String = buildString(s.length) {
    for (c in s.lowercase(Locale.ROOT)) if (c in 'a'..'z' || c in '0'..'9') append(c)
}

/** Drops words that Bluetooth names add but measurement names don't ("LE-", "Hands-Free", trailing ids). */
private fun stripNoise(s: String): String = s
    .replace(Regex("^(LE[-_ ])", RegexOption.IGNORE_CASE), "")
    .replace(Regex("\\b(hands[- ]?free|stereo|audio|tws)\\b", RegexOption.IGNORE_CASE), "")
    .replace(Regex("\\s*\\(.*\\)\\s*$"), "")
    .replace(Regex("[-_ ]\\(?(?=[0-9A-F]*[A-F])[0-9A-F]{4}\\)?$"), "")
    .trim()
