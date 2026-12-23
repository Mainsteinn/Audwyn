package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * OPPO Enco, OnePlus Buds and realme Buds (the same HeyTap protocol).
 *
 * Frame: `AA`, length of the rest as an unsigned LEB128 number, then (little endian) a 16 bit word that is 0 from
 * the phone, command (16 bit), sequence byte, payload length (16 bit), payload. Replies set command bit 0x8000.
 *
 * Battery (0106, also pushed after subscribing): status, count, then (id, level) pairs, id 1 left, 2 right,
 * 3 case, top bit = charging. Noise (010C get, 0404 set, pushed as subscription 03): type 1 is the mode,
 * 1 off, 2 transparency, anything else a cancelling level (4 low, 8 high, 16 normal, 32 adaptive).
 */
class OppoBuds : BrandProtocol {
    override val name = "HeyTap"
    override val uuids: List<UUID> = listOf(UUID_VENDOR, UUID_SPP)
    override val initialState = BrandState()

    private val buf = FrameBuffer()
    private var seq = 0
    private var lastPoll = 0L
    /** The cancelling level last in use, which switching it back on returns to. */
    private var level = MODE_ANC

    override fun hello(): List<ByteArray> = listOf(
        frame(CMD_BATTERY, byteArrayOf()),
        frame(CMD_SUBSCRIBE, byteArrayOf(0x09, SUB_BATTERY.toByte(), SUB_NOISE.toByte())),
    ) + readNoise()

    override fun readNoise() = listOf(frame(CMD_NOISE_GET, byteArrayOf(TYPE_MODE.toByte(), 1)))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 120_000L) return emptyList()
        lastPoll = now
        return listOf(frame(CMD_BATTERY, byteArrayOf()))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val v = when (mode) { NoiseMode.OFF -> MODE_OFF; NoiseMode.TRANSPARENCY -> MODE_TRANSPARENCY; NoiseMode.ANC -> level }
        return listOf(frame(CMD_NOISE_SET, byteArrayOf(TYPE_MODE.toByte(), 1, v.toByte()))) + readNoise()
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 2) {
            if (buf[0] != PREAMBLE) { buf.drop(1); continue }
            var total = 0
            var shift = 0
            var at = 1
            var complete = false
            while (at < buf.size && at <= 3) {
                val b = buf[at++]
                total = total or ((b and 0x7F) shl shift)
                shift += 7
                if (b and 0x80 == 0) { complete = true; break }
            }
            if (!complete) { if (at > 3) { buf.drop(1); continue }; break }
            if (total < 7 || total > MAX_FRAME) { buf.drop(1); continue }
            if (buf.size < at + total) break
            val packet = buf.bytes.copyOfRange(at, at + total)
            val command = (packet[2].toInt() and 0xFF) or ((packet[3].toInt() and 0xFF) shl 8)
            val size = (packet[5].toInt() and 0xFF) or ((packet[6].toInt() and 0xFF) shl 8)
            if (size != total - 7) { buf.drop(1); continue }
            buf.drop(at + total)
            val p = packet.copyOfRange(7, total)
            val next = when (command) {
                CMD_BATTERY or RESPONSE -> battery(p, s)
                CMD_PUSH -> when (p.firstOrNull()?.toInt()) {
                    SUB_BATTERY -> battery(p, s)
                    SUB_NOISE -> noise(p, s)
                    else -> null
                }
                CMD_NOISE_GET or RESPONSE -> noise(p, s)
                CMD_SUBSCRIBE or RESPONSE, CMD_NOISE_SET or RESPONSE -> s
                else -> null
            } ?: continue
            s = next.copy(protocol = name)
            changed = true
        }
        return emptyList<ByteArray>() to (if (changed) s else null)
    }

    private fun battery(p: ByteArray, s: BrandState): BrandState? {
        if (p.size < 2) return null
        var out = s
        var i = 2
        while (i + 1 < p.size) {
            val id = p[i].toInt() and 0xFF
            val v = p[i + 1].toInt() and 0xFF
            i += 2
            if (id == 0xFF) continue
            val level = (v and 0x7F).takeIf { it <= 100 }
            val charging = v and 0x80 != 0
            out = when (id) {
                1 -> out.copy(left = level, leftCharging = charging)
                2 -> out.copy(right = level, rightCharging = charging)
                3 -> out.copy(case = level, caseCharging = charging)
                else -> out
            }
        }
        return out
    }

    /** `[status or push type, type, (1), value]`. */
    private fun noise(p: ByteArray, s: BrandState): BrandState? {
        if (p.size < 3) return null
        val type = p[1].toInt() and 0xFF
        if (type != TYPE_MODE) return s
        val v = p[p.size - 1].toInt() and 0xFF
        val mode = when (v) {
            MODE_OFF -> NoiseMode.OFF
            MODE_TRANSPARENCY -> NoiseMode.TRANSPARENCY
            0 -> return null
            else -> { level = v; NoiseMode.ANC }
        }
        return s.copy(noise = mode, noiseModes = ALL_MODES)
    }

    internal fun frame(command: Int, payload: ByteArray): ByteArray {
        val total = 7 + payload.size
        val lenBytes = buildList {
            var v = total
            do { val b = v and 0x7F; v = v ushr 7; add(if (v != 0) b or 0x80 else b) } while (v != 0)
        }
        val out = ByteArray(1 + lenBytes.size + total)
        out[0] = PREAMBLE.toByte()
        lenBytes.forEachIndexed { i, b -> out[1 + i] = b.toByte() }
        val h = 1 + lenBytes.size
        out[h + 2] = command.toByte(); out[h + 3] = (command shr 8).toByte()
        out[h + 4] = seq.toByte(); seq = (seq + 1) and 0xFF
        out[h + 5] = payload.size.toByte(); out[h + 6] = (payload.size shr 8).toByte()
        payload.copyInto(out, h + 7)
        return out
    }

    companion object {
        val UUID_VENDOR: UUID = UUID.fromString("0000079a-d102-11e1-9b23-00025b00a5a5")
        private const val PREAMBLE = 0xAA
        private const val MAX_FRAME = 2048
        private const val RESPONSE = 0x8000
        const val CMD_BATTERY = 0x0106
        const val CMD_SUBSCRIBE = 0x0205
        const val CMD_PUSH = 0x0204
        const val CMD_NOISE_GET = 0x010C
        const val CMD_NOISE_SET = 0x0404
        private const val SUB_BATTERY = 1
        private const val SUB_NOISE = 3
        private const val TYPE_MODE = 1
        private const val MODE_OFF = 1
        private const val MODE_TRANSPARENCY = 2
        private const val MODE_ANC = 8

        fun matches(n: String) =
            n.startsWith("oppo enco") || n.startsWith("oneplus buds") || n.startsWith("realme buds") || n.startsWith("enco ")
    }
}
