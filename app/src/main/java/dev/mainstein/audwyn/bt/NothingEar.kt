package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Nothing and CMF earbuds.
 *
 * Frame (little endian fields): 0x55, control (16 bit), command (16 bit), payload length (16 bit), sequence byte,
 * payload, then a CRC-16 (polynomial 0xA001 reflected, start 0xFFFF) when control bit 0x20 is set. Newer models
 * expect bit 0x40 in the control word and a sequence number that counts up.
 *
 * Replies carry the request command with the top bit cleared; spontaneous reports keep it set, so both are read with
 * the top bit forced on. Battery: count, then (id, level) pairs, id 2 left, 3 right, 4 case, top bit = charging;
 * headphones send a single pair with another id. Noise: [1, mode, 0], mode 1..4 noise cancelling strengths, 5 off,
 * 7 transparency.
 */
class NothingEar(private val counter: Boolean, private val hasNoise: Boolean = true) : BrandProtocol {
    override val name = "Nothing"
    override val uuids: List<UUID> = listOf(UUID_NOTHING)
    override val initialState = BrandState()

    private val buf = FrameBuffer()
    private var seq = 0
    private var lastPoll = 0L
    /** The cancelling strength last in use, which switching it back on returns to. */
    private var strength = MODE_ANC_HIGH

    override fun hello(): List<ByteArray> = listOf(frame(CTRL_BATTERY, CMD_BATTERY_GET, byteArrayOf())) + readNoise()

