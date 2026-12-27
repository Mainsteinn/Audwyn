package dev.mainstein.audwyn.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class Headset(
    val address: String,
    val name: String,
    val battery: Int? = null,
    val codec: CodecInfo? = null,
    val brand: BrandState? = null,
    /** RFCOMM services the headset advertises, shown in the headset details to help add new models. */
    val services: List<String> = emptyList(),
    /** What the control link is doing: the protocol in use, or why there is none. */
    val link: String? = null,
    /** True while a control link is still being tried, so the UI can say it is connecting. */
    val linking: Boolean = false,
    /** True when the headset's own controls couldn't be opened although it has them: most likely another app holds them. */
    val busy: Boolean = false,
    /** False for car stereos, radios, speakers and other devices that aren't worn: they are only shown, never controlled. */
    val headphones: Boolean = true,
    /** What the model is recognised by: the headset's own name, which the user may have replaced in Android's settings. */
    val model: String = name,
) {
    /** Whether trying the control link again makes sense: it was lost, taken by another app, or nothing answered. */
    val canRetry: Boolean get() = headphones && !linking && link != null && link != HeadsetMonitor.HELD && !appleShut &&
        (brand == null || brand.protocol == AirPodsParser.PROTOCOL || busy || lost)

    /** AirPods, or Beats with Apple's chip. */
    val apple: Boolean get() = headphones && (AirPodsControl.SERVICE.toString() in services || AirPodsParser.matches(model))

    /** AirPods themselves, which have no app of their own on Android. Beats do. */
    val airPods: Boolean get() = apple && !model.contains("beats", ignoreCase = true)

    /** Whether their controls stay closed because of this phone: they weren't tried, or it couldn't open them. */
    val appleShut: Boolean get() = link == HeadsetMonitor.APPLE_UNTRIED || link == HeadsetMonitor.APPLE_REFUSED

    /** Which AirPods they are, where that is known. */
    internal val appleModel: AppleModel? get() = AppleModel.ofTitle(brand?.model)

    /** Whether a control link that worked is gone for good. */
    val lost: Boolean get() = link?.endsWith(LOST) == true

    /** The protocol in use and, when it isn't simply working, what became of it. For the headset report. */
    val control: String? get() = brand?.protocol?.let { p -> if (link == null || link.startsWith(p)) link ?: p else "$p · $link" } ?: link

    /** The noise modes the headset can be switched to right now, or null: it has none, only shows them, or isn't reached. */
    val switchable: List<NoiseMode>? get() = brand?.takeIf { it.noiseSettable && !linking && !lost }?.noiseModes?.ifEmpty { null }

    companion object { internal const val LOST = "connection lost" }
}

/**
 * Tracks the headset connected over A2DP or LE Audio: its name, the battery level Android reads over HFP, the codec, and (for
 * brands with a known protocol) the per-earbud and case battery plus noise control.
 * Must be created and used on the main thread.
 */
@SuppressLint("MissingPermission")
class HeadsetMonitor(private val context: Context) {
    private val _headset = MutableStateFlow<Headset?>(null)
    val headset: StateFlow<Headset?> = _headset.asStateFlow()

    private val _arrivals = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Addresses of headsets as they connect. One that was already connected when the app started isn't listed. */
    val arrivals: kotlinx.coroutines.flow.SharedFlow<String> = _arrivals

    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var a2dp: BluetoothProfile? = null
    /** Bluetooth LE Audio, Android 13 and newer. */
    private var leAudio: BluetoothProfile? = null
    /** The profiles each headset plays over now: one that joins on both A2DP and LE Audio arrives only once. */
    private val live = HashMap<String, MutableSet<Int>>()
    @Volatile private var link: ControlLink? = null
    /** Recent traffic with the headset, for the shareable report in Settings. */
    val log = LinkLog()
    private var linkAddress: String? = null
    private var started = false
    /** True while the control link is left to the headset's own app (see DeviceProfile.shareLink). */
    private var holdLink = false
    /** A link start that waits for a new audio connection to settle. */
    private var pendingLink: Runnable? = null
    private var arrived: Pair<String, Long>? = null
    /** Headsets whose services were already asked for, once each, because Android listed none. */
    private val sdpFetched = HashSet<String>()
    /** The headset whose answer to that is still awaited. */
    private var sdpWaiting: String? = null

