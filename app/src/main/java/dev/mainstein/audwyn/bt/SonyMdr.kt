package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Sony headphones control protocol ("MDR"), V1 for WH-1000XM4/WF-1000XM4 and older, V2 for XM5 and newer.
 * Frame: 0x3E, escaped(type, seq, size BE32, payload, sum8), 0x3C. Every data frame is acknowledged, and the
 * headphones expect one command at a time, so outgoing commands wait in a queue until the previous one is acked.
 * Noise settings are changed by echoing back the last parameter block the headphones reported, so the fields we
 * don't touch (ambient level, voice focus, adaptive settings) keep their values.
 */
class SonyMdr(private val v2: Boolean, private val clock: () -> Long = ::monotonicMs) : BrandProtocol {
    override val name = if (v2) "Sony (v2)" else "Sony"
    override val uuids: List<UUID> = listOf(if (v2) V2_UUID else V1_UUID)
    override val initialState = BrandState()

    private val buf = FrameBuffer()
    private val queue = ArrayDeque<ByteArray>()
    private var seq = 0
    private var waitingSince = 0L
    private var inFlight: ByteArray? = null
    private var retried = false
    private var ncParam: ByteArray? = null

    override fun hello(): List<ByteArray> {
        val batteryCmd = if (v2) 0x22 else 0x10
        queue += bytes(0x00, 0x00)
        queue += bytes(batteryCmd, 0x00)
        queue += bytes(batteryCmd, 0x01)
        queue += bytes(batteryCmd, 0x02)
        if (v2) listOf(0x17, 0x19, 0x13, 0x22).forEach { queue += bytes(NC_GET, it) } else queue += bytes(NC_GET, 0x02)
        return next()
    }

    /** Sends the next queued command when nothing is in flight, or when the last one went unanswered. */
    override fun tick(now: Long): List<ByteArray> {
        if (waitingSince == 0L || now - waitingSince <= 1500) return emptyList()
        val cmd = inFlight
        // Resend an unanswered command once with the same sequence number, then move on.
        if (cmd != null && !retried) { retried = true; waitingSince = now; return listOf(pack(DATA_MDR, seq, cmd)) }
        waitingSince = 0
        return next()
    }

    private fun next(): List<ByteArray> {
        if (waitingSince != 0L) return emptyList()
        val cmd = queue.removeFirstOrNull() ?: run { inFlight = null; return emptyList() }
        inFlight = cmd
        retried = false
        waitingSince = clock()
        return listOf(pack(DATA_MDR, seq, cmd))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val p = ncParam?.copyOf() ?: return emptyList()
        if (mode !in state.noiseModes) return emptyList()
        p[0] = NC_SET.toByte()
        val type = p[1].toInt() and 0xFF
        if (!v2) {
            // V1 NOISE_CANCELLING_AND_AMBIENT_SOUND_MODE: effect, ncType, ncValue, asmType, asmId, asmValue
            val wasOn = p[2].toInt() != 0
            val dualSingle = p[3].toInt() == 2
            p[2] = when { mode == NoiseMode.OFF -> 0; wasOn -> 0x11; else -> 0x01 }.toByte()
            if (mode != NoiseMode.OFF) p[4] = (if (mode == NoiseMode.ANC) (if (dualSingle) 2 else 1) else 0).toByte()
            p[5] = 1
            if (mode == NoiseMode.TRANSPARENCY && p[7].toInt() == 0) p[7] = 17
            if (mode == NoiseMode.ANC) p[7] = 0
        } else {
            p[2] = 1 // CHANGED
            when (type) {
                0x17, 0x19 -> {
                    p[3] = if (mode == NoiseMode.OFF) 0 else 1
                    if (mode != NoiseMode.OFF) p[4] = if (mode == NoiseMode.ANC) 0 else 1
                    if (mode == NoiseMode.TRANSPARENCY && p[6].toInt() == 0) p[6] = 10
                }
                0x13 -> {
                    p[3] = if (mode == NoiseMode.OFF) 0 else 1
                    if (mode != NoiseMode.OFF) p[4] = if (mode == NoiseMode.ANC) 1 else 0
                }
                0x22 -> p[3] = if (mode == NoiseMode.OFF) 0 else 1
                else -> return emptyList()
            }
        }
        queue.removeAll { it.size > 1 && it[0].toInt() == NC_SET }
        queue += p
        return next()
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        val out = ArrayList<ByteArray>()
        var s = state
        var changed = false
        while (buf.size > 0) {
            if (buf[0] != START) { buf.drop(1); continue }
            var end = -1
            for (i in 1 until buf.size) if (buf[i] == END) { end = i; break }
            if (end < 0) break
            val body = unescape(buf.bytes, 1, end - 1)
            val ok = body != null && body.size >= 7 && run {
                var sum = 0
                for (i in 0 until body.size - 1) sum += body[i].toInt() and 0xFF
                val size = ((body[2].toInt() and 0xFF) shl 24) or ((body[3].toInt() and 0xFF) shl 16) or
                    ((body[4].toInt() and 0xFF) shl 8) or (body[5].toInt() and 0xFF)
                (sum and 0xFF) == (body.last().toInt() and 0xFF) && size == body.size - 7
            }
            // A stray start byte: skip only it, so the real frame that follows still parses.
            if (!ok) { buf.drop(1); continue }
            buf.drop(end + 1)
            body!!
            val type = body[0].toInt() and 0xFF
            val rseq = body[1].toInt() and 0xFF
            val size = body.size - 7
            if (type == ACK) {
                seq = rseq
                waitingSince = 0
                out += next()
                continue
            }
            out += pack(ACK, 1 - rseq, ByteArray(0))
            if (type == DATA_MDR && size > 0) {
                val next = handle(body.copyOfRange(6, 6 + size), s)
                if (next != null) { s = next; changed = true }
            }
        }
        return out.capped() to (if (changed) s else null)
    }

