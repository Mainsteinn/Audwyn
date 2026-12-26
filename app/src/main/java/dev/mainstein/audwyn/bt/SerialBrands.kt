package dev.mainstein.audwyn.bt

import java.util.UUID

/** The Bluetooth serial port service many vendors run their app protocol on. */
val UUID_SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

/**
 * Baseus Bowie earbuds. Requests are `BA id [value]`, replies `AA id ...` with a fixed length per id.
 * Status (01) makes the earbuds dump their state, earbud battery is `AA 02 L 00 R 01`, case battery `AA 27 C 00`.
 * These models have no noise control.
 */
class BaseusBuds : BrandProtocol {
    override val name = "Baseus"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()
    private val buf = FrameBuffer()
    private var lastPoll = 0L

    override fun hello() = listOf(byteArrayOf(REQ, 0x01))
    override fun setNoise(mode: NoiseMode, state: BrandState) = emptyList<ByteArray>()

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 60_000L) return emptyList()
        lastPoll = now
        return listOf(byteArrayOf(REQ, 0x02))
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 2) {
            if (buf[0] != REPLY) { buf.drop(1); continue }
            val id = buf[1]
            val size = LENGTHS[id]
            if (size == null) { buf.drop(1); continue }
            if (buf.size < size) break
            when (id) {
                0x02 -> { s = s.copy(left = level(buf[2]), right = level(buf[4])); changed = true }
                0x27 -> { s = s.copy(case = level(buf[2])); changed = true }
                else -> if (!changed && s.protocol == null) changed = true
            }
            buf.drop(size)
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    /** A bud resting in a closed case reads 0, which means "not known" rather than empty. */
    private fun level(v: Int) = v.takeIf { it in 1..100 }

    companion object {
        private const val REQ: Byte = 0xBA.toByte()
        private const val REPLY = 0xAA
        private val LENGTHS = mapOf(
            0x02 to 6, 0x19 to 7, 0x21 to 5, 0x23 to 3, 0x24 to 3, 0x27 to 4,
            0x30 to 3, 0x31 to 3, 0x36 to 3, 0x42 to 3, 0x53 to 3, 0x54 to 3,
        )

        fun matches(n: String) = n.contains("baseus") || n.contains("bowie")
    }
}

/**
 * 1MORE SonoFlow headphones. Requests `11 01 00 cmd flags(3) check(2) [value]`, replies `01 01 00 cmd ...`.
 * Device info (4E) carries the battery at offset 13, noise state (5F) its mode at offset 9: 0 off, 1 ANC,
 * 3 transparency. The two check bytes are fixed per command as the vendor app sends them.
 */
class OneMoreSonoFlow : BrandProtocol {
    override val name = "1MORE"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()
    private val buf = FrameBuffer()
    private var lastPoll = 0L

    override fun hello() = listOf(INFO, NOISE_GET)

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 60_000L) return emptyList()
        lastPoll = now
        return listOf(INFO)
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val v: Byte = when (mode) { NoiseMode.OFF -> 0; NoiseMode.ANC -> 1; NoiseMode.TRANSPARENCY -> 3; NoiseMode.ADAPTIVE -> return emptyList() }
        return listOf(byteArrayOf(0x11, 0x01, 0x00, 0x5E, 0x00, 0x01, 0x00, 0x13, 0x5C, v), NOISE_GET)
    }

    override fun readNoise() = listOf(NOISE_GET)

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 10) {
            if (buf[0] != 0x01 || buf[1] != 0x01 || buf[2] != 0x00) { buf.drop(1); continue }
            when (buf[3]) {
                0x4E -> {
                    if (buf.size < 19) break
                    s = s.copy(single = buf[13].takeIf { it <= 100 }); changed = true
                    buf.drop(19)
                }
                0x5F -> {
                    val mode = when (buf[9]) { 0 -> NoiseMode.OFF; 1 -> NoiseMode.ANC; 3 -> NoiseMode.TRANSPARENCY; else -> null }
                    s = s.copy(noise = mode, noiseModes = ALL_MODES); changed = true
                    buf.drop(10)
                }
                0x6C, 0x77 -> buf.drop(10)
                else -> buf.drop(1)
            }
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    companion object {
        private val INFO = byteArrayOf(0x11, 0x01, 0x00, 0x4E, 0x00, 0x00, 0x00, 0x1C, 0x42)
        private val NOISE_GET = byteArrayOf(0x11, 0x01, 0x00, 0x5F, 0x00, 0x00, 0x00, 0x0C, 0x43)
        fun matches(n: String) = n.contains("sonoflow")
    }
}

