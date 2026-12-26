package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Sennheiser MOMENTUM True Wireless 4, MOMENTUM 4, ACCENTUM and similar: GAIA v3 framing with Sennheiser's own
 * vendor id 0x0495. Frame: `FF 03 flags len vendor(2) command(2) payload`, flag bit 0 = trailing XOR checksum.
 * Command = feature << 9 | type << 7 | id, type 0 command, 1 notification, 2 response, 3 error.
 *
 * Battery (feature 3): 0603 gives left, right, case in percent, 0602 their charging state (1 charging, 2 full);
 * headphones have only one.
 * Noise cancelling (feature 0x0D): 1A05 read, 1A04 write, one byte on/off.
 * Transparent hearing (feature 0x0C): 1805 read, 1804 write, one byte on/off; it overrides noise cancelling.
 */
class SennheiserGaia : BrandProtocol {
    override val name = "Sennheiser"
    override val uuids: List<UUID> = listOf(UUID_SENNHEISER, UUID_SPP)
    override val initialState = BrandState()

    private val buf = FrameBuffer()
    private var cancelling: Boolean? = null
    private var transparent: Boolean? = null
    private var lastPoll = 0L

    override fun hello(): List<ByteArray> = listOf(
        frame(CMD_REGISTER, byteArrayOf(FEATURE_BATTERY.toByte())),
        frame(CMD_REGISTER, byteArrayOf(FEATURE_NOISE.toByte())),
        frame(CMD_REGISTER, byteArrayOf(FEATURE_TRANSPARENT.toByte())),
        frame(CMD_BATTERY),
        frame(CMD_CHARGING),
        frame(CMD_NOISE_GET),
        frame(CMD_TRANSPARENT_GET),
    )

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 120_000L) return emptyList()
        lastPoll = now
        return listOf(frame(CMD_BATTERY), frame(CMD_CHARGING))
    }

    override fun readNoise() = listOf(frame(CMD_NOISE_GET), frame(CMD_TRANSPARENT_GET))

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        val wantCancelling = when (mode) { NoiseMode.OFF -> false; NoiseMode.ANC -> true; NoiseMode.TRANSPARENCY -> null; NoiseMode.ADAPTIVE -> return emptyList() }
        val wantTransparent = mode == NoiseMode.TRANSPARENCY
        if (wantCancelling != null && cancelling != wantCancelling) out += frame(CMD_NOISE_SET, switch(wantCancelling))
        if (transparent != wantTransparent) out += frame(CMD_TRANSPARENT_SET, switch(wantTransparent))
        return out + readNoise()
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 8) {
            if (buf[0] != 0xFF || (buf[1] != 0x03 && buf[1] != 0x04) || buf[2] and 0x01.inv() != 0) { buf.drop(1); continue }
            val check = buf[2] and 0x01
            val total = 8 + buf[3] + check
            if (buf.size < total) break
            if (check == 1) {
                var x = 0
                for (i in 0 until total) x = x xor buf[i]
                if (x != 0) { buf.drop(1); continue }
            }
            val vendor = (buf[4] shl 8) or buf[5]
            val command = (buf[6] shl 8) or buf[7]
            val p = buf.bytes.copyOfRange(8, 8 + buf[3])
            buf.drop(total)
            if (vendor != VENDOR) continue
            val type = (command shr 7) and 0x03
            if (type != TYPE_NOTIFY && type != TYPE_RESPONSE) continue
            s = when (command and 0x0180.inv()) {
                CMD_BATTERY -> if (p.size == 1) s.copy(single = p.level(0, earbud = false)) else s.copy(
                    left = p.level(0, earbud = true), right = p.level(1, earbud = true), case = p.level(2, earbud = false),
                )
                CMD_CHARGING -> s.copy(
                    leftCharging = p.charging(0), rightCharging = p.charging(1), caseCharging = p.charging(2),
                )
                CMD_NOISE_GET -> { if (p.isNotEmpty()) cancelling = p[0].toInt() != 0; noise(s) }
                CMD_TRANSPARENT_GET -> { if (p.isNotEmpty()) transparent = p[0].toInt() != 0; noise(s) }
                else -> continue
            }
            changed = true
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    private fun noise(s: BrandState): BrandState {
        val mode = when {
            transparent == true -> NoiseMode.TRANSPARENCY
            cancelling == true -> NoiseMode.ANC
            cancelling == false && transparent == false -> NoiseMode.OFF
            else -> s.noise
        }
        // Only what the headset has: a model without one of the two never answers for it.
        val modes = listOfNotNull(
            NoiseMode.OFF, NoiseMode.TRANSPARENCY.takeIf { transparent != null }, NoiseMode.ANC.takeIf { cancelling != null },
        )
        return s.copy(noise = mode, noiseModes = modes)
    }

    private fun ByteArray.level(i: Int, earbud: Boolean): Int? {
        if (i >= size) return null
        val v = this[i].toInt() and 0xFF
        return v.takeIf { it <= 100 && (it > 0 || !earbud) }
    }

    private fun ByteArray.charging(i: Int) = i < size && this[i].toInt().let { it == 1 || it == 2 }

    private fun switch(on: Boolean) = byteArrayOf(if (on) 1 else 0)

    companion object {
        val UUID_SENNHEISER: UUID = UUID.fromString("a2129ff3-081b-4c45-8afe-469d9c4842ec")
        private const val VENDOR = 0x0495
        private const val TYPE_NOTIFY = 1
        private const val TYPE_RESPONSE = 2
        private const val FEATURE_BATTERY = 0x03
        private const val FEATURE_TRANSPARENT = 0x0C
        private const val FEATURE_NOISE = 0x0D
        const val CMD_REGISTER = 0x0007
        const val CMD_CHARGING = 0x0602
        const val CMD_BATTERY = 0x0603
        const val CMD_TRANSPARENT_SET = 0x1804
        const val CMD_TRANSPARENT_GET = 0x1805
        const val CMD_NOISE_SET = 0x1A04
        const val CMD_NOISE_GET = 0x1A05

        fun matches(n: String) = n.contains("momentum") || n.contains("accentum") || n.startsWith("cx ") ||
            n.contains("sennheiser")

        fun frame(command: Int, payload: ByteArray = byteArrayOf()): ByteArray {
            val out = ByteArray(8 + payload.size)
            out[0] = 0xFF.toByte(); out[1] = 0x03; out[2] = 0; out[3] = payload.size.toByte()
            out[4] = (VENDOR shr 8).toByte(); out[5] = VENDOR.toByte()
            out[6] = (command shr 8).toByte(); out[7] = command.toByte()
            payload.copyInto(out, 8)
            return out
        }
    }
}
