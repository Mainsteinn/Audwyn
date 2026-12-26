package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * Galaxy Buds control protocol (SPP). Frame: SOM, header, id, payload, CRC16-CCITT (little endian), EOM.
 * The header is two little-endian bytes on Buds+ and later (size with flag bits), or type + size on the 2019 Buds.
 * The earbuds send their extended status once, right after connecting, and later only what changes; they can't be asked.
 */
class SamsungBuds(private val model: Model) : BrandProtocol {

    enum class Noise { CONTROLS, NOISE_REDUCTION_ONLY, AMBIENT_ONLY }

    data class Model(val legacy: Boolean, val uuid: UUID, val noise: Noise)

    override val name = "Galaxy Buds"
    override val uuids: List<UUID> get() = listOf(model.uuid)
    override val initialState = BrandState(
        noiseModes = when (model.noise) {
            Noise.CONTROLS -> listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)
            Noise.NOISE_REDUCTION_ONLY -> listOf(NoiseMode.OFF, NoiseMode.ANC)
            Noise.AMBIENT_ONLY -> listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY)
        },
        extras = buildList {
            add(Extra(X_FIND, "Ring earbuds", Extra.Kind.TOGGLE, value = 0))
            add(Extra(X_EQ, "Earbud EQ", Extra.Kind.CHOICE, listOf("Off", "Bass boost", "Soft", "Dynamic", "Clear", "Treble boost")))
            // Newer models take a longer touch control message whose layout differs per model, so only older ones.
            if (model.uuid != SPP_NEW) add(Extra(X_LOCK, "Touch lock", Extra.Kind.TOGGLE))
        },
    )

    override fun setExtra(id: String, value: Int, state: BrandState): List<ByteArray> = when (id) {
        X_FIND -> listOf(encode(if (value != 0) FIND_START else FIND_STOP, byteArrayOf()))
        X_EQ -> if (value !in 0..5) emptyList() else listOf(
            // The 2019 Buds take (enabled, preset), with presets 5-9; later models one byte, 0 meaning off.
            if (model.legacy) encode(EQUALIZER, byteArrayOf(if (value == 0) 0 else 1, (if (value == 0) 5 else value + 4).toByte()))
            else encode(EQUALIZER, byteArrayOf(value.toByte())),
        )
        X_LOCK -> if (model.uuid == SPP_NEW) emptyList() else listOf(encode(LOCK_TOUCHPAD, byteArrayOf(if (value != 0) 1 else 0)))
        else -> emptyList()
    }

    private val buf = FrameBuffer()
    private val som get() = if (model.legacy) 0xFE else 0xFD
    private val eom get() = if (model.legacy) 0xEE else 0xDD

    override fun hello() = listOf(encode(MANAGER_INFO, byteArrayOf(1, 2, 34)))

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        if (mode !in state.noiseModes) return emptyList()
        return listOf(
            when (model.noise) {
                Noise.CONTROLS -> encode(NOISE_CONTROLS, byteArrayOf(when (mode) { NoiseMode.OFF -> 0; NoiseMode.ANC -> 1; NoiseMode.TRANSPARENCY -> 2; NoiseMode.ADAPTIVE -> return emptyList() }))
                Noise.NOISE_REDUCTION_ONLY -> encode(SET_NOISE_REDUCTION, byteArrayOf(if (mode == NoiseMode.ANC) 1 else 0))
                Noise.AMBIENT_ONLY -> encode(SET_AMBIENT_MODE, byteArrayOf(if (mode == NoiseMode.TRANSPARENCY) 1 else 0))
            },
        )
    }

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        var s = state
        var changed = false
        while (buf.size > 0) {
            if (buf[0] != som) { buf.drop(1); continue }
            if (buf.size < 6) break
            val size = if (model.legacy) buf[2] else (buf[1] or (buf[2] shl 8)) and 0x3FF
            val total = 1 + 2 + size + 1
            if (size < 3) { buf.drop(1); continue }
            if (buf.size < total) break
            val frame = buf.bytes.copyOfRange(0, total)
            val crc = (frame[total - 3].toInt() and 0xFF) or ((frame[total - 2].toInt() and 0xFF) shl 8)
            if ((frame[total - 1].toInt() and 0xFF) != eom || crc16(frame, 3, size - 2) != crc) { buf.drop(1); continue }
            buf.drop(total)
            val id = frame[3].toInt() and 0xFF
            val p = frame.copyOfRange(4, 4 + size - 3)
            val next = handle(id, p, s)
            if (next != null) { s = next; changed = true }
        }
        return emptyList<ByteArray>() to (if (changed) s else null)
    }

    /**
     * Reads where each earbud is from byte [at]. Newer models send a placement per earbud (high nibble left, low nibble
     * right: 1 wearing, 2 out, 3 open case, 4 closed case); the first Galaxy Buds send one wear byte (16 left, 1 right).
     */
    private fun wear(s: BrandState, p: ByteArray, at: Int): BrandState {
        if (p.size <= at) return s
        val v = p[at].toInt() and 0xFF
        return if (model.legacy) {
            if (v !in setOf(0, 1, 16, 17)) s else s.copy(leftInEar = v and 0x10 != 0, rightInEar = v and 0x01 != 0, wearTrusted = true)
        } else {
            fun side(n: Int) = when (n) { 1 -> true; 2, 3, 4 -> false; else -> null }
            s.copy(leftInEar = side(v shr 4), rightInEar = side(v and 0x0F), wearTrusted = true)
        }
    }

    private fun handle(id: Int, p: ByteArray, s: BrandState): BrandState? {
        fun u(i: Int) = p[i].toInt() and 0xFF
        fun pct(v: Int) = v.takeIf { it in 0..100 }
        return when (id) {
            STATUS_UPDATED -> when {
                model.legacy && p.size >= 3 -> wear(s.copy(left = pct(u(1)), right = pct(u(2))), p, 5)
                !model.legacy && p.size >= 7 -> wear(s.copy(
                    left = pct(u(1)), right = pct(u(2)), case = pct(u(6)),
                    leftCharging = p.size > 7 && u(7) and 0x10 != 0,
                    rightCharging = p.size > 7 && u(7) and 0x04 != 0,
                    caseCharging = p.size > 7 && u(7) and 0x01 != 0,
                ), p, 5)
                else -> null
            }
            EXTENDED_STATUS_UPDATED -> when {
                model.legacy && p.size >= 4 -> settings(wear(s.copy(left = pct(u(2)), right = pct(u(3))), p, 6), p)
                !model.legacy && p.size >= 8 -> settings(wear(s.copy(left = pct(u(2)), right = pct(u(3)), case = pct(u(7))), p, 6), p)
                else -> null
            }
            NOISE_CONTROLS_UPDATE -> if (p.isNotEmpty() && model.noise == Noise.CONTROLS) noise(u(0), s) else null
            NOISE_REDUCTION_UPDATED -> if (p.isNotEmpty() && model.noise == Noise.NOISE_REDUCTION_ONLY) noise(u(0), s) else null
            AMBIENT_MODE_UPDATED -> if (p.isNotEmpty() && model.noise == Noise.AMBIENT_ONLY) noise(u(0), s) else null
            // Every command is acknowledged with its id and the value that is now in use.
            ACKNOWLEDGED -> if (p.size >= 2 && u(0) == noiseCommand) noise(u(1), s) else null
            else -> null
        }
    }

    private val noiseCommand = when (model.noise) {
        Noise.CONTROLS -> NOISE_CONTROLS
        Noise.NOISE_REDUCTION_ONLY -> SET_NOISE_REDUCTION
        Noise.AMBIENT_ONLY -> SET_AMBIENT_MODE
    }

    /** Older models say 0 or 1 for the one mode they have. Newer ones also have an adaptive mode, 3, which is none of ours. */
    private fun noise(v: Int, s: BrandState): BrandState = s.copy(
        noise = when {
            v == 0 -> NoiseMode.OFF
            model.noise == Noise.AMBIENT_ONLY -> NoiseMode.TRANSPARENCY
            v == 1 -> NoiseMode.ANC
            v == 2 && model.noise == Noise.CONTROLS -> NoiseMode.TRANSPARENCY
            else -> null
        },
    )

    /** The settings behind the batteries in the extended status. Where they stand differs per generation. */
    private fun settings(state: BrandState, p: ByteArray): BrandState {
        var s = state
        fun u(i: Int) = if (i < p.size) p[i].toInt() and 0xFF else null
        val plus = !model.legacy && model.noise == Noise.AMBIENT_ONLY
        u(if (model.legacy) 7 else if (plus) 8 else 12)?.let { s = noise(it, s) }
        val eq = when {
            model.legacy -> u(11)?.let { if (u(10) == 0) 0 else it - 4 }
            else -> u(if (plus) 11 else 9)
        }
        if (eq in 0..5) s = s.withExtra(X_EQ, eq)
        if (model.uuid != SPP_NEW) u(if (model.legacy || plus) 12 else 10)?.takeIf { it <= 1 }?.let { s = s.withExtra(X_LOCK, it) }
        return s
    }

    fun encode(id: Int, payload: ByteArray): ByteArray {
        val size = 1 + payload.size + 2
        val out = ByteArray(1 + 2 + size + 1)
        out[0] = som.toByte()
        if (model.legacy) { out[1] = 0; out[2] = size.toByte() } else { out[1] = (size and 0xFF).toByte(); out[2] = (size shr 8).toByte() }
        out[3] = id.toByte()
        payload.copyInto(out, 4)
        val crc = crc16(out, 3, 1 + payload.size)
        out[4 + payload.size] = (crc and 0xFF).toByte()
        out[5 + payload.size] = (crc shr 8).toByte()
        out[out.size - 1] = eom.toByte()
        return out
    }

    companion object {
        const val ACKNOWLEDGED = 66
        const val STATUS_UPDATED = 96
        const val EXTENDED_STATUS_UPDATED = 97
        const val NOISE_CONTROLS_UPDATE = 119
        const val NOISE_CONTROLS = 120
        const val SET_AMBIENT_MODE = 128
        const val AMBIENT_MODE_UPDATED = 129
        const val MANAGER_INFO = 136
        const val SET_NOISE_REDUCTION = 152
        const val NOISE_REDUCTION_UPDATED = 155
        const val EQUALIZER = 134
        const val LOCK_TOUCHPAD = 144
        const val FIND_START = 160
        const val FIND_STOP = 161
        const val X_FIND = "find"
        const val X_EQ = "eq"
        const val X_LOCK = "lock"

        val SPP_LEGACY: UUID = UUID.fromString("00001102-0000-1000-8000-00805f9b34fd")
        val SPP_STANDARD: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
        val SPP_NEW: UUID = UUID.fromString("2e73a4ad-332d-41fc-90e2-16bef06523f2")

        /** Galaxy Buds2 and everything after them. */
        val NEWER = Model(false, SPP_NEW, Noise.CONTROLS)

        /** Maps a Bluetooth name to a model, or null when it isn't a Galaxy Buds. */
        fun modelFor(name: String): Model? {
            val n = name.lowercase().replace(" ", "")
            return when {
                !n.contains("buds") -> null
                n.contains("buds+") || n.contains("budsplus") -> Model(false, SPP_STANDARD, Noise.AMBIENT_ONLY)
                n.contains("budslive") -> Model(false, SPP_STANDARD, Noise.NOISE_REDUCTION_ONLY)
                n.contains("budspro") -> Model(false, SPP_STANDARD, Noise.CONTROLS)
                Regex("buds(2|3|4|fe|core|3fe)").containsMatchIn(n) -> NEWER
                n.contains("galaxybuds") -> Model(true, SPP_LEGACY, Noise.AMBIENT_ONLY)
                else -> null
            }
        }

        /** CRC16-CCITT (XModem) over the message id and payload, sent little endian. */
        fun crc16(data: ByteArray, off: Int, len: Int): Int {
            var crc = 0
            for (i in off until off + len) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
                repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
                crc = crc and 0xFFFF
            }
            return crc
        }
    }
}