/**
 * Ugreen HiTune headphones. Requests `AA BB CC cmd len data crc16`, replies `DD EE FF cmd status len data crc16`
 * (CRC over everything after the 3 byte header, little endian), and spontaneous reports `85 86 87 ? cmd data`.
 * Device state (04) holds the battery in its first bytes and the noise byte at offset 3; setting the noise (09) is
 * answered with the byte now in use. Noise bytes: high nibble is the cancelling depth (A deep, B medium, C light,
 * D adaptive), low nibble 0 off, 1 cancelling, 2 transparency.
 */
class UgreenHiTune : BrandProtocol {
    override val name = "Ugreen"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()
    private val buf = FrameBuffer()
    private var lastPoll = 0L
    /** The cancelling depth in use, kept when switching. */
    private var depth = 0xD0

    override fun hello() = readNoise()

    override fun readNoise() = listOf(packet(CMD_STATE, byteArrayOf(0)))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 60_000L) return emptyList()
        lastPoll = now
        return readNoise()
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val v = when (mode) { NoiseMode.OFF -> 0; NoiseMode.ANC -> 1; NoiseMode.TRANSPARENCY -> 2; NoiseMode.ADAPTIVE -> return emptyList() }
        return listOf(packet(CMD_NOISE, byteArrayOf((depth or v).toByte())))
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 5) {
            if (buf[0] == 0x85 && buf[1] == 0x86 && buf[2] == 0x87) {
                val cmd = buf[4]
                val total = 5 + when (cmd) { 1 -> 3; 8 -> 0; 9 -> 2; else -> 1 }
                if (buf.size < total) break
                val p = buf.bytes.copyOfRange(5, total)
                buf.drop(total)
                when (cmd) {
                    1 -> battery(p)?.let { s = s.copy(single = it); changed = true }
                    2 -> if (p.isNotEmpty()) { s = noise(p[0].toInt() and 0xFF, s); changed = true }
                }
                continue
            }
            if (buf[0] == 0xDD && buf[1] == 0xEE && buf[2] == 0xFF) {
                if (buf.size < 6) break
                val size = buf[5]
                val total = 8 + size
                if (buf.size < total) break
                val frame = buf.bytes.copyOfRange(0, total)
                val crc = (frame[total - 2].toInt() and 0xFF) or ((frame[total - 1].toInt() and 0xFF) shl 8)
                if (crc != NothingEar.crc16(frame.copyOfRange(3, total - 2))) { buf.drop(1); continue }
                buf.drop(total)
                val p = frame.copyOfRange(6, 6 + size)
                if (frame[3].toInt() == CMD_STATE && p.isNotEmpty()) {
                    battery(p)?.let { s = s.copy(single = it) }
                    if (p.size > 3) s = noise(p[3].toInt() and 0xFF, s)
                    changed = true
                } else if (frame[3].toInt() == CMD_NOISE && p.isNotEmpty()) {
                    s = noise(p[0].toInt() and 0xFF, s)
                    changed = true
                }
                continue
            }
            buf.drop(1)
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    private fun battery(p: ByteArray): Int? =
        (0 until minOf(p.size, 3)).map { p[it].toInt() and 0xFF }.firstOrNull { it <= 100 }

    private fun noise(v: Int, s: BrandState): BrandState {
        if (v and 0xF0 in 0xA0..0xD0) depth = v and 0xF0
        val mode = when (v and 0x0F) { 0 -> NoiseMode.OFF; 2 -> NoiseMode.TRANSPARENCY; else -> NoiseMode.ANC }
        return s.copy(noise = mode, noiseModes = ALL_MODES)
    }

    companion object {
        private const val CMD_STATE = 4
        private const val CMD_NOISE = 9

        fun packet(cmd: Int, data: ByteArray): ByteArray {
            val out = ByteArray(7 + data.size)
            out[0] = 0xAA.toByte(); out[1] = 0xBB.toByte(); out[2] = 0xCC.toByte()
            out[3] = cmd.toByte(); out[4] = data.size.toByte()
            data.copyInto(out, 5)
            val crc = NothingEar.crc16(out.copyOfRange(3, 5 + data.size))
            out[5 + data.size] = crc.toByte(); out[6 + data.size] = (crc shr 8).toByte()
            return out
        }

        fun matches(n: String) = n.contains("ugreen") || n.contains("hitune")
    }
}