    /** Closes the control link and keeps it closed while [on], so the maker's app can use the headset. */
    fun hold(on: Boolean) {
        if (holdLink == on) return
        holdLink = on
        closeLink()
        if (on) _headset.update { h -> h?.copy(brand = null, link = HELD, linking = false, busy = false) }
        if (started) refresh()
        updateScan()
    }

    private val airPods by lazy { if (Build.VERSION.SDK_INT >= 31) AirPodsScanner(adapter, ::onAirPodsSilent, ::onAirPods) else null }
    private val _scanPermitted = MutableStateFlow(mayScan(context))
    /** Whether the optional scan permission for AirPods battery is granted, as last checked. */
    val scanPermitted: StateFlow<Boolean> = _scanPermitted.asStateFlow()

    /**
     * Reads AirPods' broadcasts while they are the headset shown, nothing holds the link and the user allowed scanning.
     * Once their controls answered, those say it all, and more exactly.
     */
    fun updateScan() {
        val allowed = mayScan(context).also { _scanPermitted.value = it }
        if (Build.VERSION.SDK_INT < 31) return
        val h = _headset.value
        if (started && allowed && !holdLink && h != null && h.apple && (h.brand?.protocol != AirPodsControl.NAME || h.lost)) airPods?.start()
        else if (allowed || airPods?.running == true) airPods?.stop()
    }

    /** Whether Audwyn is on screen: AirPods are then listened to all the time instead of once a minute. */
    fun setForeground(on: Boolean) { if (Build.VERSION.SDK_INT >= 31) airPods?.setForeground(on) }

    private fun onAirPods(status: AirPodsParser.Status) = _headset.update { h ->
        val before = h?.brand
        when {
            h == null || !h.apple -> h
            before == null || before.protocol == AirPodsParser.PROTOCOL -> h.copy(brand = status.toState(before).copy(model = heard.add(status, h) ?: before?.model))
            // Their controls are gone: the levels come from here now, everything else stays as it was.
            before.protocol == AirPodsControl.NAME && h.lost -> h.copy(brand = status.over(before))
            else -> h
        }
    }

    private fun onAirPodsSilent() = _headset.update { h ->
        if (h?.brand?.protocol == AirPodsParser.PROTOCOL || h?.lost == true && h.brand?.protocol == AirPodsControl.NAME) h.copy(brand = h.brand?.unheard()) else h
    }

    private val heard = AppleModelGuess()

    /** The noise cancelling strength remembered for a headset, by its address (see [BrandState.noiseStrength]). */
    @Volatile var strengthOf: (String) -> Int? = { null }

    /** Set when AirPods' controls once opened on this phone although it isn't known to do that (see [ClassicL2cap.works]). */
    @Volatile var appleOpened = false
    /**
     * The user wants to try it. That counts for the next link and no other: should the try itself cost the connection,
     * the headset comes back without being tried again.
     */
    private var appleForced = false
    /** Whether the current link may open their controls. */
    private var appleTried = false

