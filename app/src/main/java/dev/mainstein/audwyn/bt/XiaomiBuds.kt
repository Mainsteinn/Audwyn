package dev.mainstein.audwyn.bt

import java.security.SecureRandom
import java.util.UUID

/**
 * Xiaomi and Redmi Buds control protocol (RFCOMM service 0xFD2D).
 * Frame: FE DC BA, type, opcode, length (BE16, counts status + sequence + payload), [status for responses],
 * sequence, payload, EF. Types: C4 phone request, C0 earbuds request, C7 earbuds notification, 04 response.
 *
 * The earbuds only talk after a mutual challenge-response handshake ([XiaomiAuth]). Battery comes as one byte per
 * earbud and the case (top bit = charging, FF = unknown) inside tag-length-value lists; the noise mode is 0 off,
 * 1 noise cancelling, 2 transparency.
 */
class XiaomiBuds(private val random: SecureRandom = SecureRandom(), private val hasNoise: Boolean = true) : BrandProtocol {
    override val name = "Xiaomi"
    override val uuids: List<UUID> = listOf(UUID_CTRL)
    override val initialState = BrandState(noiseModes = if (hasNoise) ALL_MODES else emptyList())

    private val buf = FrameBuffer()
    private var seq = 0

    override fun hello(): List<ByteArray> {
        val challenge = ByteArray(16).also(random::nextBytes)
        return listOf(request(OP_AUTH_CHALLENGE, byteArrayOf(1) + challenge))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> =
        if (mode in state.noiseModes) listOf(request(OP_ANC, byteArrayOf(2, 4, code(mode)))) else emptyList()

    override fun readNoise() = listOf(request(OP_RUN_INFO, ALL))

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        val out = ArrayList<ByteArray>()
        var s = state
        var changed = false
        while (buf.size > 0) {
            if (buf[0] != 0xFE || (buf.size > 1 && buf[1] != 0xDC) || (buf.size > 2 && buf[2] != 0xBA)) { buf.drop(1); continue }
            if (buf.size < 7) break
            val length = (buf[5] shl 8) or buf[6]
            val total = 7 + length + 1
            if (length < 1 || length > 1024) { buf.drop(1); continue }
            if (buf.size < total) break
            if (buf[total - 1] != 0xEF) { buf.drop(1); continue }
            val type = buf[3]
            val op = buf[4]
            val isResponse = type and 0x40 == 0
            val head = if (isResponse) 2 else 1
            if (length < head) { buf.drop(total); continue }
            val msgSeq = buf.bytes[7 + head - 1]
            val payload = buf.bytes.copyOfRange(7 + head, 7 + length)
            buf.drop(total)
            if (!changed) { s = s.copy(protocol = name); changed = true }
            s = handle(type, op, msgSeq, payload, s, out)
        }
        return out.capped() to (if (changed) s else null)
    }

    private fun handle(type: Int, op: Int, msgSeq: Byte, p: ByteArray, s: BrandState, out: MutableList<ByteArray>): BrandState {
        when (op) {
            OP_AUTH_CHALLENGE -> when {
                // The earbuds answered our challenge: confirm.
                type == T_RESPONSE -> out += request(OP_AUTH_CONFIRM, byteArrayOf(1, 0))
                // The earbuds challenge us: answer with the keyed transform of their 16 bytes.
                p.size >= 17 -> out += response(OP_AUTH_CHALLENGE, msgSeq, byteArrayOf(1) + XiaomiAuth.respond(p.copyOfRange(1, 17)))
            }
            OP_AUTH_CONFIRM -> if (type != T_RESPONSE) {
                out += response(OP_AUTH_CONFIRM, msgSeq, byteArrayOf(1))
                out += request(OP_DEVICE_INFO, ALL)
                out += request(OP_RUN_INFO, ALL)
            }
            OP_DEVICE_INFO -> return tlv(p, 1, s) { tag, v, st -> if (tag == 0x07 && v.size >= 3) battery(v, st) else st }
            OP_RUN_INFO -> return tlv(p, 1, s) { tag, v, st -> if (tag == 0x09 && v.isNotEmpty()) noise(v[0], st) else st }
            OP_REPORT_STATUS -> {
                out += response(OP_REPORT_STATUS, msgSeq, byteArrayOf())
                return tlv(p, 1, s) { tag, v, st ->
                    when {
                        tag == 0x00 && v.size >= 3 -> battery(v, st)
                        tag == 0x04 && v.isNotEmpty() -> noise(v[0], st)
                        else -> st
                    }
                }
            }
            OP_NOTIFY_CONFIG -> {
                out += response(OP_NOTIFY_CONFIG, msgSeq, byteArrayOf())
                // Entries here carry one more byte before the tag.
                return tlv(p, 2, s) { tag, v, st -> if (tag == 0x0B && v.isNotEmpty()) noise(v[0], st) else st }
            }
        }
        return s
    }

