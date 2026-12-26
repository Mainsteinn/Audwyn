package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * The protocol AirPods, and Beats with Apple's chip, are controlled with, over an L2CAP channel (see [ClassicL2cap]).
 * They stay silent until greeted, and only tell what they are asked to tell. Every message then starts with 04 00 04 00
 * and a kind in two bytes, lowest first. There is no length: a message is as long as its kind or its packet.
 *
 * Settings are offered as the AirPods report them, so each pair shows what it really has. What needs an Apple device or
 * a phone with changed software (hearing aid, tuning transparency, switching between devices) is left out.
 */
class AirPodsControl : BrandProtocol {
    override val name = NAME
    override val uuids = listOf(SERVICE)
    override val psm = 0x1001
    override val initialState = BrandState()

    private enum class Step { GREETED, UNLOCKED, ASKED }
    private var step = Step.GREETED
    /** When the last step was taken, as the clock of [tick] goes; 0 until it first ticks. */
    private var at = 0L
    private var asks = 0
    private var heardBattery = false

    /** The last value of every setting they reported, or were sent. */
    private val settings = HashMap<Int, Int>()
    /** Which side the battery message names first: the wear message starts with the same one, without saying which. */
    private var first: Int? = null
    private var wear: Pair<Int, Int>? = null
    private var model: AppleModel? = null

    override fun hello() = listOf(HELLO)

    override fun tick(now: Long): List<ByteArray> {
        if (at == 0L) { at = now; return emptyList() }
        val waited = now - at
        return when {
            // Not all of them answer each step. One that was heard goes on without the answer.
            step == Step.GREETED && waited >= STEP_MS -> { at = now; step = Step.UNLOCKED; listOf(FEATURES) }
            step == Step.UNLOCKED && waited >= STEP_MS -> { at = now; ask() }
            step == Step.ASKED && !heardBattery && waited >= REPEAT_MS && asks < ASKS -> { at = now; ask() }
            else -> emptyList()
        }
    }

    private fun ask(): List<ByteArray> { step = Step.ASKED; asks++; return listOf(NOTIFY) }