    /** Tries AirPods' controls on a phone that isn't known to open them. */
    fun tryApple() {
        val address = _headset.value?.takeIf { it.appleShut }?.address ?: return
        appleForced = true
        connectedDevices().firstOrNull { it.address == address }?.let(::restart)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val device = runCatching { intent.device() }.getOrNull() ?: return
            when (intent.action) {
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, LE_CONNECTION -> {
                    val profile = if (intent.action == LE_CONNECTION) BluetoothProfile.LE_AUDIO else BluetoothProfile.A2DP
                    val st = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    // refresh() also rebuilds the list of connected headsets, for whichever one came or went.
                    // A headset that just connected becomes the one shown, and stays so: refresh() won't switch back.
                    if (st == BluetoothProfile.STATE_CONNECTED) {
                        val first = live[device.address].isNullOrEmpty()
                        live.getOrPut(device.address) { HashSet() } += profile
                        if (first) { arrived = device.address to SystemClock.elapsedRealtime(); preferred = device.address }
                        if (first || _headset.value?.address == device.address) select(device)
                        updateList(device)
                        updateScan()
                        if (first) _arrivals.tryEmit(device.address)
                    } else if (st == BluetoothProfile.STATE_DISCONNECTED) { gone(device.address, profile); refresh() }
                }
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    _headset.update { h -> if (h != null && h.address == device.address) h.copy(battery = level.takeIf { it in 0..100 }) else h }
                }
                ACTION_CODEC_CONFIG_CHANGED -> {
                    val info = CodecInfo.from(intent.extras?.let { ex ->
                        @Suppress("DEPRECATION") ex.get(EXTRA_CODEC_STATUS)
                    })
                    if (info != null) _headset.update { h -> if (h != null && h.address == device.address) h.copy(codec = info) else h }
                }
                BluetoothDevice.ACTION_UUID -> servicesFound(device)
                BluetoothDevice.ACTION_ALIAS_CHANGED, BluetoothDevice.ACTION_NAME_CHANGED -> named(device)
            }
        }
    }

    /** A name can arrive after the connection. The protocols to try and the listening to AirPods depend on it. */
    private fun named(device: BluetoothDevice) {
        val before = _headset.value?.takeIf { it.address == device.address } ?: return
        val model = modelOf(device)
        // With the name at once: the EQ starts off for a speaker, and looks as soon as there is a name.
        val headphones = before.headphones && worn(device, model)
        _headset.update { h -> if (h != null && h.address == device.address) h.copy(name = nameOf(device), model = model, headphones = headphones) else h }
        // Until a protocol answered, those that were tried, or are about to be, were chosen without the name.
        if ((before.model != model || before.headphones != headphones) && before.brand == null && before.headphones && before.link != HELD) restart(device) else updateScan()
    }

    private fun check() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun hasPermission() = check().also { _permitted.value = it }

    private val _permitted = MutableStateFlow(check())
    /** Whether the Bluetooth permission is granted, as last checked; screens follow it after the user answers. */
    val permitted: StateFlow<Boolean> = _permitted.asStateFlow()

    fun start() {
        if (started || adapter == null || !hasPermission()) return
        started = true
        val filter = IntentFilter().apply {
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(ACTION_CODEC_CONFIG_CHANGED)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothDevice.ACTION_UUID)
            if (Build.VERSION.SDK_INT >= 30) addAction(BluetoothDevice.ACTION_ALIAS_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) addAction(LE_CONNECTION)
        }
        // These come from the Bluetooth stack, which runs under its own uid, so the receiver has to be exported.
        // All of these are protected broadcasts that ordinary apps can't send, and every value is range-checked.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        runCatching { adapter?.getProfileProxy(context, proxies, BluetoothProfile.A2DP) }
        // Phones without LE Audio just answer false.
        if (Build.VERSION.SDK_INT >= 33) runCatching { adapter?.getProfileProxy(context, proxies, BluetoothProfile.LE_AUDIO) }
    }

    private val proxies = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            // The answer can arrive after stop(): give the proxy straight back.
            if (!started) { adapter?.closeProfileProxy(profile, proxy); return }
            if (profile == BluetoothProfile.LE_AUDIO) leAudio = proxy else a2dp = proxy
            devicesOf(proxy).forEach { live.getOrPut(it.address) { HashSet() } += profile }
            refresh()
        }
        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.LE_AUDIO) leAudio = null else a2dp = null
            live.keys.toList().forEach { gone(it, profile) }
            // Bluetooth stopped or crashed: no headset says goodbye then, so what is left is counted here.
            if (started) refresh()
        }
    }

    private fun gone(address: String, profile: Int) {
        val on = live[address] ?: return
        on -= profile
        if (on.isEmpty()) live -= address
    }

    private fun devicesOf(proxy: BluetoothProfile?): List<BluetoothDevice> = runCatching { proxy?.connectedDevices }.getOrNull().orEmpty()

    /** Every connected headset once, whichever profile it plays over. */
    internal fun connectedDevices(): List<BluetoothDevice> = (devicesOf(a2dp) + devicesOf(leAudio)).distinctBy { it.address }

    fun stop() {
        if (!started) return
        started = false
        runCatching { context.unregisterReceiver(receiver) }
        a2dp?.let { runCatching { adapter?.closeProfileProxy(BluetoothProfile.A2DP, it) } }
        a2dp = null
        leAudio?.let { runCatching { adapter?.closeProfileProxy(BluetoothProfile.LE_AUDIO, it) } }
        leAudio = null
        live.clear()
        closeLink()
        _headset.value = null
    }

    fun setNoise(mode: NoiseMode) { link?.setNoise(mode) }

    fun setExtra(id: String, value: Int) { link?.setExtra(id, value) }

    /** Starts the control link of the current headset over, after it was lost or nothing answered. Sound isn't touched. */
    fun reconnect() {
        val address = _headset.value?.takeIf { it.canRetry }?.address ?: return
        val device = connectedDevices().firstOrNull { it.address == address } ?: return
        restart(device)
    }

    private fun restart(device: BluetoothDevice) {
        closeLink()
        _headset.update { h -> if (h != null && h.address == device.address) h.copy(brand = h.brand?.takeIf { it.protocol == AirPodsParser.PROTOCOL }, link = null, linking = false, busy = false) else h }
        select(device)
        updateScan()
    }

    /** The services Android didn't know at first have arrived: unless a protocol already answered, try again with them. */
    private fun servicesFound(device: BluetoothDevice) {
        if (sdpWaiting != device.address || linkAddress != device.address) return
        if (runCatching { device.uuids }.getOrNull().isNullOrEmpty()) return
        sdpWaiting = null
        if (_headset.value?.brand == null) restart(device)
    }

    /** Shows a headset without Bluetooth, for screenshots and UI tests. */
    @androidx.annotation.VisibleForTesting
    fun showForTest(h: Headset?) { _headset.value = h }

    /** Re-reads the connected devices, e.g. after the user grants the Bluetooth permission. */
    private val _connected = kotlinx.coroutines.flow.MutableStateFlow<List<Pair<String, String>>>(emptyList())
    /** Every connected audio device as (address, name), for switching when more than one is connected. */
    val connected: kotlinx.coroutines.flow.StateFlow<List<Pair<String, String>>> = _connected
    @Volatile private var preferred: String? = null

    /** Shows and controls [address] instead of the current headset, while both stay connected. */
    fun choose(address: String) { preferred = address; refresh() }

    /** Rebuilds the list of connected headsets; [joining] is counted even if the profile doesn't list it yet. */
    private fun updateList(joining: BluetoothDevice? = null) {
        val connected = connectedDevices().let { l ->
            if (joining != null && l.none { it.address == joining.address }) l + joining else l
        }
        _connected.value = if (hasPermission()) connected.map { it.address to runCatching { nameOf(it) }.getOrDefault(it.address) } else emptyList()
    }

    fun refresh() {
        val connected = connectedDevices()
        updateList()
        val current = _headset.value?.address
        val pick = connected.firstOrNull { it.address == preferred } ?: connected.firstOrNull { it.address == current } ?: connected.firstOrNull()
        if (pick == null) { closeLink(); _headset.value = null } else select(pick)
        updateScan()
    }

    private fun select(device: BluetoothDevice) {
        if (!hasPermission()) return
        try { selectChecked(device) } catch (e: RuntimeException) {
            android.util.Log.w("HeadsetMonitor", "Can't read headset", e)
        }
    }

    private fun selectChecked(device: BluetoothDevice) {
        val name = nameOf(device)
        val model = modelOf(device)
        val prev = _headset.value?.takeIf { it.address == device.address }
        // One that was known as a speaker stays one while it is connected, whatever Android can't tell for a moment.
        val headphones = prev?.headphones != false && worn(device, model)
        _headset.value = prev?.copy(name = name, model = model, codec = codecOf(device) ?: prev.codec, headphones = headphones)
            ?: Headset(device.address, name, battery = batteryOf(device), codec = codecOf(device), headphones = headphones, model = model)
        if (linkAddress != device.address || prev != null && prev.headphones != headphones) {
            closeLink()
            val uuids = servicesOf(device)
            linkAddress = device.address
            log.reset(device.address)
            // Android names AirPods after their owner.
            log.event("Headset: " + dev.mainstein.audwyn.data.withoutOwner(model))
            log.event("RFCOMM services: " + uuids.joinToString())
            _headset.update { h -> h?.copy(services = uuids.map { it.toString() }) }
            if (holdLink) {
                log.event("Control link left to the headset's own app")
                _headset.update { h -> h?.copy(brand = null, link = HELD, linking = false) }
                return
            }
            if (!headphones) {
                log.event("Not headphones: no control link")
                _headset.update { h -> h?.copy(link = "Not headphones: left alone", linking = false) }
                return
            }
            // RFCOMM first for most brands; LE first for brands whose control protocol only lives there.
            val l2cap = ClassicL2cap.works() || appleOpened || appleForced
            appleForced = false; appleTried = l2cap
            if (!l2cap && AirPodsControl.belongs(model, uuids)) log.event("L2CAP: left alone, this Android isn't known to open it")
            val rfcomm = Brands.candidates(model, uuids, l2cap)
            val order = when {
                Brands.prefersGatt(model) -> listOf(GATT, RFCOMM)
                Brands.mayUseGatt(model) -> listOf(RFCOMM, GATT)
                else -> listOf(RFCOMM)
            }
            // Right after connecting, Android is still setting up music, calls and media buttons: stay out of the way.
            val wait = arrived?.takeIf { it.first == device.address }?.let { it.second + SETTLE_MS - SystemClock.elapsedRealtime() } ?: 0L
            val begin = {
                // Once per headset, so an empty answer can't turn into a loop.
                if (uuids.isEmpty() && sdpFetched.add(device.address)) {
                    log.event("No services listed: asking the headset")
                    sdpWaiting = device.address
                    runCatching { device.fetchUuidsWithSdp() }
                }
                startLink(device, order, rfcomm, uuids)
            }
            if (wait <= 0) begin()
            else pendingLink = Runnable { pendingLink = null; begin() }.also { main.postDelayed(it, wait) }
        }
    }

    /** Starts the first transport in [order]; when it gives up, the next one. */
    private fun startLink(device: BluetoothDevice, order: List<Int>, rfcomm: List<() -> BrandProtocol>, uuids: List<java.util.UUID>, busy: Boolean = false) {
        if (linkAddress != device.address) return
        val kind = order.firstOrNull()
        if (kind == null) {
            _headset.update { h -> if (h != null && h.address == device.address) h.copy(link = unanswered(h), linking = false, busy = busy) else h }
            return
        }
        val rest = order.drop(1)
        if (kind == RFCOMM && rfcomm.isEmpty()) { startLink(device, rest, rfcomm, uuids, busy); return }
        var self: ControlLink? = null
        // A closed link's reader can still post one last update: only the current link may change the headset.
        val onStatus: (LinkStatus) -> Unit = { s -> main.post { if (link === self) {
            _headset.update { h -> if (h != null && h.address == device.address) h.copy(link = s.text, linking = s.trying, busy = s.busy).let { if (it.lost) it.copy(brand = it.brand?.unheard()) else it } else h }
            updateScan()
        } } }
        val onState: (BrandState) -> Unit = { state -> main.post { if (link === self) {
            val before = _headset.value?.brand?.protocol
            _headset.update { h -> if (h != null && h.address == device.address) h.copy(brand = state.after(h.brand)) else h }
            if (before != state.protocol) updateScan()
        } } }
        // What the next transport can't do better: controls that another app has stay the reason when nothing answers.
        val onGiveUp: () -> Unit = { main.post { if (link === self) { self?.close(); link = null; startLink(device, rest, rfcomm, uuids, busy || _headset.value?.busy == true) } } }
        val l = if (kind == RFCOMM) RfcommLink(device, rfcomm, uuids, onStatus, onState, log, onGiveUp, strengthOf(device.address))
        else GattLink(context, device, Brands.gattCandidates(), onStatus, onState, log, onGiveUp)
        self = l
        link = l
        l.start()
    }

    /** What to say when nothing answered. With AirPods it is often the phone. */
    private fun unanswered(h: Headset) = when {
        !h.apple || ClassicL2cap.works() -> "No control protocol answered"
        appleTried -> APPLE_REFUSED
        else -> APPLE_UNTRIED
    }

    private fun closeLink() {
        pendingLink?.let(main::removeCallbacks)
        pendingLink = null
        link?.close()
        link = null
        linkAddress = null
        heard.clear()
        if (Build.VERSION.SDK_INT >= 31) airPods?.stop()
    }

    private fun servicesOf(d: BluetoothDevice) = runCatching { d.uuids?.map { it.uuid } }.getOrNull().orEmpty()

    private fun worn(d: BluetoothDevice, model: String) = Brands.isHeadphones(runCatching { d.bluetoothClass?.deviceClass }.getOrNull(), model, servicesOf(d))

    private fun nameOf(d: BluetoothDevice): String = runCatching {
        (if (Build.VERSION.SDK_INT >= 30) d.alias else null) ?: d.name
    }.getOrNull() ?: d.address

    private fun modelOf(d: BluetoothDevice): String = Brands.modelName(runCatching { d.name }.getOrNull(), nameOf(d))

    /** BluetoothDevice.getBatteryLevel() is hidden but has been present since Android 8.1. */
    private fun batteryOf(d: BluetoothDevice): Int? = runCatching {
        (d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int).takeIf { it in 0..100 }
    }.getOrNull()

    private fun codecOf(d: BluetoothDevice): CodecInfo? = runCatching {
        // LE Audio has one codec, and A2DP would answer with whatever it used last.
        // The profile's own list can lag behind the connection broadcast, which [live] already has.
        val on = live[d.address].orEmpty()
        val le = BluetoothProfile.LE_AUDIO in on || devicesOf(leAudio).any { it.address == d.address }
        val classic = BluetoothProfile.A2DP in on || devicesOf(a2dp).any { it.address == d.address }
        if (le && !classic) return LC3
        val proxy = a2dp ?: return null
        CodecInfo.from(proxy.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java).invoke(proxy, d))
    }.getOrNull()

    private fun Intent.device(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    companion object {
        /** BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED, a compile-time constant, so older phones never load the class. */
        private const val LE_CONNECTION = BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED
        private val LC3 = CodecInfo(5, 0, 0, 0)
        private const val RFCOMM = 0
        private const val GATT = 1
        private const val SETTLE_MS = 4_000L
        /** Link status while the link is held back; the UI shows its own text for it. */
        const val HELD = "Shared with the headset's own app"
        /** The link status of AirPods on a phone that isn't known to open their controls, before and after trying. */
        const val APPLE_UNTRIED = "AirPods controls need a newer Android"
        const val APPLE_REFUSED = "This phone didn't open the AirPods controls"
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        const val ACTION_CODEC_CONFIG_CHANGED = "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED"
        const val EXTRA_CODEC_STATUS = "android.bluetooth.extra.CODEC_STATUS"
    }
}