internal val ALL_MODES = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)

/**
 * Earbuds on Qualcomm chips that still speak the older GAIA framing with vendor 0x000A (Soundpeats, EarFun):
 * `FF 03|04 00 len vendor(2) command(2) payload`. Replies may carry command bit 0x8000 and start with a status byte.
 * Battery: left 0306, right 0307, case at a vendor specific command; the level follows the status byte.
 * Noise: one byte, 0 off, 1 cancelling, 2 transparency, read and written with vendor specific commands.
 */
class LegacyGaia private constructor(
    override val name: String,
    override val uuids: List<UUID>,
    private val caseCmd: Int,
    private val noiseGet: Int,
    private val noiseSet: Int,
) : BrandProtocol {
    override val initialState = BrandState()
    private val buf = FrameBuffer()
    private var lastPoll = 0L

    override fun hello() = battery() + frame(noiseGet)

    private fun battery() = listOf(frame(GET_LEFT), frame(GET_RIGHT), frame(caseCmd))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 60_000L) return emptyList()
        lastPoll = now
        return battery()
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val v = when (mode) { NoiseMode.OFF -> 0; NoiseMode.ANC -> 1; NoiseMode.TRANSPARENCY -> 2; NoiseMode.ADAPTIVE -> return emptyList() }
        return listOf(frame(noiseSet, byteArrayOf(v.toByte())), frame(noiseGet))
    }

    override fun readNoise() = listOf(frame(noiseGet))

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 8) {
            if (buf[0] != 0xFF || (buf[1] != 0x04 && buf[1] != 0x03)) { buf.drop(1); continue }
            val checked = buf[2] and 0x01 != 0
            val total = 8 + buf[3] + if (checked) 1 else 0
            if (buf.size < total) break
            val vendor = (buf[4] shl 8) or buf[5]
            if (vendor != VENDOR || (checked && buf.xor(0, total - 1) != buf[total - 1])) { buf.drop(1); continue }
            val command = ((buf[6] shl 8) or buf[7]) and 0x7FFF
            val p = buf.bytes.copyOfRange(8, 8 + buf[3])
            buf.drop(total)
            if (p.size < 2 || p[0].toInt() != 0) continue
            val v = p[1].toInt() and 0xFF
            val level = v.takeIf { it in 1..100 }
            s = when (command) {
                GET_LEFT -> s.copy(left = level)
                GET_RIGHT -> s.copy(right = level)
                caseCmd -> s.copy(case = level)
                noiseGet -> s.copy(
                    noise = when (v) { 0 -> NoiseMode.OFF; 1 -> NoiseMode.ANC; 2 -> NoiseMode.TRANSPARENCY; else -> null },
                    noiseModes = ALL_MODES,
                )
                else -> continue
            }
            changed = true
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    companion object {
        private const val VENDOR = 0x000A
        private const val GET_LEFT = 0x0306
        private const val GET_RIGHT = 0x0307

        fun soundpeats() = LegacyGaia("Soundpeats", listOf(UUID_SPP), 0x0323, 0x0310, 0x0311)
        fun earfun() = LegacyGaia("EarFun", listOf(QualcommGaia.UUID_GAIA, UUID_SPP), 0x0317, 0x0315, 0x0314)

        fun frame(command: Int, payload: ByteArray = byteArrayOf()): ByteArray {
            val out = ByteArray(8 + payload.size)
            out[0] = 0xFF.toByte(); out[1] = 0x04; out[2] = 0; out[3] = payload.size.toByte()
            out[4] = (VENDOR shr 8).toByte(); out[5] = VENDOR.toByte()
            out[6] = (command shr 8).toByte(); out[7] = command.toByte()
            payload.copyInto(out, 8)
            return out
        }
    }
}

