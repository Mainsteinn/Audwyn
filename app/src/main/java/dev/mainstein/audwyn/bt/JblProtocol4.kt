package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Recent JBL headphones and earbuds (Tune 680NC/780NC, Live 4 series, Tune/Vibe/Wave 3 series and others) over
 * Bluetooth LE. Messages are `00 DD`, command u16, packet count, packet index, payload size u16, then the payload;
 * all numbers little-endian. Settings are tag-length-value records; replies and notifications start with a status.
 * The case battery tag isn't documented yet, so only the earbuds or headphone battery is shown.
 * Only reads, the heartbeat and the noise control tags are ever sent: nothing that resets, updates or pairs.
 */
class JblProtocol4 : BrandProtocol {
    override val name = "JBL"
    override val uuids: List<UUID> = emptyList()
    override val gatt = GattSpec(SERVICE, WRITE, listOf(NOTIFY))
    override val initialState = BrandState()

    private var lastBeat = 0L
    private var lastPoll = 0L

    override fun hello(): List<ByteArray> = listOf(
        set(T_HOST_TYPE, 0x01),
        get(T_BATTERY_LEFT, T_BATTERY_RIGHT, T_ANC, T_AMBIENT, T_TALK_THRU, T_FIRMWARE),
    )

    override fun tick(now: Long): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        if (now - lastBeat >= 3_000) { lastBeat = now; out += frame(CMD_SET, tlv(T_HEARTBEAT)) }
        if (now - lastPoll >= 60_000) {
            val first = lastPoll == 0L
            lastPoll = now
            if (!first) out += get(T_BATTERY_LEFT, T_BATTERY_RIGHT)
        }
        return out
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        if (mode !in state.noiseModes) return emptyList()
        val through = if (talkThruOnly) T_TALK_THRU else T_AMBIENT
        val sets = when (mode) {
            NoiseMode.ANC -> listOf(set(T_ANC, ON))
            NoiseMode.TRANSPARENCY -> listOf(set(through, ON))
            NoiseMode.ADAPTIVE -> return emptyList()
            // Off means neither: turning ANC off alone would leave ambient sound on.
            NoiseMode.OFF -> listOfNotNull(
                if (NoiseMode.ANC in state.noiseModes) set(T_ANC, OFF) else null,
                if (NoiseMode.TRANSPARENCY in state.noiseModes) set(through, OFF) else null,
            )
        }
        // Read back, so the screen follows what the headset actually did.
        return sets + readNoise()
    }

    override fun readNoise() = listOf(get(T_ANC, T_AMBIENT, T_TALK_THRU))

    private var talkThruOnly = false
    /** Last value of each noise tag. */
    private val noise = HashMap<Int, Int>()

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        if (len < 8 || len > data.size) return emptyList<ByteArray>() to null
        if (data[1].toInt() and 0xFF != 0xDD) return emptyList<ByteArray>() to null
        val cmd = u16(data, 2)
        val count = data[4].toInt() and 0xFF
        val size = u16(data, 6)
        // Multi-packet messages only carry the equalizer, which isn't read.
        if (count != 1 || 8 + size > len) return emptyList<ByteArray>() to null
        if (cmd != CMD_GET && cmd != CMD_NOTIFY) return emptyList<ByteArray>() to state.copy(protocol = name)
        if (size < 2 || u16(data, 8) != 0) return emptyList<ByteArray>() to state.copy(protocol = name)

        val values = HashMap<Int, Int>()
        var firmware: String? = null
        var i = 10
        val end = 8 + size
        while (i + 4 <= end) {
            val tag = u16(data, i)
            val l = u16(data, i + 2)
            if (i + 4 + l > end) break
            if (l >= 1) values[tag] = data[i + 4].toInt() and 0xFF
            // Three bytes; shown as dotted numbers since the app's own formatting isn't known.
            if (tag == T_FIRMWARE && l == 3) firmware = (0 until 3).joinToString(".") { (data[i + 4 + it].toInt() and 0xFF).toString() }
            i += 4 + l
        }

        var s = state.copy(protocol = name, firmware = firmware ?: state.firmware)
        val left = values[T_BATTERY_LEFT]
        val right = values[T_BATTERY_RIGHT]
        if (left != null && right != null) {
            s = s.copy(left = level(left), right = level(right), leftCharging = charging(left), rightCharging = charging(right))
        } else if (left != null && s.right != null) {
            s = s.copy(left = level(left), leftCharging = charging(left))
        } else if (left != null) {
            s = s.copy(single = level(left), leftCharging = charging(left))
        } else if (right != null && s.left != null) {
            s = s.copy(right = level(right), rightCharging = charging(right))
        }

        if (T_ANC in values || T_AMBIENT in values || T_TALK_THRU in values) {
            // A notification may carry only the tag that changed: the others keep what they last said.
            for (t in intArrayOf(T_ANC, T_AMBIENT, T_TALK_THRU)) values[t]?.let { noise[t] = it }
            // ANC and ambient sound exclude each other: one reported on turns off the other when the message leaves it out.
            // Only tags seen before, so a headset without ANC doesn't gain it.
            if (T_ANC !in values && (values[T_AMBIENT]?.let(::on) == true || values[T_TALK_THRU]?.let(::on) == true)) {
                if (T_ANC in noise) noise[T_ANC] = OFF
            }
            if (values[T_ANC]?.let(::on) == true) {
                for (t in intArrayOf(T_AMBIENT, T_TALK_THRU)) if (t in noise && t !in values) noise[t] = OFF
            }
            val anc = noise[T_ANC]
            val ambient = noise[T_AMBIENT]
            val talk = noise[T_TALK_THRU]
            if (ambient == null && talk != null) talkThruOnly = true
            val modes = buildList {
                add(NoiseMode.OFF)
                if (ambient != null || talk != null || NoiseMode.TRANSPARENCY in state.noiseModes) add(NoiseMode.TRANSPARENCY)
                if (anc != null || NoiseMode.ANC in state.noiseModes) add(NoiseMode.ANC)
            }
            val mode = when {
                anc != null && on(anc) -> NoiseMode.ANC
                (ambient != null && on(ambient)) || (talk != null && on(talk)) -> NoiseMode.TRANSPARENCY
                else -> NoiseMode.OFF
            }
            s = s.copy(noiseModes = modes, noise = mode)
        }
        return emptyList<ByteArray>() to s
    }

    /** Battery tags use one byte: bit 7 is the status flag (set while charging), bits 0-6 the percent. */
    private fun level(v: Int): Int? = (v and 0x7F).takeIf { it in 0..100 }
    private fun charging(v: Int) = v and 0x80 != 0
    private fun on(v: Int) = v and 0x80 != 0

    companion object {
        val SERVICE: UUID = UUID.fromString("65786365-6c70-6f69-6e74-2e636f6d0000")
        val WRITE: UUID = UUID.fromString("65786365-6c70-6f69-6e74-2e636f6d0002")
        val NOTIFY: UUID = UUID.fromString("65786365-6c70-6f69-6e74-2e636f6d0001")

        const val CMD_GET = 0x0001
        const val CMD_SET = 0x0002
        const val CMD_NOTIFY = 0x0003

        const val T_HEARTBEAT = 0x0002
        const val T_BATTERY_LEFT = 0x000D
        const val T_BATTERY_RIGHT = 0x000E
        const val T_ANC = 0x0018
        const val T_AMBIENT = 0x0019
        const val T_TALK_THRU = 0x001A
        const val T_HOST_TYPE = 0x002F
        const val T_FIRMWARE = 0x000C
        private const val ON = 0xFF
        private const val OFF = 0x7F

        /** The only tags this app ever writes. */
        private val WRITABLE = setOf(T_HEARTBEAT, T_ANC, T_AMBIENT, T_TALK_THRU, T_HOST_TYPE)

        fun matches(lowerName: String) = lowerName.startsWith("jbl")

        private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

        private fun tlv(tag: Int, vararg value: Int): ByteArray {
            require(tag in WRITABLE)
            val out = ByteArray(4 + value.size)
            out[0] = tag.toByte(); out[1] = (tag shr 8).toByte()
            out[2] = value.size.toByte(); out[3] = (value.size shr 8).toByte()
            value.forEachIndexed { k, v -> out[4 + k] = v.toByte() }
            return out
        }

        fun set(tag: Int, value: Int) = frame(CMD_SET, tlv(tag, value))

        fun get(vararg tags: Int): ByteArray {
            val p = ByteArray(tags.size * 2)
            tags.forEachIndexed { k, t -> p[2 * k] = t.toByte(); p[2 * k + 1] = (t shr 8).toByte() }
            return frame(CMD_GET, p)
        }

        fun frame(cmd: Int, payload: ByteArray): ByteArray {
            require(cmd == CMD_GET || cmd == CMD_SET)
            val out = ByteArray(8 + payload.size)
            out[0] = 0x00; out[1] = 0xDD.toByte()
            out[2] = cmd.toByte(); out[3] = (cmd shr 8).toByte()
            out[4] = 1; out[5] = 0
            out[6] = payload.size.toByte(); out[7] = (payload.size shr 8).toByte()
            payload.copyInto(out, 8)
            return out
        }
    }
}
