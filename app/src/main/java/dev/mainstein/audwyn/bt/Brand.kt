package dev.mainstein.audwyn.bt

import android.bluetooth.BluetoothClass
import java.util.UUID

/** In the order they are shown. [ADAPTIVE], which blends the two around it by itself, is a mode of its own only on AirPods and Beats. */
enum class NoiseMode {
    OFF, TRANSPARENCY, ADAPTIVE, ANC;

    companion object {
        /** What a headset with noise control can be expected to have before it says so itself. */
        val USUAL = listOf(OFF, TRANSPARENCY, ANC)
    }
}

/**
 * A headset setting beyond noise control, shown only for protocols that offer it. [value] is null when unknown. One that
 * is a [detail] is left out of the Basic view.
 */
data class Extra(
    val id: String, val label: String, val kind: Kind, val options: List<String> = emptyList(), val value: Int? = null,
    val detail: Boolean = false,
) {
    /** On or off, one of the options, or several of them at once: [value] then has a bit for each. */
    enum class Kind { TOGGLE, CHOICE, SEVERAL }

    companion object {
        /** A choice of several never gets shorter than this: with one left, there is nothing to switch between. */
        const val FEWEST = 2
    }
}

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
    /** False when the headset reports its noise mode but doesn't let other apps change it. */
    val noiseSettable: Boolean = true,
    /** True after the headset turned down the last pick and stayed with [noise]; many only switch while they are worn. */
    val noiseKept: Boolean = false,
    /** Name of the protocol that answered, for the headset details screen. */
    val protocol: String? = null,
    val extras: List<Extra> = emptyList(),
    /** Firmware version as the headset reports it. */
    val firmware: String? = null,
    /** Whether each earbud is in an ear, for headsets that report it; null when unknown. */
    val leftInEar: Boolean? = null,
    val rightInEar: Boolean? = null,
    /**
     * True once users confirmed this brand's wear sensor reading. Only then does it pause music; until then it is only
     * shown in Tools › Headset report.
     */
    val wearTrusted: Boolean = false,
    /** The exact model, from headsets whose Bluetooth name leaves it open: "AirPods Pro" are three. */
    val model: String? = null,
    /** True while the wearer talks, from headsets that notice. The music steps back then (see SpeechDuck). */
    val talking: Boolean = false,
    /**
     * How strong noise cancelling was when the headset last had it on, for those that forget it unless every change of the
     * mode says it again (see HuaweiBuds). Remembered with the headset's settings.
     */
    val noiseStrength: Int? = null,
) {
    /** True when an earbud is known to be in an ear, false when all known ones are out, null when not reported. */
    val inEar: Boolean? get() = when {
        leftInEar == true || rightInEar == true -> true
        leftInEar == null && rightInEar == null -> null
        else -> false
    }

    /** An earbud or a case at 0 % isn't empty but switched off or out of reach: headsets say that of the side that isn't there. */
    internal fun present() = if (left != 0 && right != 0 && case != 0) this else
        copy(left = left?.takeIf { it > 0 }, right = right?.takeIf { it > 0 }, case = case?.takeIf { it > 0 })

    /**
     * This, first heard from the controls of AirPods, with what their broadcasts already said and the controls may not: which
     * model they are, and the level of a case that is closed by now.
     */
    internal fun after(before: BrandState?) = copy(
        model = model ?: before?.model, case = case ?: before?.case?.takeIf { protocol == AirPodsControl.NAME },
    )

    /**
     * What stays true once the headset can't be heard any more: what it can do, not how full or where it is. The phone's
     * own battery reading takes over then.
     */
    internal fun unheard() = copy(
        left = null, right = null, case = null, single = null, leftCharging = false, rightCharging = false, caseCharging = false,
        leftInEar = null, rightInEar = null, talking = false,
    )

    fun withExtra(id: String, value: Int?) = copy(extras = extras.map { if (it.id == id) it.copy(value = value) else it })
}

/** Where a protocol lives on Bluetooth LE: one service, a characteristic to write to and ones that notify. */
data class GattSpec(val service: UUID, val write: UUID, val notify: List<UUID>, val withResponse: Boolean = true)

/**
 * A vendor control protocol spoken over an RFCOMM or L2CAP channel or a Bluetooth LE GATT service. Implementations are pure
 * byte-in/byte-out so they can be unit tested; [RfcommLink] and [GattLink] own the connection. All methods are called
 * under the link's lock, never concurrently.
 */