    override fun readNoise(): List<ByteArray> =
        if (hasNoise) listOf(frame(CTRL, CMD_NOISE_GET, byteArrayOf())) else emptyList()

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < POLL_MS) return emptyList()
        lastPoll = now
        return listOf(frame(CTRL_BATTERY, CMD_BATTERY_GET, byteArrayOf()))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        if (mode !in state.noiseModes) return emptyList()
        val code = when (mode) {
            NoiseMode.OFF -> MODE_OFF
            NoiseMode.TRANSPARENCY -> MODE_TRANSPARENCY
            NoiseMode.ANC -> strength
            NoiseMode.ADAPTIVE -> return emptyList()
        }
        return listOf(frame(CTRL, CMD_NOISE_SET, byteArrayOf(1, code.toByte(), 0))) + readNoise()
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= HEADER) {
            if (buf[0] != SOF) { buf.drop(1); continue }
            val control = buf[1] or (buf[2] shl 8)
            val command = buf[3] or (buf[4] shl 8)
            val size = buf[5] or (buf[6] shl 8)
            if (size > MAX_PAYLOAD) { buf.drop(1); continue }
            val total = HEADER + size + if (control and CTRL_CRC != 0) 2 else 0
            if (buf.size < total) break
            if (control and CTRL_CRC != 0) {
                val crc = buf[HEADER + size] or (buf[HEADER + size + 1] shl 8)
                if (crc != crc16(buf.bytes, HEADER + size)) { buf.drop(1); continue }
            }
            val payload = buf.bytes.copyOfRange(HEADER, HEADER + size)
            buf.drop(total)
            if (control and RESULT_MASK != 0) continue
            val next = handle(command or 0x8000, payload, s) ?: continue
            s = next.copy(protocol = name)
            changed = true
        }
        return emptyList<ByteArray>() to (if (changed) s else null)
    }

    private fun handle(command: Int, p: ByteArray, s: BrandState): BrandState? = when (command) {
        CMD_BATTERY_GET, CMD_BATTERY_REPORT -> battery(p, s)
        CMD_NOISE_GET, CMD_NOISE_REPORT -> {
            if (hasNoise && p.size >= 3 && p[0].toInt() == 1) {
                val mode = when (val v = p[1].toInt() and 0xFF) {
                    MODE_OFF -> NoiseMode.OFF
                    MODE_TRANSPARENCY -> NoiseMode.TRANSPARENCY
                    in 1..4 -> { strength = v; NoiseMode.ANC }
                    else -> null
                }
                s.copy(noise = mode, noiseModes = ALL_MODES)
            } else null
        }
        else -> null
    }

    private fun battery(p: ByteArray, s: BrandState): BrandState? {
        if (p.isEmpty()) return null
        val count = p[0].toInt() and 0xFF
        var out = s
        for (i in 0 until count) {
            val at = 1 + 2 * i
            if (at + 1 >= p.size) break
            val v = p[at + 1].toInt() and 0xFF
            val level = (v and 0x7F).takeIf { it <= 100 }
            val charging = v and 0x80 != 0
            out = when (p[at].toInt()) {
                ID_LEFT -> out.copy(left = level, leftCharging = charging)
                ID_RIGHT -> out.copy(right = level, rightCharging = charging)
                ID_CASE -> out.copy(case = level, caseCharging = charging)
                else -> if (count == 1 && out.left == null && out.right == null) out.copy(single = level, leftCharging = charging) else out
            }
        }
        return out
    }

    internal fun frame(control: Int, command: Int, payload: ByteArray): ByteArray {
        val c = if (counter) control or CTRL_COUNTER else control
        val out = ByteArray(HEADER + payload.size + if (c and CTRL_CRC != 0) 2 else 0)
        out[0] = SOF.toByte()
        out[1] = c.toByte(); out[2] = (c shr 8).toByte()
        out[3] = command.toByte(); out[4] = (command shr 8).toByte()
        out[5] = payload.size.toByte(); out[6] = (payload.size shr 8).toByte()
        out[7] = seq.toByte()
        if (counter) seq = (seq + 1).let { if (it == 0xFD) 0 else it and 0xFF }
        payload.copyInto(out, HEADER)
        if (c and CTRL_CRC != 0) {
            val crc = crc16(out, HEADER + payload.size)
            out[out.size - 2] = crc.toByte(); out[out.size - 1] = (crc shr 8).toByte()
        }
        return out
    }

    companion object {
        val UUID_NOTHING: UUID = UUID.fromString("aeac4a03-dff5-498f-843a-34487cf133eb")

        private const val SOF = 0x55
        private const val HEADER = 8
        private const val MAX_PAYLOAD = 1024
        private const val CTRL = 0x0120
        private const val CTRL_BATTERY = 0x5120
        private const val CTRL_CRC = 0x20
        private const val CTRL_COUNTER = 0x40
        private const val RESULT_MASK = 0x1F

        const val CMD_BATTERY_GET = 0xC007
        const val CMD_BATTERY_REPORT = 0xE001
        const val CMD_NOISE_GET = 0xC01E
        const val CMD_NOISE_REPORT = 0xE003
        const val CMD_NOISE_SET = 0xF00F

        private const val ID_LEFT = 2
        private const val ID_RIGHT = 3
        private const val ID_CASE = 4
        private const val MODE_ANC_HIGH = 1
        private const val MODE_OFF = 5
        private const val MODE_TRANSPARENCY = 7
        private const val POLL_MS = 60_000L

        fun matches(n: String) = n.startsWith("nothing ") || n.startsWith("cmf ") || n.startsWith("ear (")

        /** The open and stick shaped earbuds have no noise control. */
        fun hasNoise(n: String) = listOf("(stick)", "(open)", "ear stick", "ear open").none { n.contains(it) }

        /** The first Nothing and CMF models use a fixed sequence byte; later ones count. */
        fun usesCounter(n: String): Boolean {
            val legacy = listOf("ear (1)", "ear (2)", "ear 1", "ear 2", "buds pro 2", "buds 2 plus", "buds 2+")
            if (legacy.any { n.contains(it) }) return false
            if (Regex("""cmf buds 2(\s|$)""").containsMatchIn(n)) return false
            return true
        }

        /** CRC-16 with the reflected 0x8005 polynomial and 0xFFFF start (often called CRC-16/ANSI or MODBUS). */
        fun crc16(b: ByteArray, len: Int = b.size): Int {
            var crc = 0xFFFF
            for (i in 0 until len) {
                crc = crc xor (b[i].toInt() and 0xFF)
                repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
            }
            return crc and 0xFFFF
        }
    }
}