    /** Walks [len][..][tag][value...] entries, where [tagAt] is the tag's offset after the length byte. */
    private inline fun tlv(p: ByteArray, tagAt: Int, s: BrandState, f: (Int, ByteArray, BrandState) -> BrandState): BrandState {
        var r = s
        var i = 0
        while (i < p.size) {
            val len = p[i].toInt() and 0xFF
            if (len < tagAt || i + 1 + len > p.size) break
            val tag = p[i + tagAt].toInt() and 0xFF
            r = f(tag, p.copyOfRange(i + tagAt + 1, i + 1 + len), r)
            i += len + 1
        }
        return r
    }

    private fun battery(v: ByteArray, s: BrandState) = s.copy(
        left = level(v[0]), right = level(v[1]), case = level(v[2]),
        leftCharging = charging(v[0]), rightCharging = charging(v[1]), caseCharging = charging(v[2]),
    )

    private fun noise(b: Byte, s: BrandState) = if (!hasNoise) s else when (b.toInt()) {
        0 -> s.copy(noise = NoiseMode.OFF)
        1 -> s.copy(noise = NoiseMode.ANC)
        2 -> s.copy(noise = NoiseMode.TRANSPARENCY)
        else -> s
    }

    private fun level(b: Byte) = if (b == 0xFF.toByte()) null else (b.toInt() and 0x7F).takeIf { it <= 100 }
    private fun charging(b: Byte) = b != 0xFF.toByte() && b.toInt() and 0x80 != 0
    private fun code(m: NoiseMode): Byte = when (m) { NoiseMode.OFF -> 0; NoiseMode.ANC -> 1; NoiseMode.TRANSPARENCY -> 2; NoiseMode.ADAPTIVE -> 1 }

    private fun request(op: Int, payload: ByteArray) = frame(T_PHONE_REQUEST, op, null, (seq++ and 0xFF).toByte(), payload)
    private fun response(op: Int, msgSeq: Byte, payload: ByteArray) = frame(T_RESPONSE, op, 0, msgSeq, payload)

    companion object {
        val UUID_CTRL: UUID = UUID.fromString("0000fd2d-0000-1000-8000-00805f9b34fb")

        const val T_PHONE_REQUEST = 0xC4
        const val T_RESPONSE = 0x04
        const val OP_DEVICE_INFO = 0x02
        const val OP_ANC = 0x08
        const val OP_RUN_INFO = 0x09
        const val OP_REPORT_STATUS = 0x0E
        const val OP_AUTH_CHALLENGE = 0x50
        const val OP_AUTH_CONFIRM = 0x51
        const val OP_NOTIFY_CONFIG = 0xF4
        private val ALL = byteArrayOf(-1, -1, -1, -1)

        /** The simplest models in each series have no noise control. */
        fun hasNoise(n: String) = !Regex("active|buds [348] lite|\\bplay\\b").containsMatchIn(n)

        fun frame(type: Int, op: Int, status: Int?, seq: Byte, payload: ByteArray): ByteArray {
            val head = if (status != null) 2 else 1
            val length = head + payload.size
            val out = ByteArray(7 + length + 1)
            out[0] = 0xFE.toByte(); out[1] = 0xDC.toByte(); out[2] = 0xBA.toByte()
            out[3] = type.toByte(); out[4] = op.toByte()
            out[5] = (length shr 8).toByte(); out[6] = length.toByte()
            var i = 7
            if (status != null) out[i++] = status.toByte()
            out[i++] = seq
            payload.copyInto(out, i)
            out[out.size - 1] = 0xEF.toByte()
            return out
        }
    }
}

/**
 * The earbuds' challenge-response: a SAFER+ style 128-bit block cipher (8 rounds of mixed XOR/addition keying,
 * exponent/logarithm substitution over GF(257) and a pseudo-Hadamard mixing layer), keyed with the challenge and
 * applied to a fixed block, with the input re-added before the third round.
 */