interface BrandProtocol {
    /** Shown in the headset details, e.g. "Qualcomm GAIA". */
    val name: String
    /** RFCOMM services to try, in order. Empty for protocols that only run over Bluetooth LE. */
    val uuids: List<UUID>
    /** The L2CAP channel for protocols that use one instead of RFCOMM (see [ClassicL2cap]). [uuids] then only say who has it. */
    val psm: Int? get() = null
    /** The GATT service for protocols that run over Bluetooth LE. Each notification is then one whole message. */
    val gatt: GattSpec? get() = null
    val initialState: BrandState

    /** Frames to send right after the socket connects. */
    fun hello(): List<ByteArray>

    /** Feeds received bytes. Returns frames to send back (acks, follow-up queries) and the new state, if it changed. */
    fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?>

    /**
     * Frames that switch the noise mode, called only for a mode the state offers. Empty when they wait for an answer
     * first: they then come from [receive] or [tick].
     */
    fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray>

    /** Frames that ask the headset for its noise mode, or null for one that only reports it on its own. */
    fun readNoise(): List<ByteArray>? = null

    /** Frames that change one of the state's [Extra] settings, or empty when it can't. */
    fun setExtra(id: String, value: Int, state: BrandState): List<ByteArray> = emptyList()

    /** What to write in the log instead of a message that holds serial numbers or other devices, or null for one without. */
    fun hidden(data: ByteArray, len: Int): String? = null

    /** Called about once a second, for protocols that retry or poll. */
    fun tick(now: Long): List<ByteArray> = emptyList()
}

/** No headset needs this many answers to one piece of data: a flood of small messages must not make the app send one back. */
internal const val MAX_REPLIES = 32
internal fun List<ByteArray>.capped(): List<ByteArray> = take(MAX_REPLIES)

/**
 * How long to wait before each new try for a control link that dropped. One that held for a while starts the count over;
 * one that keeps dropping right after it answered, because another app wants it, is left alone after a few tries.
 */
internal class RetryPlan {
    private var tries = 0

    /** The pause before the next try, after a link that was up for [heldMs], or 0 if it never came up. Null: no more tries. */
    fun next(heldMs: Long): Long? {
        if (heldMs >= STEADY_MS) tries = 0
        return DELAYS_MS.getOrNull(tries)?.also { tries++ }
    }

    companion object {
        const val STEADY_MS = 60_000L
        internal val DELAYS_MS = longArrayOf(2_000, 5_000, 15_000)
    }
}

/** Milliseconds that only ever move forward, for timeouts: the wall clock jumps when the phone syncs its time. */
internal fun monotonicMs(): Long = System.nanoTime() / 1_000_000

/** Firmware strings come from the headset: keep printable ASCII only, short. */
internal fun firmwareText(b: ByteArray): String? =
    b.takeWhile { it != 0.toByte() }.filter { it in 0x20..0x7E }.take(32).map { it.toInt().toChar() }.joinToString("").trim().ifEmpty { null }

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

    /** XOR of bytes [from, to). */
    fun xor(from: Int, to: Int): Int { var x = 0; for (i in from until to) x = x xor bytes[i].toInt(); return x and 0xFF }
}

