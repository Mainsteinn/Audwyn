package dev.mainstein.tunelace.bt

import java.util.UUID

enum class NoiseMode { OFF, TRANSPARENCY, ANC }

/** What a brand protocol reports. Null means "not reported by this device". */
data class BrandState(
    val left: Int? = null,
    val right: Int? = null,
    val case: Int? = null,
    val single: Int? = null,
    val leftCharging: Boolean = false,
    val rightCharging: Boolean = false,
    val caseCharging: Boolean = false,
    val noise: NoiseMode? = null,
    val noiseModes: List<NoiseMode> = emptyList(),
)

/**
 * A vendor control protocol spoken over an RFCOMM channel. Implementations are pure byte-in/byte-out so they can be
 * unit tested; [RfcommLink] owns the socket. All methods are called from the link's single I/O thread.
 */
interface BrandProtocol {
    val uuid: UUID
    val initialState: BrandState

    /** Frames to send right after the socket connects. */
    fun hello(): List<ByteArray>

    /** Feeds received bytes. Returns frames to send back (acks, follow-up queries) and the new state, if it changed. */
    fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?>

    /** Frames that switch the noise mode, or empty when [mode] isn't supported. */
    fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray>

    /** Called about once a second, for protocols that retry or poll. */
    fun tick(now: Long): List<ByteArray> = emptyList()
}

/** Collects stream bytes up to a hard cap, so a misbehaving device can't make us buffer without limit. */
internal class FrameBuffer(private val cap: Int = 4096) {
    var bytes = ByteArray(cap); private set
    var size = 0; private set

    fun append(data: ByteArray, len: Int) {
        if (len > cap) { size = 0; return }
        if (size + len > cap) size = 0
        System.arraycopy(data, 0, bytes, size, len)
        size += len
    }

    fun drop(n: Int) {
        val k = n.coerceIn(0, size)
        System.arraycopy(bytes, k, bytes, 0, size - k)
        size -= k
    }

    operator fun get(i: Int): Int = bytes[i].toInt() and 0xFF
}

object Brands {
    /** Picks a protocol from the device's advertised service UUIDs and its name. */
    fun detect(name: String, uuids: Collection<UUID>): BrandProtocol? {
        val n = name.lowercase()
        if (SonyMdr.V2_UUID in uuids) return SonyMdr(v2 = true)
        if (SonyMdr.V1_UUID in uuids) return SonyMdr(v2 = false)
        if (n.contains("buds")) {
            val model = SamsungBuds.modelFor(name) ?: return null
            if (model.uuid in uuids || uuids.isEmpty()) return SamsungBuds(model)
        }
        return null
    }
}
