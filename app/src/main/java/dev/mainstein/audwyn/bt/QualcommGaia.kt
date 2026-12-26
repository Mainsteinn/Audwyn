package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Qualcomm GAIA v3, the control protocol of headsets built on Qualcomm QCC chips (Moondrop, EarFun, Sennheiser and
 * many other brands), and of some Bluetrum-based ones that copy it.
 *
 * RFCOMM transport frame: 0xFF, version, flags (bit 0 checksum, bit 1 two-byte length), payload length, then the
 * PDU: vendor (0x001D, big endian), command value, payload, and the optional XOR checksum. The command value packs
 * feature (7 bits), type (2 bits: command, notification, response, error) and command id (7 bits).
 *
 * Battery is feature 13: command 0 lists the batteries (0 whole device, 1 left, 2 right, 3 case), command 1 reads
 * their levels as (type, level) pairs. Noise control lives in one of three features depending on the firmware:
 * audio curation (8), ANC v2 (32) or the original ANC (2). All three are queried and the best one that answers wins.
 */
class QualcommGaia(private val ble: Boolean = false, private val clock: () -> Long = ::monotonicMs) : BrandProtocol {
    override val name = if (ble) "Qualcomm GAIA (LE)" else "Qualcomm GAIA"
    override val uuids: List<UUID> = if (ble) emptyList() else listOf(UUID_GAIA, UUID_SPP)
    // Over LE the same messages go without the RFCOMM transport header: one message per write or notification.
    override val gatt: GattSpec? = if (ble) GattSpec(LE_SERVICE, LE_COMMAND, listOf(LE_RESPONSE, LE_DATA)) else null
    override val initialState = BrandState()

    private enum class Path(val feature: Int, val rank: Int) { CURATION(F_CURATION, 3), ANC_V2(F_ANC_V2, 2), ANC_V1(F_ANC_V1, 1) }

    private val buf = FrameBuffer()
    private var path: Path? = null
    private var batteries: ByteArray = byteArrayOf()
    private var lastPoll = 0L
    // Read-back values differ between firmwares (EDGE 0..2, Space Travel 2 / GA2 0..3), so the answer to the
    // query sent right after a switch teaches which raw value means the mode the user picked.
    private var pending: NoiseMode? = null
    private var pendingAt = 0L
    private val learned = HashMap<Int, NoiseMode>()
    // The raw value before a switch: an answer that still carries it is the old state, not the new mode.
    private var lastRaw: Int? = null
    private var rawBefore: Int? = null

    override fun hello(): List<ByteArray> = wire(listOf(
        frame(F_BATTERY, C_BATTERY_SUPPORTED),
        frame(F_CORE, C_APP_VERSION),
        frame(F_CORE, C_REGISTER, F_BATTERY),
        frame(F_CORE, C_REGISTER, F_CURATION),
        frame(F_CORE, C_REGISTER, F_ANC_V2),
        frame(F_CORE, C_REGISTER, F_ANC_V1),
        frame(F_CURATION, C_GET_MODE),
        frame(F_ANC_V2, C_GET_MODE),
        frame(F_ANC_V1, C_V1_GET_STATE),
    ))

    /** Battery notifications aren't sent by every firmware, so the levels are also read once a minute. */
    override fun tick(now: Long): List<ByteArray> {
        if (now - lastPoll < 60_000) return emptyList()
        val first = lastPoll == 0L
        lastPoll = now
        return if (first) emptyList() else wire(listOf(frame(F_BATTERY, C_BATTERY_LEVELS, batteries)))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val p = path ?: return emptyList()
        if (mode !in state.noiseModes) return emptyList()
        val set = when (p) {
            // Audio curation is set with a bit mask but read back as an index.
            Path.CURATION -> frame(F_CURATION, C_SET_MODE, when (mode) { NoiseMode.OFF -> 1; NoiseMode.ANC -> 2; NoiseMode.TRANSPARENCY -> 4; NoiseMode.ADAPTIVE -> return emptyList() })
            Path.ANC_V2 -> frame(F_ANC_V2, C_SET_MODE, when (mode) { NoiseMode.OFF -> 0; NoiseMode.ANC -> 1; NoiseMode.TRANSPARENCY -> 2; NoiseMode.ADAPTIVE -> return emptyList() })
            Path.ANC_V1 -> frame(F_ANC_V1, C_V1_SET_STATE, if (mode == NoiseMode.ANC) 1 else 0)
        }
        pending = mode
        pendingAt = clock()
        rawBefore = lastRaw
        return wire(listOf(set, query(p)))
    }

    override fun readNoise() = path?.let { wire(listOf(query(it))) }

    override fun setExtra(id: String, value: Int, state: BrandState): List<ByteArray> {
        if (id != X_ANC_TYPE || path != Path.ANC_V2) return emptyList()
        val raw = when (value) { 0 -> 1; 1 -> 4; 2 -> 3; else -> return emptyList() }
        pending = NoiseMode.ANC
        pendingAt = clock()
        rawBefore = lastRaw
        return wire(listOf(frame(F_ANC_V2, C_SET_MODE, raw), query(Path.ANC_V2)))
    }