object Brands {
    /**
     * The protocols worth trying for a headset, most specific first. Vendor protocols are picked by the service
     * UUIDs the headset advertises or by its name; the chip-family and Google Fast Pair protocols are generic and
     * cover many brands. [RfcommLink] tries each in turn and keeps the first one that answers. [l2cap] is false on phones
     * that can't open the channel AirPods use.
     */
    fun candidates(name: String, uuids: Collection<UUID>, l2cap: Boolean = true): List<() -> BrandProtocol> = buildList {
        val n = name.lowercase()
        if (l2cap && AirPodsControl.belongs(name, uuids)) add { AirPodsControl() }
        if (SonyMdr.V2_UUID in uuids) add { SonyMdr(v2 = true) }
        if (SonyMdr.V1_UUID in uuids) add { SonyMdr(v2 = false) }
        // Many brands call their earbuds "Buds", so the Samsung protocol needs the Galaxy name or Samsung's own service,
        // which newer models have whatever they were renamed to.
        val galaxy = if (SamsungBuds.SPP_NEW in uuids) SamsungBuds.NEWER else if (n.contains("galaxy")) SamsungBuds.modelFor(name) else null
        if (galaxy != null && (galaxy.uuid in uuids || uuids.isEmpty())) add { SamsungBuds(galaxy) }
        if (XiaomiBuds.UUID_CTRL in uuids || n.contains("redmi buds") || n.contains("xiaomi buds")) {
            val noise = XiaomiBuds.hasNoise(n)
            add { XiaomiBuds(hasNoise = noise) }
        }
        if (NothingEar.UUID_NOTHING in uuids || NothingEar.matches(n)) {
            val counter = NothingEar.usesCounter(n)
            val noise = NothingEar.hasNoise(n)
            add { NothingEar(counter, noise) }
        }
        if (uuids.any(SoundcoreBuds::isControlService) || SoundcoreBuds.matches(n)) add { SoundcoreBuds.forName(n, uuids) }
        if (OppoBuds.UUID_VENDOR in uuids || OppoBuds.matches(n)) add { OppoBuds(n, uuids) }
        if (HuaweiBuds.matches(n)) add { HuaweiBuds.forName(n) }
        if (SennheiserGaia.UUID_SENNHEISER in uuids || SennheiserGaia.matches(n)) add { SennheiserGaia() }
        if (BoseBmap.matches(n)) add { BoseBmap() }
        if (JabraHeadset.matches(n)) add { JabraHeadset() }
        if (BaseusBuds.matches(n)) add { BaseusBuds() }
        if (OneMoreSonoFlow.matches(n)) add { OneMoreSonoFlow() }
        if (UgreenHiTune.matches(n)) add { UgreenHiTune() }
        if (n.contains("soundpeats")) add { LegacyGaia.soundpeats() }
        if (n.contains("earfun")) add { LegacyGaia.earfun() }
        if (QualcommGaia.UUID_GAIA in uuids || QualcommGaia.likelyByName(n)) add { QualcommGaia() }
        if (FastPairStream.UUID_STREAM in uuids) add { FastPairStream() }
    }

    /** Bluetooth LE protocols. The link picks the one whose service the headset has, so all can be listed. */
    fun gattCandidates(): List<() -> BrandProtocol> = listOf({ JblProtocol4() }, { QualcommGaia(ble = true) })

    /** Brands whose control protocol is only on Bluetooth LE, so that is tried before RFCOMM. */
    fun prefersGatt(name: String): Boolean = JblProtocol4.matches(name.lowercase())

    /** Whether to try Bluetooth LE at all: only for brands known to answer there, never as a blind attempt. */
    fun mayUseGatt(name: String): Boolean = prefersGatt(name) || QualcommGaia.likelyByName(name.lowercase())

    /**
     * The name to recognise a model by. [own] is the headset's, [shown] may be one the user typed in Android's Bluetooth
     * settings ("My earbuds"), which only counts when it is the one of the two that says something.
     */
    fun modelName(own: String?, shown: String): String = if (own.isNullOrBlank() || own != shown && knows(shown) && !knows(own)) shown else own

    private fun knows(name: String) = mayUseGatt(name) || AirPodsParser.matches(name) || SPEAKERS.containsMatchIn(name) || candidates(name, emptyList()).isNotEmpty()

    /**
     * Whether a device says it is something worn on the head. Car stereos, radios, speakers, TVs and receivers get no
     * control link at all, so nothing but Android itself talks to them. An unset class still counts: some earbuds
     * leave it empty, and they need a known name or service before anything is opened. Some speakers claim to be a
     * headset, so the [name] and the [uuids] of those that are known count more.
     */
    fun isHeadphones(deviceClass: Int?, name: String = "", uuids: Collection<UUID> = emptyList()): Boolean =
        !SPEAKERS.containsMatchIn(name) && TRIBIT_SPEAKER !in uuids && wornClass(deviceClass)

    /** Tribit's speakers, which say they are a headset. Tribit makes headphones too, under other names. */
    private val SPEAKERS = Regex("\\b(stormbox|xsound|maxsound|aquaease|thunderbox)", RegexOption.IGNORE_CASE)
    /** The control service of the StormBox Micro 2, which looks like one of Soundcore's and isn't. */
    internal val TRIBIT_SPEAKER: UUID = UUID.fromString("0cf12d31-fac3-4553-bd80-d6832e7c3119")

    private fun wornClass(deviceClass: Int?): Boolean = when (deviceClass) {
        null, BluetoothClass.Device.Major.UNCATEGORIZED, BluetoothClass.Device.AUDIO_VIDEO_UNCATEGORIZED,
        BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET, BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE,
        BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> true
        else -> false
    }
}
