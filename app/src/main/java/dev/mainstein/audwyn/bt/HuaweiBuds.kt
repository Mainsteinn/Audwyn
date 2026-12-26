package dev.mainstein.audwyn.bt

/**
 * Huawei FreeBuds, FreeLace and FreeClip, and Honor Earbuds.
 *
 * Frame: `5A`, length (big endian 16 bit) of what follows up to the checksum, `00`, command (2 bytes), then
 * parameters as (type, length, value), then a CRC-16/XMODEM of everything before it, big endian.
 *
 * Battery (0108 read, 0127 report): parameter 2 holds left, right and case; parameter 3 the charging flags. Neckbands
 * and headphones have their one battery in parameter 1, and nothing that counts in parameter 2.
 * Noise (2B2A read, 2B04 set, 2B03 changed on the earbuds): parameter 1 is (level, mode), mode 0 off,
 * 1 cancelling, 2 awareness. It is set as (mode, FF), where FF leaves the level alone, and switched off as (0, 0).
 */
class HuaweiBuds(private val kind: Kind = Kind.EARBUDS) : BrandProtocol {
    enum class Kind { EARBUDS, ONE_BATTERY, NO_NOISE_CONTROL }

    override val name = "Huawei"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()

    private val buf = FrameBuffer()
    private var lastPoll = 0L

    override fun hello(): List<ByteArray> =
        listOf(packet(CMD_BATTERY, listOf(1 to byteArrayOf(), 2 to byteArrayOf(), 3 to byteArrayOf()))) + readNoise()

    override fun readNoise(): List<ByteArray> = if (kind == Kind.NO_NOISE_CONTROL) emptyList() else
        listOf(packet(CMD_NOISE_GET, listOf(1 to byteArrayOf(), 2 to byteArrayOf())))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 120_000L) return emptyList()
        lastPoll = now
        return listOf(packet(CMD_BATTERY, listOf(1 to byteArrayOf(), 2 to byteArrayOf(), 3 to byteArrayOf())))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val value = when (mode) {
            NoiseMode.OFF -> byteArrayOf(0, 0)
            NoiseMode.ANC -> byteArrayOf(1, -1)
            NoiseMode.TRANSPARENCY -> byteArrayOf(2, -1)
            NoiseMode.ADAPTIVE -> return emptyList()
        }
        return listOf(packet(CMD_NOISE_SET, listOf(1 to value))) + readNoise()
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        val out = mutableListOf<ByteArray>()
        while (buf.size >= 4) {
            if (buf[0] != 0x5A || buf[3] != 0) { buf.drop(1); continue }
            val length = (buf[1] shl 8) or buf[2]
            if (length < 3 || length > MAX_LEN) { buf.drop(1); continue }
            val total = 3 + length + 2
            if (buf.size < total) break
            val frame = buf.bytes.copyOfRange(0, total)
            val crc = ((frame[total - 2].toInt() and 0xFF) shl 8) or (frame[total - 1].toInt() and 0xFF)
            // A false start: skip one byte so a real frame inside it is not lost.
            if (crc != crc16(frame, total - 2)) { buf.drop(1); continue }
            buf.drop(total)
            val command = ((frame[4].toInt() and 0xFF) shl 8) or (frame[5].toInt() and 0xFF)
            val params = HashMap<Int, ByteArray>()
            var at = 6
            while (at + 1 < total - 2) {
                val t = frame[at].toInt() and 0xFF
                val l = frame[at + 1].toInt() and 0xFF
                if (at + 2 + l > total - 2) break
                params[t] = frame.copyOfRange(at + 2, at + 2 + l)
                at += 2 + l
            }
            when (command) {
                CMD_BATTERY, CMD_BATTERY_REPORT -> {
                    val levels = params[2]
                    val charging = params[3]
                    if (kind != Kind.ONE_BATTERY && levels != null && levels.size == 3) {
                        s = s.copy(left = level(levels[0]), right = level(levels[1]), case = level(levels[2]))
                    } else params[1]?.takeIf { it.size == 1 }?.let { s = s.copy(single = level(it[0])) }
                    if (charging != null && charging.isNotEmpty()) {
                        s = s.copy(leftCharging = charging[0].toInt() == 1)
                        if (kind != Kind.ONE_BATTERY && charging.size >= 3) {
                            s = s.copy(rightCharging = charging[1].toInt() == 1, caseCharging = charging[2].toInt() == 1)
                        }
                    }
                    changed = true
                }
                CMD_NOISE_GET -> params[1]?.takeIf { it.size == 2 && kind != Kind.NO_NOISE_CONTROL }?.let { p ->
                    val mode = when (p[1].toInt()) { 0 -> NoiseMode.OFF; 1 -> NoiseMode.ANC; 2 -> NoiseMode.TRANSPARENCY; else -> null }
                    s = s.copy(noise = mode, noiseModes = ALL_MODES); changed = true
                }
                CMD_NOISE_CHANGED -> {
                    // The same notification also carries the wear sensor (tag 8 or 9, 1 = worn), as documented by
                    // OpenFreebuds. Read only and not per earbud: shown in Headset details, not yet used to pause.
                    val wear = (params[8] ?: params[9])?.takeIf { it.size == 1 }?.let { when (it[0].toInt()) { 1 -> true; 0 -> false; else -> null } }
                    if (wear != null) { s = s.copy(leftInEar = wear, rightInEar = wear); changed = true }
                    if (params[1] != null || wear == null) out += readNoise()
                }
            }
        }
        return out.capped() to (if (changed) s.copy(protocol = name) else null)
    }

    private fun level(b: Byte) = (b.toInt() and 0xFF).takeIf { it <= 100 }

    companion object {
        const val CMD_BATTERY = 0x0108
        const val CMD_BATTERY_REPORT = 0x0127
        const val CMD_NOISE_GET = 0x2B2A
        const val CMD_NOISE_SET = 0x2B04
        const val CMD_NOISE_CHANGED = 0x2B03
        private const val MAX_LEN = 1024

        fun matches(n: String) = n.contains("freebuds") || n.contains("freelace") || n.contains("freeclip") ||
            n.startsWith("honor earbuds") || n.startsWith("honor choice") || n.startsWith("荣耀")

        fun kindOf(n: String) = when {
            n.contains("freelace") || n.contains("freebuds studio") -> Kind.ONE_BATTERY
            n.contains("freeclip") -> Kind.NO_NOISE_CONTROL
            else -> Kind.EARBUDS
        }

        fun packet(command: Int, params: List<Pair<Int, ByteArray>>): ByteArray {
            val body = ArrayList<Byte>()
            body += (command shr 8).toByte(); body += command.toByte()
            for ((t, v) in params) { body += t.toByte(); body += v.size.toByte(); v.forEach { body += it } }
            val length = body.size + 1
            val out = ByteArray(4 + body.size + 2)
            out[0] = 0x5A; out[1] = (length shr 8).toByte(); out[2] = length.toByte(); out[3] = 0
            body.forEachIndexed { i, b -> out[4 + i] = b }
            val crc = crc16(out, out.size - 2)
            out[out.size - 2] = (crc shr 8).toByte(); out[out.size - 1] = crc.toByte()
            return out
        }

        /** CRC-16/XMODEM: polynomial 0x1021, start 0, no reflection. */
        fun crc16(b: ByteArray, len: Int): Int {
            var crc = 0
            for (i in 0 until len) {
                crc = crc xor ((b[i].toInt() and 0xFF) shl 8)
                repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
                crc = crc and 0xFFFF
            }
            return crc
        }
    }
}
