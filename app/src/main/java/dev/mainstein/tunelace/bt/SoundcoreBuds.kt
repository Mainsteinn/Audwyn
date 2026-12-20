package dev.mainstein.tunelace.bt

import java.util.UUID

/**
 * Anker Soundcore earbuds and headphones.
 *
 * Frame (little endian): `EE 08 00 00 00` from the phone or `FF 09 00 00 01` from the headset, command (16 bit),
 * total frame length including the header and the trailing byte sum (16 bit), payload, sum of all previous bytes.
 *
 * Device info (0101) carries left and right battery in payload bytes 2 and 3; the battery report (0301) carries
 * left, right and, on earbuds with a reporting case, the case. Levels are steps: most models count 0..5, some
 * count 0..9 from 10 %. The audio mode (0106 report, 8106 set) starts with the mode: 0 cancelling, 1 ambient
 * sound, 2 off; the following bytes hold model settings that are sent back unchanged.
 */
class SoundcoreBuds(
    private val tenSteps: Boolean,
    private val trailer: ByteArray,
    anc: Boolean,
    /** Newer models put the control channel on a model specific service, tried before the serial port. */
    override val uuids: List<UUID> = listOf(UUID_SPP),
) : BrandProtocol {
    override val name = "Soundcore"
    override val initialState = BrandState(noiseModes = if (anc) ALL_MODES else emptyList())

    private val buf = FrameBuffer()
    private var audio: ByteArray? = null
    private var lastPoll = 0L

    override fun hello(): List<ByteArray> = listOf(frame(CMD_INFO))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 60_000L) return emptyList()
        lastPoll = now
        return listOf(frame(CMD_INFO))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val m: Byte = when (mode) { NoiseMode.ANC -> 0; NoiseMode.TRANSPARENCY -> 1; NoiseMode.OFF -> 2 }
        val payload = audio?.copyOf() ?: (byteArrayOf(0, 0x10, 0, 1, 0) + trailer)
        payload[0] = m
        return listOf(frame(CMD_AUDIO_SET, payload))
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= HEADER) {
            if (buf[0] != 0xFF || buf[1] != 0x09 || buf[4] != 0x01) { buf.drop(1); continue }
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
                CMD_INFO -> if (p.size >= 4) s.copy(left = level(p[2]), right = level(p[3])) else s
                CMD_BATTERY -> if (p.size >= 2) s.copy(
                    left = level(p[0]), right = level(p[1]), case = if (p.size >= 3) level(p[2]) else s.case,
                ) else s
                CMD_CHARGING -> if (p.size >= 2) s.copy(leftCharging = p[0].toInt() == 1, rightCharging = p[1].toInt() == 1) else s
                CMD_AUDIO, CMD_AUDIO_SET -> if (p.size >= 5) {
                    audio = p.copyOf()
                    val mode = when (p[0].toInt()) { 0 -> NoiseMode.ANC; 1 -> NoiseMode.TRANSPARENCY; 2 -> NoiseMode.OFF; else -> null }
                    s.copy(noise = mode, noiseModes = ALL_MODES)
                } else s
                else -> s
            }
            changed = true
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    private fun level(b: Byte): Int? {
        val v = b.toInt() and 0xFF
        val pct = if (tenSteps) (v + 1) * 10 else v * 20
        return pct.takeIf { v != 0xFF && it in 0..100 }
    }

    companion object {
        private const val HEADER = 10
        private const val MAX_FRAME = 1024
        const val CMD_INFO = 0x0101
        const val CMD_BATTERY = 0x0301
        const val CMD_CHARGING = 0x0401
        const val CMD_AUDIO = 0x0106
        const val CMD_AUDIO_SET = 0x8106
        private const val CTRL_PREFIX = "0cf12d31-fac3-4553-bd80-d6832e7"

        fun matches(n: String) = n.contains("soundcore") || n.contains("anker")
        fun isControlService(u: UUID) = u.toString().startsWith(CTRL_PREFIX)

        fun forName(n: String, uuids: Collection<UUID>): SoundcoreBuds {
            val tenSteps = listOf("a30i", "aerofit 2", "v20i").any { n.contains(it) }
            val trailer = when {
                n.contains("liberty 4 nc") -> byteArrayOf(1, 0)
                n.contains("liberty") -> byteArrayOf(1)
                else -> byteArrayOf()
            }
            val anc = listOf(" nc", "anc", "space", "q30", "q35", "q45", "life q", "liberty 3 pro", "liberty 4", "p3", "p40i", "a30i", "a40")
                .any { n.contains(it) }
            return SoundcoreBuds(tenSteps, trailer, anc, uuids.filter(::isControlService) + UUID_SPP)
        }

        fun frame(command: Int, payload: ByteArray = byteArrayOf()): ByteArray {
            val total = HEADER + payload.size
            val out = ByteArray(total)
            out[0] = 0xEE.toByte(); out[1] = 0x08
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