/**
 * Bose headphones speaking BMAP over the serial port (QuietComfort 35, Noise Cancelling Headphones 700 and kin).
 * Frame: function block, function, operator (low nibble: 1 get, 2 set-get, 3 status, 4 error), length, payload.
 * Battery is block 2 function 2, one byte percent. Noise: QC 35 style "ANR" (block 1 function 6: 0 off, 1 high,
 * 2 wind, 3 low), NC 700 style "CNC" (block 1 function 5: steps, 10 - level, enabled; level 0 is full awareness).
 */
class BoseBmap : BrandProtocol {
    override val name = "Bose"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()
    private val buf = FrameBuffer()
    private var lastPoll = 0L
    private var cnc = false
    /** The cancelling strength last in use, which switching it back on returns to: of CNC, and of ANR. */
    private var level = 10
    private var strength = 1

    override fun hello() = listOf(
        frame(0, 1, 1),
        frame(9, 2, 2, byteArrayOf(1, 0x37)),
        frame(2, 2, 1),
    ) + readNoise()

    override fun readNoise() = listOf(frame(1, 5, 1), frame(1, 6, 1))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; return emptyList() }
        if (now - lastPoll < 120_000L) return emptyList()
        lastPoll = now
        return listOf(frame(2, 2, 1))
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> = if (cnc) {
        val level = when (mode) { NoiseMode.ANC -> level; NoiseMode.TRANSPARENCY -> 0; NoiseMode.OFF -> return emptyList(); NoiseMode.ADAPTIVE -> return emptyList() }
        // Switching cancelling on resets the level, so the headset wants it more than once.
        List(3) { frame(1, 5, 2, byteArrayOf((10 - level).toByte(), 1)) }
    } else {
        val v = when (mode) { NoiseMode.OFF -> 0; NoiseMode.ANC -> strength; NoiseMode.TRANSPARENCY -> return emptyList(); NoiseMode.ADAPTIVE -> return emptyList() }
        listOf(frame(1, 6, 2, byteArrayOf(v.toByte())))
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size >= 4) {
            val block = buf[0]
            val function = buf[1]
            val op = buf[2] and 0x0F
            if (block > 0x1F || op == 0 || op > 7) { buf.drop(1); continue }
            val total = 4 + buf[3]
            if (buf.size < total) break
            val p = buf.bytes.copyOfRange(4, total)
            buf.drop(total)
            if (op != 3 && op != 6) { if (op != 4 && s.protocol == null) changed = true; continue }
            when {
                block == 2 && function == 2 && p.isNotEmpty() ->
                    s = s.copy(single = (p[0].toInt() and 0xFF).takeIf { it <= 100 })
                block == 1 && function == 5 && p.size >= 3 -> {
                    cnc = true
                    val now = 10 - (p[1].toInt() and 0xFF)
                    val cancelling = p[2].toInt() != 0 && now >= 5
                    if (cancelling) level = now
                    s = s.copy(
                        noise = if (cancelling) NoiseMode.ANC else NoiseMode.TRANSPARENCY, // these models have no Off: disabled CNC is full awareness
                        noiseModes = listOf(NoiseMode.TRANSPARENCY, NoiseMode.ANC),
                    )
                }
                block == 1 && function == 6 && p.isNotEmpty() && !cnc -> {
                    val v = p[0].toInt() and 0xFF
                    if (v in 1..3) strength = v
                    s = s.copy(
                        noise = if (v == 0) NoiseMode.OFF else NoiseMode.ANC,
                        noiseModes = listOf(NoiseMode.OFF, NoiseMode.ANC),
                    )
                }
                else -> if (s.protocol != null) continue
            }
            changed = true
        }
        return emptyList<ByteArray>() to (if (changed) s.copy(protocol = name) else null)
    }

    companion object {
        fun frame(block: Int, function: Int, op: Int, payload: ByteArray = byteArrayOf()): ByteArray =
            byteArrayOf(block.toByte(), function.toByte(), op.toByte(), payload.size.toByte()) + payload

        fun matches(n: String) = n.startsWith("bose ") || n.startsWith("le-bose ")
    }
}

