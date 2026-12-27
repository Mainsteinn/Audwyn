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
 *
 * The HONOR Earbuds 3 Pro take that FF for a level and keep it, so the strength their wearer chose is gone. HONOR's app
 * sends the last strength with every mode, off and awareness included: 0 cosy, 1 moderate, 2 ultra, 3 intelligent. They
 * only tell it while noise cancelling is on, and 0 the rest of the time. Other HONOR earbuds get back what they told too,
 * and FF as long as they told nothing.
 *
 * Wear sensor: 2B03 has the left earbud in parameter 8 and the right one in 9, whichever changed, 1 = worn. 2B25 reads
 * both, left in parameter 1 and right in 2. Recorded and explained by an owner of the HONOR Earbuds 3 Pro.
 */
class HuaweiBuds(private val kind: Kind = Kind.EARBUDS, private val honor: Honor? = null) : BrandProtocol {
    enum class Kind { EARBUDS, ONE_BATTERY, NO_NOISE_CONTROL }
    /** HONOR's own earbuds. Only of the [EARBUDS_3_PRO] is it known how they number their strengths and tell the wear sensor. */
    enum class Honor { EARBUDS_3_PRO, OTHER }

    override val name = "Huawei"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()

    private val buf = FrameBuffer()
    private var lastPoll = 0L

    override fun hello(): List<ByteArray> =
        listOf(packet(CMD_BATTERY, listOf(1 to byteArrayOf(), 2 to byteArrayOf(), 3 to byteArrayOf()))) + readNoise() +
            if (honor == Honor.EARBUDS_3_PRO) listOf(packet(CMD_WEAR_GET, listOf(1 to byteArrayOf(), 2 to byteArrayOf()))) else emptyList()

    override fun readNoise(): List<ByteArray> = if (kind == Kind.NO_NOISE_CONTROL) emptyList() else
        listOf(packet(CMD_NOISE_GET, listOf(1 to byteArrayOf(), 2 to byteArrayOf())))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 120_000L) return emptyList()
        lastPoll = now
        return listOf(packet(CMD_BATTERY, listOf(1 to byteArrayOf(), 2 to byteArrayOf(), 3 to byteArrayOf())))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        // Never heard from them, or spoilt by an FF: the one that adapts by itself.
        val strength = if (honor == null) null else state.noiseStrength?.takeIf { it in STRENGTHS } ?: INTELLIGENT.takeIf { honor == Honor.EARBUDS_3_PRO }
        val value = when (mode) {
            NoiseMode.OFF -> byteArrayOf(0, (strength ?: 0).toByte())
            NoiseMode.ANC -> byteArrayOf(1, (strength ?: 0xFF).toByte())
            NoiseMode.TRANSPARENCY -> byteArrayOf(2, (strength ?: 0xFF).toByte())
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
                    val strength = (p[0].toInt() and 0xFF).takeIf { honor != null && mode == NoiseMode.ANC && it in STRENGTHS }
                    s = s.copy(noise = mode, noiseModes = ALL_MODES, noiseStrength = strength ?: s.noiseStrength); changed = true
                }
                CMD_NOISE_CHANGED -> {
                    val left = worn(params[8]); val right = worn(params[9])
                    if (left != null || right != null) { s = s.wear(left, right); changed = true }
                    if (params[1] != null || left == null && right == null) out += readNoise()
                }
                CMD_WEAR_GET -> {
                    val left = worn(params[1]); val right = worn(params[2])
                    if (left != null || right != null) { s = s.wear(left, right); changed = true }
                }
            }
        }
        return out.capped() to (if (changed) s.copy(protocol = name) else null)
    }

    private fun worn(p: ByteArray?): Boolean? = p?.takeIf { it.size == 1 }?.let { when (it[0].toInt()) { 1 -> true; 0 -> false; else -> null } }

    /** One earbud often reports alone: the other one stays where it was. Music pauses only once both are known. */
    private fun BrandState.wear(left: Boolean?, right: Boolean?): BrandState {
        val l = left ?: leftInEar; val r = right ?: rightInEar
        return copy(leftInEar = l, rightInEar = r, wearTrusted = honor == Honor.EARBUDS_3_PRO && l != null && r != null)
    }

    private fun level(b: Byte) = (b.toInt() and 0xFF).takeIf { it <= 100 }

    companion object {
        const val CMD_BATTERY = 0x0108
        const val CMD_BATTERY_REPORT = 0x0127
        const val CMD_NOISE_GET = 0x2B2A
        const val CMD_NOISE_SET = 0x2B04
        const val CMD_NOISE_CHANGED = 0x2B03
        const val CMD_WEAR_GET = 0x2B25
        /** The strengths of noise cancelling HONOR's earbuds know, see [BrandState.noiseStrength]. */
        internal val STRENGTHS = 0..3
        private const val INTELLIGENT = 3
        private const val MAX_LEN = 1024

        fun matches(n: String) = n.contains("freebuds") || n.contains("freelace") || n.contains("freeclip") ||
            honorOf(n) != null

        fun forName(n: String) = HuaweiBuds(kindOf(n), honorOf(n))

        fun honorOf(n: String): Honor? = when {
            !n.startsWith("honor earbuds") && !n.startsWith("honor choice") && !n.startsWith("荣耀") -> null
            n.contains("earbuds 3 pro") -> Honor.EARBUDS_3_PRO
            else -> Honor.OTHER
        }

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