    /** Asked for news again, they start with how everything is now. */
    override fun readNoise() = listOf(NOTIFY)

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        if (mode !in state.noiseModes) return emptyList()
        // Until they say what they made of it, the mode isn't known: any other news in between must not bring back the old one.
        settings.remove(LISTENING)
        val set = control(LISTENING, when (mode) { NoiseMode.OFF -> 1; NoiseMode.ANC -> 2; NoiseMode.TRANSPARENCY -> 3; NoiseMode.ADAPTIVE -> 4 })
        // Newer ones leave Off out until it is allowed, a switch only Apple devices have. Asking for Off is asking for that.
        if (mode != NoiseMode.OFF || settings[ALLOW_OFF] != 2) return listOf(set)
        settings[ALLOW_OFF] = 1
        return listOf(control(ALLOW_OFF, 1), set)
    }

    override fun setExtra(id: String, value: Int, state: BrandState): List<ByteArray> {
        val s = SETTINGS.firstOrNull { it.id == id } ?: return emptyList()
        val before = settings[s.command] ?: return emptyList()
        val raw = s.write(value, before) ?: return emptyList()
        settings[s.command] = raw
        return listOf(control(s.command, raw and 0xFF, raw shr 8))
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        val out = ArrayList<ByteArray>()
        var s = state
        var news = false
        forEach(data, len) { kind, from, to ->
            fun byte(i: Int) = data[from + i].toInt() and 0xFF
            when (kind) {
                ANSWER -> if (step == Step.GREETED) { step = Step.UNLOCKED; at = 0L; out += FEATURES }
                FEATURES_ANSWER -> if (step == Step.UNLOCKED) { at = 0L; out += ask() }
                BATTERY -> battery(data, from, to, s)?.let { s = settled(it); heardBattery = true; news = true }
                WEAR -> if (to - from >= 8) {
                    val a = byte(6); val b = byte(7)
                    if (a in 0..2 && b in 0..2) { wear = a to b; s = worn(s); news = true }
                }
                CONTROL -> if (to - from >= CONTROL_SIZE) {
                    settings[byte(6)] = byte(7) or (byte(8) shl 8)
                    s = settled(s); news = true
                }
                TALK -> if (to - from >= TALK_SIZE) {
                    // 1 and 2 while the wearer talks, 3 when that ends, then higher and higher until all is as before.
                    s = s.copy(talking = byte(9) in 1..2); news = true
                }
                INFO -> info(data, from + 6, to, s)?.let { s = settled(it); news = true }
            }
        }
        return out.capped() to if (news) s.copy(protocol = name) else null
    }

    /** Calls [read] with the kind, start and end of every message in a packet, which normally holds one. */
    private inline fun forEach(data: ByteArray, len: Int, read: (kind: Int, from: Int, to: Int) -> Unit) {
        val end = len.coerceIn(0, data.size)
        var i = 0
        while (i + 4 <= end) {
            if (starts(data, i, end, HELLO_ANSWER)) { val to = next(data, i + 4, end); read(ANSWER, i, to); i = to; continue }
            if (!starts(data, i, end, HEADER) || i + 6 > end) { i = next(data, i + 1, end); continue }
            val kind = (data[i + 4].toInt() and 0xFF) or ((data[i + 5].toInt() and 0xFF) shl 8)
            val size = when (kind) {
                WEAR -> 8
                CONTROL -> CONTROL_SIZE
                TALK -> TALK_SIZE
                BATTERY -> if (i + 7 <= end) 7 + 5 * (data[i + 6].toInt() and 0xFF) else 7
                else -> 0
            }
            // One whose length is known can hold the same four bytes as a header; one that isn't ends where the next begins.
            val to = if (size > 0) minOf(i + size, end) else next(data, i + 6, end)
            read(kind, i, to)
            i = to
        }
    }

    private fun starts(data: ByteArray, at: Int, end: Int, with: ByteArray) = at + with.size <= end && with.indices.all { data[at + it] == with[it] }
    private fun next(data: ByteArray, from: Int, end: Int): Int { var i = from; while (i < end && !starts(data, i, end, HEADER)) i++; return minOf(i, end) }

    /** [count] ([part] 01 [level] [status] 01)... */
    private fun battery(data: ByteArray, from: Int, to: Int, state: BrandState): BrandState? {
        if (to - from < 7) return null
        val n = data[from + 6].toInt() and 0xFF
        if (n == 0 || to - from < 7 + 5 * n) return null
        var s = state
        first = null
        for (k in 0 until n) {
            val at = from + 7 + 5 * k
            val part = data[at].toInt() and 0xFF
            val status = data[at + 3].toInt()
            // Empty without a word on what it does isn't a reading.
            val here = status != GONE && (status != 0 || data[at + 2].toInt() != 0)
            val level = (data[at + 2].toInt() and 0xFF).takeIf { here && it <= 100 }
            val charging = here && status == CHARGING
            when (part) {
                LEFT -> s = s.copy(left = level, leftCharging = charging)
                RIGHT -> s = s.copy(right = level, rightCharging = charging)
                // The case is heard through an earbud in it. Afterwards it keeps the level it had.
                CASE -> s = s.copy(case = level ?: s.case, caseCharging = charging)
                WHOLE -> s = s.copy(single = level, leftCharging = charging)
            }
            if (first == null && (part == LEFT || part == RIGHT)) first = part
        }
        return worn(s)
    }

    private fun worn(s: BrandState): BrandState {
        val (a, b) = wear ?: return s
        val cased = (a == IN_CASE) != (b == IN_CASE)
        val leftFirst = when {
            a == b -> true
            // An earbud in the case charges, one that isn't doesn't. That is surer than the order.
            cased && s.leftCharging != s.rightCharging -> (a == IN_CASE) == s.leftCharging
            first != null -> first == LEFT
            else -> null
        }
        val inA = a == IN_EAR; val inB = b == IN_EAR
        return when (leftFirst) {
            true -> s.copy(leftInEar = inA, rightInEar = inB, wearTrusted = true)
            false -> s.copy(leftInEar = inB, rightInEar = inA, wearTrusted = true)
            // One in, one out, and no telling which: what counts is that someone listens.
            null -> s.copy(leftInEar = true, rightInEar = inA && inB, wearTrusted = true)
        }
    }

    /** What follows from the settings: the mode, the modes there are, and the switches. */
    private fun settled(state: BrandState): BrandState {
        var s = state
        val mode = settings[LISTENING]?.and(0xFF)?.let { when (it) { 1 -> NoiseMode.OFF; 2 -> NoiseMode.ANC; 3 -> NoiseMode.TRANSPARENCY; 4 -> NoiseMode.ADAPTIVE; else -> null } }
        if (model?.noise == false) s = s.copy(noise = null, noiseModes = emptyList())
        else if (mode != null) {
            val adaptive = model?.adaptive == true || mode == NoiseMode.ADAPTIVE || NoiseMode.ADAPTIVE in state.noiseModes || (settings[CYCLE] ?: 0) and 0x08 != 0
            s = s.copy(noise = mode, noiseModes = NoiseMode.entries.filter { it != NoiseMode.ADAPTIVE || adaptive })
        }
        return s.copy(extras = SETTINGS.mapNotNull { x -> settings[x.command]?.let { raw -> x.read(raw)?.let { v -> x.extra(v, s) } } })
    }

    /** Text after text, each ended by a zero: the name, the model number, the maker, serial numbers and the firmware between them. */
    private fun info(data: ByteArray, from: Int, to: Int, s: BrandState): BrandState? {
        val texts = ArrayList<ByteArray>()
        var start = from
        for (i in from until to) if (data[i] == 0.toByte()) { if (i > start) texts += data.copyOfRange(start, i); start = i + 1; if (texts.size > MAX_TEXTS) break }
        val at = texts.indexOfFirst { t -> t.size == 5 && t[0] == 'A'.code.toByte() && (1..4).all { t[it] in '0'.code.toByte()..'9'.code.toByte() } }
        if (at < 0) return null
        model = AppleModel.ofNumber(String(texts[at], Charsets.US_ASCII))
        // The maker and a serial number stand between the two.
        return s.copy(model = model?.title ?: s.model, firmware = texts.getOrNull(at + 3)?.let(::firmwareText) ?: s.firmware)
    }

    /** Only what holds no name, no serial number and no other device of the wearer's. */
    override fun hidden(data: ByteArray, len: Int): String? {
        var plain = true
        val kinds = ArrayList<String>()
        forEach(data, len) { kind, _, _ ->
            if (kind !in PLAIN) plain = false
            kinds += "%02X".format(java.util.Locale.ROOT, kind)
        }
        return if (plain && kinds.isNotEmpty()) null else "AirPods message ${kinds.joinToString(" ")} ($len bytes, not kept)"
    }

    /** One of their settings as a control in the app. */
    private class Setting(
        val command: Int, val id: String, private val label: String, private val kind: Extra.Kind = Extra.Kind.TOGGLE,
        private val options: List<String> = emptyList(), private val detail: Boolean = true,
        /** The value to show for the one they sent, or null when it means nothing here. */
        val read: (Int) -> Int?,
        /** What to send for a value picked in the app, or null when it can't be; the second is what they have now. */
        val write: (Int, Int) -> Int?,
        /** Whether it makes sense with the rest. */
        private val shown: (BrandState) -> Boolean = { true },
    ) {
        fun extra(value: Int, s: BrandState): Extra? {
            if (!shown(s)) return null
            val has = if (kind == Extra.Kind.SEVERAL && NoiseMode.ADAPTIVE !in s.noiseModes) options - "Adaptive" else options
            return Extra(id, label, kind, has, value, detail)
        }
    }

    companion object {
        const val NAME = "AirPods control"
        /** AirPods list this service, whatever their owner called them. */
        val SERVICE: UUID = UUID.fromString("74ec2172-0bad-4d01-8f77-997b2be0722a")

        fun belongs(name: String, services: Collection<UUID>) = SERVICE in services || AirPodsParser.matches(name)

        const val X_TALK = "airpods-talk"
        const val X_BLEND = "airpods-blend"
        const val X_CYCLE = "airpods-cycle"

        private const val STEP_MS = 1_000L
        private const val REPEAT_MS = 2_000L
        private const val ASKS = 3
        private const val MAX_TEXTS = 16

        private val HEADER = byteArrayOf(4, 0, 4, 0)
        private val HELLO = byteArrayOf(0, 0, 4, 0, 1, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        private val HELLO_ANSWER = byteArrayOf(1, 0, 4, 0)
        /** What the phone can do. Without it, Adaptive and noticing talk over music stay off. */
        private val FEATURES = HEADER + byteArrayOf(0x4D, 0, 0xD7.toByte(), 0, 0, 0, 0, 0, 0, 0)
        private val NOTIFY = HEADER + byteArrayOf(0x0F, 0, -1, -1, -2, -1)

        /** Not a kind of theirs: stands for the answer to the greeting. */
        private const val ANSWER = -1
        private const val BATTERY = 0x04
        private const val WEAR = 0x06
        private const val CONTROL = 0x09
        private const val CONTROL_SIZE = 11
        private const val INFO = 0x1D
        private const val FEATURES_ANSWER = 0x2B
        private const val TALK = 0x4B
        private const val TALK_SIZE = 10
        private val PLAIN = setOf(ANSWER, BATTERY, WEAR, CONTROL, TALK)

        private const val WHOLE = 0x01
        private const val RIGHT = 0x02
        private const val LEFT = 0x04
        private const val CASE = 0x08
        private const val CHARGING = 1
        private const val GONE = 4
        private const val IN_EAR = 0
        private const val IN_CASE = 2

        private const val LISTENING = 0x0D
        private const val ALLOW_OFF = 0x34
        private const val CYCLE = 0x1A

        private fun control(id: Int, a: Int, b: Int = 0) = HEADER + byteArrayOf(CONTROL.toByte(), 0, id.toByte(), a.toByte(), b.toByte(), 0, 0)

        /** Earbuds and headphones report some settings of each other's as well, which do nothing there. */
        private fun earbuds(s: BrandState) = s.single == null && AppleModel.ofTitle(s.model)?.headphones != true

        private fun switch(command: Int, id: String, label: String, detail: Boolean = true, shown: (BrandState) -> Boolean = { true }) = Setting(
            command, id, label, detail = detail,
            read = { when (it and 0xFF) { 1 -> 1; 2 -> 0; else -> null } }, write = { v, _ -> if (v != 0) 1 else 2 }, shown = shown,
        )

        /** A level from 0 to 100, in as few steps as anyone can tell apart. */
        private fun level(command: Int, id: String, label: String, options: List<String>, levels: List<Int>, detail: Boolean, shown: (BrandState) -> Boolean = { true }) = Setting(
            command, id, label, Extra.Kind.CHOICE, options, detail,
            read = { raw -> (raw and 0xFF).takeIf { it <= 100 }?.let { v -> levels.indices.minByOrNull { kotlin.math.abs(levels[it] - v) } } },
            write = { v, _ -> levels.getOrNull(v) }, shown = shown,
        )

        private fun pace(command: Int, id: String, label: String, more: String, most: String, shown: (BrandState) -> Boolean = { true }) = Setting(
            command, id, label, Extra.Kind.CHOICE, listOf("Standard", more, most),
            read = { (it and 0xFF).takeIf { v -> v <= 2 } }, write = { v, _ -> v.takeIf { it in 0..2 } }, shown = shown,
        )

        /** What pressing and holding does, one byte for each side. */
        private fun hold(id: String, label: String, shift: Int) = Setting(
            0x16, id, label, Extra.Kind.CHOICE, listOf("Noise control", "Voice assistant"),
            read = { when (it shr shift and 0xFF) { 1 -> 0; 5 -> 1; else -> null } },
            write = { v, now -> (if (v == 0) 1 else 5).let { now and (0xFF shl shift).inv() or (it shl shift) } }, shown = ::earbuds,
        )

        /** The bits of Off, Transparency, ANC and, on those that have it, Adaptive. */
        private val CYCLE_BITS = listOf(0x01, 0x04, 0x02, 0x08)

        private val SETTINGS = listOf(
            switch(0x28, X_TALK, "Conversation awareness", detail = false),
            level(0x2E, X_BLEND, "Adaptive noise control", listOf("More surroundings", "Balanced", "Less noise"), listOf(0, 50, 100), detail = false) { NoiseMode.ADAPTIVE in it.noiseModes },
            Setting(
                CYCLE, X_CYCLE, "Modes when you press and hold", Extra.Kind.SEVERAL, listOf("Off", "Transparency", "ANC", "Adaptive"),
                read = { raw -> CYCLE_BITS.indices.filter { raw and CYCLE_BITS[it] != 0 }.takeIf { it.isNotEmpty() }?.sumOf { 1 shl it } },
                write = { v, _ -> CYCLE_BITS.indices.filter { v shr it and 1 == 1 }.takeIf { it.size >= Extra.FEWEST }?.sumOf { CYCLE_BITS[it] } },
                shown = { it.noiseModes.isNotEmpty() },
            ),
            hold("airpods-hold-left", "Press and hold, left", 8),
            hold("airpods-hold-right", "Press and hold, right", 0),
            switch(0x1B, "airpods-one", "Noise control with one earbud", shown = ::earbuds),
            switch(0x26, "airpods-personal", "Personal volume"),
            switch(0x25, "airpods-swipe", "Volume by swiping", shown = ::earbuds),
            pace(0x23, "airpods-swipe-wait", "Wait between swipes", "Longer", "Longest", shown = ::earbuds),
            pace(0x17, "airpods-press", "Speed of presses", "Slower", "Slowest"),
            pace(0x18, "airpods-hold", "How long to hold", "Longer", "Longest"),
            level(0x1F, "airpods-tone", "Volume of their tones", listOf("Quiet", "Medium", "Loud"), listOf(30, 60, 100), detail = true),
            switch(0x31, "airpods-case", "Sounds of the case", shown = ::earbuds),
            switch(0x1C, "airpods-crown", "Turn the crown the other way") { !earbuds(it) },
        )
    }
}
