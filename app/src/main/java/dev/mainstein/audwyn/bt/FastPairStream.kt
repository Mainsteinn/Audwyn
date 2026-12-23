package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Google Fast Pair Message Stream, which most Fast Pair certified earbuds offer whatever their brand.
 * Frame: message group, message code, data length (big endian 16 bit), data.
 *
 * The headset sends its battery (left, right, case, or a single one for headphones; one byte each, top bit = charging,
 * 0x7F = unknown) as soon as the stream opens and whenever it changes, and reports its noise control state when asked.
 * Changing the noise mode needs a key that only the paired phone's Fast Pair service holds, so here it is shown but
 * read only.
 */
class FastPairStream : BrandProtocol {
    override val name = "Google Fast Pair"
    override val uuids: List<UUID> = listOf(UUID_STREAM)
    override val initialState = BrandState(noiseSettable = false)

    private val buf = FrameBuffer()

    override fun hello(): List<ByteArray> = listOf(frame(G_HEARABLE, C_GET_ANC))

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> = emptyList()

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 4) {
            val size = (buf[2] shl 8) or buf[3]
            if (size > MAX_DATA) { buf.drop(1); continue }
            if (buf.size < 4 + size) break
            val group = buf[0]
            val code = buf[1]
            val d = buf.bytes.copyOfRange(4, 4 + size)
            buf.drop(4 + size)
            if (!changed) { s = s.copy(protocol = name, noiseSettable = false); changed = true }
            s = handle(group, code, d, s)
        }
        return emptyList<ByteArray>() to (if (changed) s else null)
    }

    private fun handle(group: Int, code: Int, d: ByteArray, s: BrandState): BrandState = when {
        group == G_DEVICE_INFO && code == C_BATTERY && d.size >= 3 -> s.copy(
            left = level(d[0]), right = level(d[1]), case = level(d[2]),
            leftCharging = charging(d[0]), rightCharging = charging(d[1]), caseCharging = charging(d[2]),
        )
        group == G_DEVICE_INFO && code == C_BATTERY && d.isNotEmpty() -> s.copy(single = level(d[0]), leftCharging = charging(d[0]))
        group == G_DEVICE_INFO && code == C_FIRMWARE -> s.copy(firmware = firmwareText(d) ?: s.firmware)
        group == G_HEARABLE && code == C_NOTIFY_ANC && d.size >= 4 -> {
            val supported = d[1].toInt() and 0xFF
            val modes = buildList {
                if (supported and BIT_OFF != 0) add(NoiseMode.OFF)
                if (supported and BIT_TRANSPARENT != 0) add(NoiseMode.TRANSPARENCY)
                if (supported and (BIT_ANC or BIT_ADAPTIVE) != 0) add(NoiseMode.ANC)
            }
            val current = d[3].toInt() and 0xFF
            val mode = when {
                current and BIT_OFF != 0 -> NoiseMode.OFF
                current and BIT_TRANSPARENT != 0 -> NoiseMode.TRANSPARENCY
                current and (BIT_ANC or BIT_ADAPTIVE) != 0 -> NoiseMode.ANC
                else -> null
            }
            s.copy(noiseModes = modes, noise = mode)
        }
        else -> s
    }

    private fun level(b: Byte) = (b.toInt() and 0x7F).takeIf { it in 0..100 }
    private fun charging(b: Byte) = b.toInt() and 0x80 != 0 && (b.toInt() and 0x7F) != 0x7F

    companion object {
        val UUID_STREAM: UUID = UUID.fromString("df21fe2c-2515-4fdb-8886-f12c4d67927c")

        const val G_DEVICE_INFO = 0x03
        const val C_BATTERY = 0x03
        const val C_FIRMWARE = 0x09
        const val G_HEARABLE = 0x08
        const val C_GET_ANC = 0x11
        const val C_NOTIFY_ANC = 0x13

        // Noise control toggles, most significant bit first.
        private const val BIT_TRANSPARENT = 0x80
        private const val BIT_ADAPTIVE = 0x40
        private const val BIT_OFF = 0x20
        private const val BIT_ANC = 0x08
        private const val MAX_DATA = 1024

        fun frame(group: Int, code: Int, data: ByteArray = byteArrayOf()): ByteArray {
            val out = ByteArray(4 + data.size)
            out[0] = group.toByte(); out[1] = code.toByte()
            out[2] = (data.size shr 8).toByte(); out[3] = data.size.toByte()
            data.copyInto(out, 4)
            return out
        }
    }
}