/**
 * Jabra headsets (Evolve2 and similar) over the serial port.
 * Phone: `04 09 seq op feature(2) bytes`, op = 0x46 (get) or 0x86 (set) plus the number of bytes after the feature.
 * Headset: `09 04 seq type feature(2) payload`, type = 0xC6 + payload length, 0xCB error.
 * Battery 1202: level in payload byte 1. Noise 13BE parameter 1: 1 off, 4 cancelling. What the wearer changes on the
 * headset comes in on 0D4C, once its mask is written the way the vendor's app does: 0, then 10, then 210.
 */
class JabraHeadset : BrandProtocol {
    override val name = "Jabra"
    override val uuids = listOf(UUID_SPP)
    override val initialState = BrandState()
    private val buf = FrameBuffer()
    private var seq = 0
    private var lastPoll = 0L
    private var lastBeat = 0L

    override fun hello() = listOf(command(0x46, FEAT_BATTERY)) + readNoise() + listOf(
        command(0x86, FEAT_EVENTS, 0, 0, 0, 0),
        command(0x86, FEAT_EVENTS, 0, 0, 0, 0x10),
        command(0x86, FEAT_EVENTS, 0, 0, 0x02, 0x10),
    )

    override fun readNoise() = listOf(command(0x46, FEAT_ANC, 1))

    override fun tick(now: Long): List<ByteArray> {
        if (lastPoll == 0L) { lastPoll = now; lastBeat = now; return emptyList() }
        return buildList {
            if (now - lastPoll >= 120_000L) { lastPoll = now; add(command(0x46, FEAT_BATTERY)) }
            if (now - lastBeat >= 15_000L) { lastBeat = now; add(command(0x46, FEAT_HEARTBEAT)) }
        }
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val v = when (mode) { NoiseMode.OFF -> 1; NoiseMode.ANC -> 4; NoiseMode.TRANSPARENCY -> return emptyList(); NoiseMode.ADAPTIVE -> return emptyList() }
        return listOf(command(0x86, FEAT_ANC, 1, v)) + readNoise()
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        val out = mutableListOf<ByteArray>()
        while (buf.size >= 6) {
            if (buf[0] != 0x09 || buf[1] != 0x04) { buf.drop(1); continue }
            val type = buf[3]
            val feature = (buf[4] shl 8) or buf[5]
            val total = when {
                feature == FEAT_EVENTS && type in 6 until 0xC6 -> type
                type < 0xC6 -> 6
                type == 0xCB -> 6
                else -> 6 + type - 0xC6
            }
            if (buf.size < total) break
            val p = buf.bytes.copyOfRange(6, total)
            buf.drop(total)
            when {
                feature == FEAT_BATTERY && p.size >= 2 -> {
                    s = s.copy(single = (p[1].toInt() and 0xFF).takeIf { it <= 100 }); changed = true
                }
                feature == FEAT_ANC && type != 0xCB && (p.size == 1 || p.size >= 6) -> {
                    val v = (if (p.size == 1) p[0] else p[3]).toInt() and 0xFF
                    s = s.copy(noise = if (v == 4) NoiseMode.ANC else NoiseMode.OFF, noiseModes = listOf(NoiseMode.OFF, NoiseMode.ANC))
                    changed = true
                }
                feature == FEAT_EVENTS && p.firstOrNull()?.toInt() == 0x09 -> out += readNoise()
            }
        }
        return out.capped() to (if (changed) s.copy(protocol = name) else null)
    }

    private fun command(base: Int, feature: Int, vararg extra: Int): ByteArray {
        val out = byteArrayOf(0x04, 0x09, seq.toByte(), (base + extra.size).toByte(), (feature shr 8).toByte(), feature.toByte()) +
            ByteArray(extra.size) { extra[it].toByte() }
        seq = (seq + 1) and 0xFF
        return out
    }

    companion object {
        private const val FEAT_BATTERY = 0x1202
        private const val FEAT_ANC = 0x13BE
        private const val FEAT_EVENTS = 0x0D4C
        private const val FEAT_HEARTBEAT = 0xFC00
        fun matches(n: String) = n.startsWith("jabra ")
    }
}
