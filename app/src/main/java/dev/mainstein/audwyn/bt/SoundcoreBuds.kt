package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Anker Soundcore earbuds and headphones.
 *
 * Frame: `08 EE 00 00 00` from the phone or `09 FF 00 00 01` from the headset, command (16 bit, little endian), total
 * frame length including the header and the trailing byte sum (16 bit, little endian), payload, sum of all previous
 * bytes.
 *
 * Device info (0101) starts in one of three ways, told apart by what stands there:
 *  - earbuds: two bytes about the pair, left level, right level, on many models their charging flags, on most the
 *    firmware version as text;
 *  - newer headphones: level, charging flag, firmware version as text;
 *  - older headphones: level, charging flag, equalizer preset (16 bit), eight equalizer bands.
 *
 * The battery report (0301) has one level for headphones, left and right for earbuds and, when it is three bytes long,
 * the case. The charging report (0401) has flags in the same order. What a level is worth depends on the model.
 *
 * The sound mode block (0106 reported, 8106 to set) starts with the mode: 0 cancelling, 1 ambient sound, 2 off. The
 * bytes after it are the model's own settings, such as the strength, and are sent back unchanged. Device info has the
 * same block too, somewhere that depends on the model.
 */
class SoundcoreBuds private constructor(
    private val model: Model?,
    private val modes: List<NoiseMode>,
    private val trailer: ByteArray,
    /** Newer models put the control channel on a model specific service, tried before the serial port. */
    override val uuids: List<UUID>,
) : BrandProtocol {
    override val name = "Soundcore"
    override val initialState = BrandState(noiseModes = modes)

    /** What one battery step is worth: (step + [plus]) * [each] percent. */
    private enum class Steps(val plus: Int, val each: Int) { FIFTHS(0, 20), TENTHS(0, 10), FROM_TEN(1, 10), PERCENT(0, 1) }

    /**
     * What is known about a model, found by the end of its control service's UUID ([ids]) or by [names]. [block] and
     * [case] are places in device info, 0 when unknown; [size] is the length of the sound mode block, 0 without noise
     * control. Some models repeat the mode in the block's third byte ([twice]).
     */
    private class Model(
        val ids: List<String>, val names: List<String>, val steps: Steps, val block: Int = 0, val size: Int = 0,
        val case: Int = 0, val caseSteps: Steps = steps, val twice: Boolean = false, val modes: List<NoiseMode> = ALL_MODES,
    )

    private val buf = FrameBuffer()
    private var steps = model?.steps
    private var highest = 0
    /** Headphones have one battery, whatever the length of the report. Device info tells which kind this is. */
    private var headphones = false
    private var block: ByteArray? = null
    private var asked = false
    private var lastPoll = 0L

    override fun hello(): List<ByteArray> = listOf(frame(CMD_INFO))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 60_000L) return emptyList()
        lastPoll = now
        return listOf(frame(CMD_INFO))
    }

    override fun readNoise() = listOf(frame(CMD_MODE))

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val m: Byte = when (mode) { NoiseMode.ANC -> 0; NoiseMode.TRANSPARENCY -> 1; NoiseMode.OFF -> 2; NoiseMode.ADAPTIVE -> return emptyList() }
        val next = block?.copyOf() ?: if (model?.size == 4) byteArrayOf(0, 0, 1, 0) else byteArrayOf(0, 0x10, 0, 1, 0) + trailer
        next[0] = m
        if (model?.twice == true) next[2] = m
        block = next
        return listOf(frame(CMD_MODE_SET, next))
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        val replies = mutableListOf<ByteArray>()
        var s = state
        var changed = false
        while (buf.size >= HEADER) {
            if (buf[0] != 0x09 || buf[1] != 0xFF || buf[4] != 0x01) { buf.drop(1); continue }
            val total = buf[7] or (buf[8] shl 8)
            if (total < HEADER || total > MAX_FRAME) { buf.drop(1); continue }
            if (buf.size < total) break
            val frame = buf.bytes.copyOfRange(0, total)
            var sum = 0
            for (i in 0 until total - 1) sum += frame[i]
            if ((sum and 0xFF) != (frame[total - 1].toInt() and 0xFF)) { buf.drop(1); continue }
            buf.drop(total)
            val command = (frame[5].toInt() and 0xFF) or ((frame[6].toInt() and 0xFF) shl 8)
            val p = frame.copyOfRange(9, total - 1)
            s = when (command) {
                CMD_INFO -> info(p, s)
                CMD_BATTERY -> battery(p, s)
                CMD_CHARGING -> when {
                    p.isEmpty() -> s
                    headphones || p.size == 1 -> s.copy(leftCharging = p[0].toInt() == 1)
                    else -> s.copy(leftCharging = p[0].toInt() == 1, rightCharging = p[1].toInt() == 1)
                }
                // Setting it is acknowledged with an empty payload.
                CMD_MODE, CMD_MODE_SET -> if (p.size in 4..16) soundMode(p, s) else s
                else -> s
            }
            // A model whose device info isn't mapped is asked for its sound mode once.
            if (command == CMD_INFO && block == null && !asked && modes.isNotEmpty()) { asked = true; replies += frame(CMD_MODE) }
            changed = true
        }
        return replies to (if (changed) s.copy(protocol = name) else null)
    }

    private fun info(p: ByteArray, s: BrandState): BrandState {
        if (p.size < 6) return s
        val charging = p[1].toInt() == 1
        var next = when {
            version(p, 2) != null -> { headphones = true; s.copy(single = levels(p[0])[0], leftCharging = charging, firmware = version(p, 2)) }
            isBand(p[4]) && isBand(p[5]) -> {
                headphones = true
                s.copy(single = levels(p[0])[0], leftCharging = charging, firmware = version(p, 39) ?: s.firmware)
            }
            else -> {
                val (l, r) = levels(p[2], p[3])
                val flags = version(p, 4) == null
                s.copy(
                    left = l, right = r, firmware = version(p, 4) ?: version(p, 6) ?: s.firmware,
                    leftCharging = if (flags) p[4].toInt() == 1 else s.leftCharging,
                    rightCharging = if (flags) p[5].toInt() == 1 else s.rightCharging,
                )
            }
        }
        val m = model ?: return next
        if (m.case > 0 && p.size > m.case) next = next.copy(case = percent(p[m.case], m.caseSteps) ?: next.case)
        if (m.block > 0 && p.size >= m.block + m.size) {
            val b = p.copyOfRange(m.block, m.block + m.size)
            // Another firmware could have it elsewhere: only take what looks like one, as it is sent back later.
            val last = if (m.size == 4) 2 else 4
            if (b[0] in 0..3 && (2..last).all { b[it] in -1..3 }) next = soundMode(b, next)
        }
        return next
    }

    private fun battery(p: ByteArray, s: BrandState): BrandState = when {
        p.isEmpty() -> s
        headphones || p.size == 1 -> s.copy(single = levels(p[0])[0])
        else -> {
            val (l, r) = levels(p[0], p[1])
            val case = if (p.size == 3) percent(p[2], model?.caseSteps ?: steps ?: Steps.FIFTHS) else null
            s.copy(left = l, right = r, case = case ?: s.case)
        }
    }

    private fun soundMode(b: ByteArray, s: BrandState): BrandState {
        block = b
        val mode = when (b[0].toInt()) { 0 -> NoiseMode.ANC; 1 -> NoiseMode.TRANSPARENCY; 2 -> NoiseMode.OFF; else -> null }
        return s.copy(noise = mode, noiseModes = modes.ifEmpty { ALL_MODES })
    }

    /** Percent for earbud or headphone levels. A model that isn't known counts in fifths until a level is too high for that. */
    private fun levels(vararg b: Byte): List<Int?> {
        if (model == null) {
            highest = maxOf(highest, b.maxOf { v -> (v.toInt() and 0xFF).let { if (it == 0xFF) 0 else it } })
            if (highest > 5) steps = if (highest > 10) Steps.PERCENT else if (highest == 10) Steps.TENTHS else Steps.FROM_TEN
        }
        return b.map { percent(it, steps ?: Steps.FIFTHS) }
    }

    private fun percent(b: Byte, steps: Steps): Int? {
        val v = b.toInt() and 0xFF
        // The lowest step is nearly empty, not empty: an earbud that isn't there says 255.
        return ((v + steps.plus) * steps.each).coerceAtLeast(1).takeIf { v != 0xFF && it <= 100 }
    }

    private fun isBand(b: Byte) = (b.toInt() and 0xFF) in 60..180

    /** The firmware version, such as 01.64, if one stands at [at]. */
    private fun version(p: ByteArray, at: Int): String? {
        if (p.size < at + 5) return null
        val t = String(p, at, 5, Charsets.ISO_8859_1)
        return t.takeIf { it[2] == '.' && it.filterIndexed { i, _ -> i != 2 }.all { c -> c in '0'..'9' } }
    }

    companion object {
        private const val HEADER = 10
        private const val MAX_FRAME = 1024
        const val CMD_INFO = 0x0101
        const val CMD_BATTERY = 0x0301
        const val CMD_CHARGING = 0x0401
        const val CMD_MODE = 0x0106
        const val CMD_MODE_SET = 0x8106
        private const val CTRL_PREFIX = "0cf12d31-fac3-4553-bd80-d6832e7"

        /** Longer names first: "Liberty 4 NC" also contains "Liberty 4". */
        private val MODELS = listOf(
            Model(listOf("b3062"), listOf("space one pro"), Steps.FROM_TEN, block = 69, size = 6),
            Model(listOf("b3035"), listOf("space one"), Steps.FIFTHS, block = 69, size = 6, twice = true),
            Model(listOf("b3040"), listOf("space q45"), Steps.FIFTHS, block = 49, size = 6),
            Model(listOf("d1402"), listOf("space 2"), Steps.FROM_TEN, block = 71, size = 6),
            Model(listOf("b3005"), listOf("q11i"), Steps.FROM_TEN),
            Model(listOf("b3004"), listOf("q20i"), Steps.FIFTHS, size = 4),
            Model(listOf("b3027", "b3028", "b3029", "b3030"), listOf("q30", "q35", "life tune", "life tune pro"), Steps.FIFTHS, block = 35, size = 4),
            Model(listOf("b3947"), listOf("liberty 4 nc"), Steps.FIFTHS, block = 126, size = 7, case = 139),
            Model(listOf("b3954"), listOf("liberty 4 pro"), Steps.PERCENT, block = 125, size = 4, case = 37, caseSteps = Steps.FROM_TEN),
            Model(listOf("b3953"), listOf("liberty 4"), Steps.FIFTHS, block = 121, size = 6, case = 136),
            Model(listOf("b3957"), listOf("liberty 5"), Steps.FROM_TEN, block = 119, size = 7, case = 37),
            Model(listOf("b3952"), listOf("liberty 3 pro"), Steps.FIFTHS, block = 121, size = 6, case = 130),
            Model(listOf("b3951"), listOf("liberty air 2 pro"), Steps.FIFTHS, block = 77, size = 4),
            Model(listOf("b3930"), listOf("liberty 2 pro+"), Steps.FIFTHS, block = 77, size = 4, modes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY)),
            Model(listOf("b3931"), listOf("life dot 2 nc"), Steps.FIFTHS, block = 36, size = 4),
            Model(listOf("b3933", "b3939"), listOf("life note 3", "life p3", "p3"), Steps.FIFTHS, block = 116, size = 4, case = 125),
            Model(listOf("b3936"), listOf("space a40"), Steps.FIFTHS, block = 117, size = 6, case = 124, caseSteps = Steps.TENTHS),
            Model(listOf("b3955"), listOf("p40i"), Steps.FIFTHS, block = 119, size = 7, case = 37),
            Model(listOf("b3968"), listOf("sport x20"), Steps.FIFTHS, block = 117, size = 6, case = 37),
            Model(listOf("b3958", "b3959", "b395b"), listOf("a30i", "p30i", "r50i nc"), Steps.FROM_TEN, block = 64, size = 7, twice = true),
            Model(listOf("d1202", "1202c"), listOf("p31i", "r60i nc"), Steps.FROM_TEN, block = 119, size = 8, case = 37),
            Model(listOf("b3330"), listOf("c30i"), Steps.FIFTHS, case = 35),
            Model(listOf("b3388"), listOf("aeroclip"), Steps.FROM_TEN, case = 35),
            Model(listOf("b6611"), listOf("sleep a20"), Steps.FROM_TEN, case = 126),
            Model(listOf("b3874", "b3876", "d1101", "d1301"), listOf("aerofit 2", "v20i", "c50i", "sleep a30"), Steps.FROM_TEN),
        )

        fun matches(n: String) = n.contains("soundcore") || n.contains("anker")
        fun isControlService(u: UUID) = u != Brands.TRIBIT_SPEAKER && u.toString().startsWith(CTRL_PREFIX)

        fun forName(n: String, uuids: Collection<UUID>): SoundcoreBuds {
            val control = uuids.filter(::isControlService)
            val ids = control.map { it.toString().removePrefix(CTRL_PREFIX) }
            val model = MODELS.firstOrNull { m -> m.ids.any(ids::contains) }
                ?: MODELS.firstOrNull { m -> m.names.any { Regex("(?<![a-z0-9])${Regex.escape(it)}(?![a-z0-9+])").containsMatchIn(n) } }
            val anc = if (model != null) model.size > 0 else
                listOf(" nc", "anc", "space", "life q", "liberty 3", "liberty 4", "liberty 5", "p3", "p4", "a3i").any { n.contains(it) }
            val modes = if (anc) model?.modes ?: ALL_MODES else emptyList()
            return SoundcoreBuds(model, modes, if (n.contains("liberty")) byteArrayOf(1) else byteArrayOf(), control + UUID_SPP)
        }

        fun frame(command: Int, payload: ByteArray = byteArrayOf()): ByteArray {
            val total = HEADER + payload.size
            val out = ByteArray(total)
            out[0] = 0x08; out[1] = 0xEE.toByte()
            out[5] = command.toByte(); out[6] = (command shr 8).toByte()
            out[7] = total.toByte(); out[8] = (total shr 8).toByte()
            payload.copyInto(out, 9)
            var sum = 0
            for (i in 0 until total - 1) sum += out[i]
            out[total - 1] = sum.toByte()
            return out
        }
    }
}