    private fun wire(frames: List<ByteArray>): List<ByteArray> =
        if (ble) frames.map { it.copyOfRange(HEADER, it.size) } else frames

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        if (ble) {
            // [vendor u16][command u16][payload]
            if (len < 4 || len > data.size) return emptyList<ByteArray>() to null
            val vendor = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
            if (vendor != VENDOR_QTIL) return emptyList<ByteArray>() to null
            val value = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
            val out = ArrayList<ByteArray>()
            val s = handle((value shr 9) and 0x7F, (value shr 7) and 0x03, value and 0x7F, data.copyOfRange(4, len), state.copy(protocol = name), out)
            return wire(out) to s
        }
        buf.append(data, len)
        val out = ArrayList<ByteArray>()
        var s = state
        var changed = false
        while (buf.size > 0) {
            if (buf[0] != SOF) { buf.drop(1); continue }
            if (buf.size < 4) break
            val flags = buf[2]
            val ext = flags and FLAG_LENGTH_EXT != 0
            val header = if (ext) 5 else 4
            if (buf.size < header) break
            val payloadLen = if (ext) (buf[3] shl 8) or buf[4] else buf[3]
            // A bogus length would hold the buffer until it overflows and lose the real frames behind it.
            if (payloadLen > MAX_PAYLOAD) { buf.drop(1); continue }
            val total = header + 4 + payloadLen + (if (flags and FLAG_CHECKSUM != 0) 1 else 0)
            if (buf.size < total) break
            val vendor = (buf[header] shl 8) or buf[header + 1]
            val value = (buf[header + 2] shl 8) or buf[header + 3]
            if (vendor != VENDOR_QTIL) { buf.drop(1); continue }
            // The optional checksum is the XOR of every byte before it, start of frame included.
            if (flags and FLAG_CHECKSUM != 0 && buf.xor(0, total - 1) != buf[total - 1]) { buf.drop(1); continue }
            val payload = buf.bytes.copyOfRange(header + 4, header + 4 + payloadLen)
            buf.drop(total)
            if (!changed) { s = s.copy(protocol = name); changed = true }
            s = handle((value shr 9) and 0x7F, (value shr 7) and 0x03, value and 0x7F, payload, s, out)
        }
        return wire(out.capped()) to (if (changed) s else null)
    }

    private fun handle(feature: Int, type: Int, cmd: Int, p: ByteArray, s: BrandState, out: MutableList<ByteArray>): BrandState {
        when (feature) {
            F_CORE -> if (cmd == C_APP_VERSION && type == T_RESPONSE) return s.copy(firmware = firmwareText(p) ?: s.firmware)
            F_BATTERY -> when {
                cmd == C_BATTERY_SUPPORTED && type == T_RESPONSE -> {
                    batteries = p.filter { it in 0..3 }.distinct().toByteArray()
                    out += frame(F_BATTERY, C_BATTERY_LEVELS, batteries)
                }
                // Older firmware doesn't list its batteries but answers a bare level query with all of them.
                cmd == C_BATTERY_SUPPORTED && type == T_ERROR -> out += frame(F_BATTERY, C_BATTERY_LEVELS)
                cmd == C_BATTERY_LEVELS && (type == T_RESPONSE || type == T_NOTIFICATION) -> return battery(p, s)
            }
            F_CURATION, F_ANC_V2, F_ANC_V1 -> {
                val p0 = Path.entries.first { it.feature == feature }
                when (type) {
                    T_NOTIFICATION -> if (path == p0) out += query(p0)
                    T_RESPONSE -> {
                        val isGet = if (p0 == Path.ANC_V1) cmd == C_V1_GET_STATE else cmd == C_GET_MODE
                        if (!isGet || p.isEmpty()) return s
                        val current = path
                        if (current != null && current.rank > p0.rank) return s
                        path = p0
                        val modes = if (p0 == Path.ANC_V1) listOf(NoiseMode.OFF, NoiseMode.ANC)
                        else listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)
                        val raw = p[0].toInt() and 0xFF
                        val asked = pending?.takeIf { clock() - pendingAt < 5_000 }
                        val stale = asked != null && raw == rawBefore
                        // A stale echo keeps waiting for the real answer; anything else settles the switch.
                        if (!stale) { pending = null; rawBefore = null }
                        lastRaw = raw
                        val known = learned[raw]
                        val noise = if (asked != null && !stale && (known == null || known == asked)) {
                            learned.values.remove(asked)
                            learned[raw] = asked
                            asked
                        } else if (asked != null && !stale) {
                            // Already learned as another mode: likely a button press during the switch, so the table stays.
                            known
                        } else learned[raw] ?: modeOf(p0, raw) ?: s.noise
                        // ANC v2 firmware also has adaptive and wind modes; offer them as a choice of noise cancelling.
                        val extras = if (p0 == Path.ANC_V2) listOf(
                            Extra(X_ANC_TYPE, "Noise cancelling type", Extra.Kind.CHOICE, listOf("Standard", "Adaptive", "Wind"),
                                when (raw) { 1 -> 0; 4 -> 1; 3 -> 2; else -> s.extras.firstOrNull { it.id == X_ANC_TYPE }?.value }),
                        ) else emptyList()
                        return s.copy(noiseModes = modes, noise = noise, extras = extras)
                    }
                }
            }
        }
        return s
    }

    private fun modeOf(p: Path, v: Int): NoiseMode? = when (p) {
        Path.CURATION -> when (v) { 0 -> NoiseMode.OFF; 1 -> NoiseMode.ANC; 2 -> NoiseMode.TRANSPARENCY; else -> null }
        // 3 anti-wind and 4 adaptive are both noise cancelling; 5 "live" lets sound through.
        Path.ANC_V2 -> when (v) { 0 -> NoiseMode.OFF; 1, 3, 4 -> NoiseMode.ANC; 2, 5 -> NoiseMode.TRANSPARENCY; else -> null }
        Path.ANC_V1 -> if (v == 0) NoiseMode.OFF else NoiseMode.ANC
    }

    private fun query(p: Path) = if (p == Path.ANC_V1) frame(F_ANC_V1, C_V1_GET_STATE) else frame(p.feature, C_GET_MODE)

    /** Levels come as (type, level) pairs, sometimes preceded by a count byte. */
    private fun battery(p: ByteArray, s: BrandState): BrandState {
        val pairs = if (p.size % 2 == 1 && (p[0].toInt() and 0xFF) == p.size / 2) p.copyOfRange(1, p.size) else p
        var r = s
        var i = 0
        while (i + 1 < pairs.size) {
            val type = pairs[i].toInt() and 0xFF
            val level = (pairs[i + 1].toInt() and 0xFF).takeIf { it in 0..100 }
            i += 2
            if (level == null) continue
            r = when (type) {
                0 -> r.copy(single = level)
                1 -> r.copy(left = level)
                2 -> r.copy(right = level)
                3 -> r.copy(case = level)
                else -> r
            }
        }
        return r
    }

    companion object {
        val UUID_GAIA: UUID = UUID.fromString("00001107-d102-11e1-9b23-00025b00a5a5")

        private val LE_SERVICE: UUID = UUID.fromString("00001100-d102-11e1-9b23-00025b00a5a5")
        private val LE_COMMAND: UUID = UUID.fromString("00001101-d102-11e1-9b23-00025b00a5a5")
        private val LE_RESPONSE: UUID = UUID.fromString("00001102-d102-11e1-9b23-00025b00a5a5")
        private val LE_DATA: UUID = UUID.fromString("00001103-d102-11e1-9b23-00025b00a5a5")
        private const val HEADER = 4
        private const val MAX_PAYLOAD = 1024
        const val X_ANC_TYPE = "anc_type"

        private const val SOF = 0xFF
        private const val VERSION = 0x04
        private const val FLAG_CHECKSUM = 0x01
        private const val FLAG_LENGTH_EXT = 0x02
        private const val VENDOR_QTIL = 0x001D

        const val T_COMMAND = 0
        const val T_NOTIFICATION = 1
        const val T_RESPONSE = 2
        const val T_ERROR = 3

        const val F_CORE = 0
        const val F_ANC_V1 = 2
        const val F_CURATION = 8
        const val F_BATTERY = 13
        const val F_ANC_V2 = 32

        const val C_REGISTER = 7
        const val C_APP_VERSION = 5
        const val C_GET_MODE = 3
        const val C_SET_MODE = 4
        const val C_V1_GET_STATE = 1
        const val C_V1_SET_STATE = 2
        const val C_BATTERY_SUPPORTED = 0
        const val C_BATTERY_LEVELS = 1

        /** Brands that build on Qualcomm GAIA, tried even when the headset doesn't list the GAIA service. */
        private val NAMES = listOf("moondrop", "space travel", "earfun", "momentum", "fiio", "edifier", "tozo", "qcy", "1more")
        fun likelyByName(lowerName: String) = NAMES.any { lowerName.contains(it) }

        fun frame(feature: Int, cmd: Int, vararg payload: Int) = frame(feature, cmd, ByteArray(payload.size) { payload[it].toByte() })

        fun frame(feature: Int, cmd: Int, payload: ByteArray, type: Int = T_COMMAND): ByteArray {
            require(payload.size <= 0xFF)
            val value = (feature shl 9) or (type shl 7) or (cmd and 0x7F)
            val out = ByteArray(8 + payload.size)
            out[0] = SOF.toByte(); out[1] = VERSION.toByte(); out[2] = 0; out[3] = payload.size.toByte()
            out[4] = 0x00; out[5] = VENDOR_QTIL.toByte()
            out[6] = (value shr 8).toByte(); out[7] = value.toByte()
            payload.copyInto(out, 8)
            return out
        }
    }
}