object XiaomiAuth {
    private const val XOR_LANES = 0x9999 // lanes 0, 3, 4, 7, 8, 11, 12, 15 use XOR-type operations
    private val BLOCK = intArrayOf(0x11, 0x22, 0x33, 0x33, 0x22, 0x11, 0x11, 0x22, 0x33, 0x33, 0x22, 0x11, 0x11, 0x22, 0x33, 0x33)
    private val MIX = arrayOf(
        intArrayOf(2, 1, 1, 1, 4, 2, 1, 1, 2, 2, 4, 2, 4, 4, 16, 8), intArrayOf(2, 1, 1, 1, 4, 2, 1, 1, 1, 1, 2, 1, 2, 2, 8, 4),
        intArrayOf(1, 1, 4, 2, 2, 2, 4, 2, 16, 8, 4, 4, 2, 1, 1, 1), intArrayOf(1, 1, 4, 2, 1, 1, 2, 1, 8, 4, 2, 2, 2, 1, 1, 1),
        intArrayOf(16, 8, 2, 2, 4, 2, 4, 4, 1, 1, 4, 2, 1, 1, 2, 1), intArrayOf(8, 4, 1, 1, 2, 1, 2, 2, 1, 1, 4, 2, 1, 1, 2, 1),
        intArrayOf(2, 2, 4, 2, 4, 4, 16, 8, 2, 1, 1, 1, 4, 2, 1, 1), intArrayOf(1, 1, 2, 1, 2, 2, 8, 4, 2, 1, 1, 1, 4, 2, 1, 1),
        intArrayOf(4, 2, 4, 4, 16, 8, 2, 2, 1, 1, 2, 1, 1, 1, 4, 2), intArrayOf(2, 1, 2, 2, 8, 4, 1, 1, 1, 1, 2, 1, 1, 1, 4, 2),
        intArrayOf(4, 4, 16, 8, 1, 1, 2, 1, 4, 2, 1, 1, 4, 2, 2, 2), intArrayOf(2, 2, 8, 4, 1, 1, 2, 1, 4, 2, 1, 1, 2, 1, 1, 1),
        intArrayOf(1, 1, 2, 1, 1, 1, 4, 2, 4, 4, 16, 8, 2, 2, 4, 2), intArrayOf(1, 1, 2, 1, 1, 1, 4, 2, 2, 2, 8, 4, 1, 1, 2, 1),
        intArrayOf(4, 2, 1, 1, 2, 1, 1, 1, 4, 2, 2, 2, 16, 8, 4, 4), intArrayOf(4, 2, 1, 1, 2, 1, 1, 1, 2, 1, 1, 1, 8, 4, 2, 2),
    )

    /** EXP[i] = 45^i mod 257, with 256 stored as 0; LOG is its inverse. */
    private val EXP = IntArray(256).also { t -> var v = 1; for (i in 0 until 256) { t[i] = v and 0xFF; v = v * 45 % 257 } }
    private val LOG = IntArray(256).also { t -> for (i in 0 until 256) t[EXP[i]] = i }

    private fun xorLane(i: Int) = (1 shl i) and XOR_LANES != 0

    private fun keys(challenge: ByteArray): Array<IntArray> {
        val reg = IntArray(17) { if (it < 16) challenge[it].toInt() and 0xFF else 0 }
        reg[15] = reg[15] xor 6
        reg[16] = (0 until 16).fold(0) { acc, i -> acc xor reg[i] }
        val k = Array(17) { IntArray(16) }
        for (i in 0 until 16) k[0][i] = reg[i]
        for (n in 1..16) {
            for (i in 0 until 17) reg[i] = ((reg[i] shl 3) or (reg[i] ushr 5)) and 0xFF
            for (i in 0 until 16) {
                val bias = EXP[EXP[(17 * (n + 1) + i + 1) and 0xFF]]
                k[n][i] = (reg[(n + i) % 17] + bias) and 0xFF
            }
        }
        return k
    }

    fun respond(challenge: ByteArray): ByteArray {
        require(challenge.size == 16)
        val k = keys(challenge)
        val c = BLOCK.copyOf()
        for (round in 0 until 8) {
            if (round == 2) for (i in 0 until 16) c[i] = if (xorLane(i)) c[i] xor BLOCK[i] else (c[i] + BLOCK[i]) and 0xFF
            val a = k[2 * round]
            val b = k[2 * round + 1]
            for (i in 0 until 16) {
                var v = if (xorLane(i)) c[i] xor a[i] else (c[i] + a[i]) and 0xFF
                v = if (xorLane(i)) EXP[v] else LOG[v]
                c[i] = if (xorLane(i)) (v + b[i]) and 0xFF else v xor b[i]
            }
            val m = c.copyOf()
            for (i in 0 until 16) c[i] = (0 until 16).sumOf { j -> MIX[i][j] * m[j] } and 0xFF
        }
        return ByteArray(16) { i -> (if (xorLane(i)) c[i] xor k[16][i] else (c[i] + k[16][i]) and 0xFF).toByte() }
    }
}
