package dev.mainstein.audwyn.data

import android.content.Context
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import java.io.DataInputStream
import java.io.InputStream
import java.util.Locale

enum class Form { IN_EAR, OVER_EAR, EARBUD, OTHER }

class AutoEqEntry(val name: String, val source: String, val form: Form, val curve: EqCurve) {
    /** Lower-case letters and digits only, used for matching device names. */
    val key: String by lazy(LazyThreadSafetyMode.PUBLICATION) { normalize(name) }
    /** The model name without its measurement variant, as compared with device names. Computed once. */
    internal val base: String by lazy(LazyThreadSafetyMode.PUBLICATION) { normalize(stripNoise(name.substringBefore('('))) }
}

/**
 * The AutoEq presets bundled in assets/autoeq.bin (see tools/autoeq_import.py). The file is read once, on first
 * use, from a background thread; the parser checks every length so a damaged asset fails instead of misreading.
 */
class AutoEqDb(
    val entries: List<AutoEqEntry>,
    alternates: List<AutoEqEntry> = emptyList(),
    alternatesLoader: (() -> List<AutoEqEntry>)? = null,
) {
    /**
     * Other measurements of the same models (another source or rig), by model name. Not searched or matched, and
     * read only when first asked for: most headsets never need them.
     */
    private val others: Map<String, List<AutoEqEntry>> by lazy {
        // Optional: a missing or broken file only hides the measurement switcher.
        val loaded = alternatesLoader?.let { load -> runCatching(load).getOrDefault(emptyList()) }.orEmpty()
        (alternates + loaded).groupBy { it.name }
    }

    /** Every measurement of [name], the recommended one first. The first call may read a file. */
    fun variants(name: String): List<AutoEqEntry> = listOfNotNull(byName[name]) + others[name].orEmpty()

    /** [name] as measured by [source]; the recommended measurement when [source] is null or unknown. */
    fun find(name: String, source: String?): AutoEqEntry? =
        source?.let { s -> others[name]?.firstOrNull { it.source == s } } ?: byName[name]

    private val byName: Map<String, AutoEqEntry> = HashMap<String, AutoEqEntry>(entries.size * 2).apply { for (e in this@AutoEqDb.entries) putIfAbsent(e.name, e) }

    fun find(name: String): AutoEqEntry? = byName[name]

    fun search(query: String, limit: Int = 60, form: Form? = null): List<AutoEqEntry> {
        val q = normalize(query)
        val pool = entries.asSequence().filter { form == null || it.form == form }
        if (q.isEmpty()) return pool.take(limit).toList()
        val words = query.lowercase(Locale.ROOT).split(' ', '-', '_').map(::normalize).filter { it.isNotEmpty() }
        val exact = pool
            .filter { e -> e.key.contains(q) || words.all { e.key.contains(it) } }
            .sortedBy { if (it.key.startsWith(q) || it.key.endsWith(q)) 0 else 1 }
            .take(limit)
            .toList()
        if (exact.isNotEmpty()) return exact
        // Extra words ("Alex", "my", a nickname) shouldn't hide the model: retry with the model-like words alone,
        // those with a digit ("buds2", "xm5"), shortest names first.
        // A number on its own belongs to the word before it: "Buds 2" is "buds2".
        val joined = words.fold(emptyList<String>()) { l, w -> if (l.isNotEmpty() && w.all { it.isDigit() }) l.dropLast(1) + (l.last() + w) else l + w }
        val model = joined.filter { w -> w.length >= 2 && w.any { it.isDigit() } }
        if (model.isEmpty() || model == words) return exact
        return pool.filter { e -> model.all { e.key.contains(it) } }.sortedBy { it.key.length }.take(limit).toList()
    }

    /**
     * Best preset for a Bluetooth device name such as "WF-1000XM5" or "Galaxy Buds2 Pro", or null when nothing is
     * close. Variants measured in a specific mode ("(ANC On)") are preferred over "(ANC Off)" and plain names win
     * over sample-specific ones.
     */
    fun match(deviceName: String): AutoEqEntry? {
        val d = normalize(stripNoise(withoutOwner(deviceName)))
        if (d.length < 3) return null
        var best: AutoEqEntry? = null
        var bestScore = 0
        for (e in entries) {
            val base = e.base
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
            cached ?: run {
                val main = context.assets.open("autoeq.bin").use(::parse)
                val assets = context.applicationContext.assets
                AutoEqDb(main.entries, alternatesLoader = { assets.open("autoeq-alt.bin").use(::parse).entries })
            }.also { cached = it }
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
                // Every filter is read, even past the limit, or the next record would start in the wrong place.
                val filters = List(s.readUnsignedByte()) {
                    val type = types.getOrElse(s.readUnsignedByte()) { error("Bad filter type") }
                    EqFilter(type, s.readUnsignedShort().toFloat(), s.readShort() / 10f, s.readUnsignedShort() / 100f).sanitized()
                }
                list += AutoEqEntry(name, source, form, EqCurve(preamp, filters.take(EqCurve.MAX_FILTERS)).sanitized())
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
/** A Bluetooth name without the parts measurement names never have, for the search box. */
internal fun cleanName(s: String): String = stripNoise(withoutOwner(s))

private fun stripNoise(s: String): String = s
    .replace(LE_PREFIX, "")
    .replace(FILLER_WORDS, "")
    .replace(PARENS, "")
    .replace(HEX_ID, "")
    .trim()

/**
 * Drops the owner phones add to a headset's name: "Alex's Buds2", "Alex adlı kişiye ait Buds2", "Buds2 von Alex",
 * "Buds2 de Alex". The rest is kept only if something model-like is left.
 */
internal fun withoutOwner(s: String): String {
    // AirPods are named in the language of the iPhone they were first used with, so only what is theirs is kept.
    AIRPODS.find(s)?.let { m -> return m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString(" ") }
    for (r in OWNER) {
        val m = r.find(s) ?: continue
        val rest = (m.groups[1]?.value ?: "").trim()
        if (normalize(rest).length >= 3) return rest
    }
    return s
}

private val AIRPODS = Regex("(AirPods)(?:[\\s\u00A0]+(Pro|Max))?(?:[\\s\u00A0]+(\\d)(?!\\d))?", RegexOption.IGNORE_CASE)

private val OWNER = listOf(
    Regex("^.+?\\s+adl[ıi]\\s+ki[şs]iye\\s+ait\\s+(.+)$", RegexOption.IGNORE_CASE),
    Regex("^.+?['’]s\\s+(.+)$", RegexOption.IGNORE_CASE),
    Regex("^(.+?)\\s+(?:von|de|di|van)\\s+\\S+$", RegexOption.IGNORE_CASE),
)

// Compiled once: matching runs these on every preset name.
private val LE_PREFIX = Regex("^(LE[-_ ])", RegexOption.IGNORE_CASE)
private val FILLER_WORDS = Regex("\\b(hands[- ]?free|stereo|audio|tws)\\b", RegexOption.IGNORE_CASE)
private val PARENS = Regex("\\s*\\(.*\\)\\s*$")
private val HEX_ID = Regex("[-_ ]\\(?(?=[0-9A-Fa-f]*[A-Fa-f])[0-9A-Fa-f]{4}\\)?$")