    private fun handle(p: ByteArray, s: BrandState): BrandState? {
        fun u(i: Int) = if (i < p.size) p[i].toInt() and 0xFF else -1
        fun pct(i: Int) = u(i).takeIf { it in 0..100 }
        fun charging(i: Int) = u(i) == 1
        val cmd = u(0)
        val battery = if (v2) cmd == 0x23 || cmd == 0x25 else cmd == 0x11 || cmd == 0x13
        if (battery && p.size >= 4) return when (u(1)) {
            0 -> s.copy(single = pct(2), leftCharging = charging(3))
            1 -> if (p.size >= 6) s.copy(left = pct(2), leftCharging = charging(3), right = pct(4), rightCharging = charging(5)) else null
            2 -> s.copy(case = pct(2), caseCharging = charging(3))
            else -> null
        }
        if (cmd == NC_RET || cmd == NC_NTFY) {
            val type = u(1)
            val rank = rank(type)
            if (rank < 0 || p.size < minSize(type)) return null
            val current = ncParam
            if (current != null && rank(current[1].toInt() and 0xFF) > rank) return null
            ncParam = p.copyOf()
            return s.copy(noise = modeOf(p), noiseModes = modesOf(type))
        }
        return null
    }

    private fun rank(type: Int) = when {
        !v2 -> if (type == 0x02) 1 else -1
        type == 0x17 || type == 0x19 -> 3
        type == 0x13 -> 2
        type == 0x22 -> 1
        else -> -1
    }

    private fun minSize(type: Int) = when {
        !v2 -> 8
        type == 0x17 || type == 0x19 || type == 0x13 -> 7
        else -> 6
    }

    private fun modesOf(type: Int) = if (v2 && type == 0x22) listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY)
    else listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)

    private fun modeOf(p: ByteArray): NoiseMode {
        val type = p[1].toInt() and 0xFF
        return if (!v2) when {
            p[2].toInt() == 0 -> NoiseMode.OFF
            p[4].toInt() != 0 -> NoiseMode.ANC
            else -> NoiseMode.TRANSPARENCY
        } else when {
            p[3].toInt() == 0 -> NoiseMode.OFF
            type == 0x22 -> NoiseMode.TRANSPARENCY
            type == 0x13 -> if (p[4].toInt() != 0) NoiseMode.ANC else NoiseMode.TRANSPARENCY
            else -> if (p[4].toInt() == 0) NoiseMode.ANC else NoiseMode.TRANSPARENCY
        }
    }

    companion object {
        val V2_UUID: UUID = UUID.fromString("956C7B26-D49A-4BA8-B03F-B17D393CB6E2")
        val V1_UUID: UUID = UUID.fromString("96CC203E-5068-46AD-B32D-E316F5E069BA")
        const val ACK = 0x01
        const val DATA_MDR = 0x0C
        const val NC_GET = 0x66
        const val NC_RET = 0x67
        const val NC_SET = 0x68
        const val NC_NTFY = 0x69
        private const val START = 0x3E
        private const val END = 0x3C
        private const val ESC = 0x3D

        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        fun pack(type: Int, seq: Int, payload: ByteArray): ByteArray {
            val raw = ByteArray(payload.size + 7)
            raw[0] = type.toByte(); raw[1] = seq.toByte()
            raw[2] = (payload.size ushr 24).toByte(); raw[3] = (payload.size ushr 16).toByte()
            raw[4] = (payload.size ushr 8).toByte(); raw[5] = payload.size.toByte()
            payload.copyInto(raw, 6)
            var sum = 0
            for (i in 0 until raw.size - 1) sum += raw[i].toInt() and 0xFF
            raw[raw.size - 1] = sum.toByte()
            val out = java.io.ByteArrayOutputStream(raw.size * 2 + 2)
            out.write(START)
            for (b in raw) {
                val v = b.toInt() and 0xFF
                if (v == 0x3C || v == 0x3D || v == 0x3E) { out.write(ESC); out.write(v and 0xEF) } else out.write(v)
            }
            out.write(END)
            return out.toByteArray()
        }

        fun unescape(src: ByteArray, off: Int, len: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream(len)
            var i = off
            while (i < off + len) {
                val v = src[i].toInt() and 0xFF
                if (v == ESC) {
                    if (i + 1 >= off + len) return null
                    val e = src[i + 1].toInt() and 0xFF
                    if (e != 0x2C && e != 0x2D && e != 0x2E) return null
                    out.write(e or 0x10); i += 2
                } else { out.write(v); i++ }
            }
            return out.toByteArray()
        }
    }
}
