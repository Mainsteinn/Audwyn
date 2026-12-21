package dev.mainstein.audwyn.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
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
)

/**
 * Tracks the connected A2DP headset: its name, the battery level Android reads over HFP, the codec, and (for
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
    private var a2dp: BluetoothA2dp? = null
    @Volatile private var link: ControlLink? = null
    /** Recent traffic with the headset, for the shareable report in Settings. */
    val log = LinkLog()
    private var linkAddress: String? = null
    private var started = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val device = runCatching { intent.device() }.getOrNull() ?: return
            when (intent.action) {
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val st = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    // refresh() also rebuilds the list of connected headsets, for whichever one came or went.
                    // A headset that just connected becomes the one shown, and stays so: refresh() won't switch back.
                    if (st == BluetoothProfile.STATE_CONNECTED) { preferred = device.address; select(device); updateList(device); _arrivals.tryEmit(device.address) }
                    else if (st == BluetoothProfile.STATE_DISCONNECTED) refresh()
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
                BluetoothDevice.ACTION_ALIAS_CHANGED, BluetoothDevice.ACTION_NAME_CHANGED ->
                    _headset.update { h -> if (h != null && h.address == device.address) h.copy(name = nameOf(device)) else h }
            }
        }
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
            if (Build.VERSION.SDK_INT >= 30) addAction(BluetoothDevice.ACTION_ALIAS_CHANGED)
        }
        // These come from the Bluetooth stack, which runs under its own uid, so the receiver has to be exported.
        // All four actions are protected broadcasts that ordinary apps can't send, and every value is range-checked.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        runCatching { adapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                a2dp = proxy as? BluetoothA2dp ?: return
                refresh()
            }
            override fun onServiceDisconnected(profile: Int) { a2dp = null }
        }, BluetoothProfile.A2DP) }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { context.unregisterReceiver(receiver) }
        a2dp?.let { adapter?.closeProfileProxy(BluetoothProfile.A2DP, it) }
        a2dp = null
        closeLink()
        _headset.value = null
    }

    fun setNoise(mode: NoiseMode) { link?.setNoise(mode) }

    fun setExtra(id: String, value: Int) { link?.setExtra(id, value) }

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
        val connected = runCatching { a2dp?.connectedDevices }.getOrNull().orEmpty().let { l ->
            if (joining != null && l.none { it.address == joining.address }) l + joining else l
        }
        _connected.value = if (hasPermission()) connected.map { it.address to runCatching { nameOf(it) }.getOrDefault(it.address) } else emptyList()
    }

    fun refresh() {
        val connected = runCatching { a2dp?.connectedDevices }.getOrNull().orEmpty()
        updateList()
        val current = _headset.value?.address
        val pick = connected.firstOrNull { it.address == preferred } ?: connected.firstOrNull { it.address == current } ?: connected.firstOrNull()
        if (pick == null) { closeLink(); _headset.value = null } else select(pick)
    }

    private fun select(device: BluetoothDevice) {
        if (!hasPermission()) return
        try { selectChecked(device) } catch (e: RuntimeException) {
            android.util.Log.w("HeadsetMonitor", "Can't read headset", e)
        }
    }

    private fun selectChecked(device: BluetoothDevice) {
        val name = nameOf(device)
        val prev = _headset.value
        _headset.value = if (prev != null && prev.address == device.address) prev.copy(name = name)
        else Headset(device.address, name, battery = batteryOf(device), codec = codecOf(device))
        if (linkAddress != device.address) {
            closeLink()
            val uuids = runCatching { device.uuids?.map { it.uuid } }.getOrNull().orEmpty()
            linkAddress = device.address
            log.reset(device.address)
            log.event("Headset: $name")
            log.event("RFCOMM services: " + uuids.joinToString())
            _headset.update { h -> h?.copy(services = uuids.map { it.toString() }) }
            // RFCOMM first for most brands; LE first for brands whose control protocol only lives there.
            val rfcomm = Brands.candidates(name, uuids)
            val order = if (Brands.prefersGatt(name)) listOf(GATT, RFCOMM) else listOf(RFCOMM, GATT)
            startLink(device, order, rfcomm)
        }
    }

    /** Starts the first transport in [order]; when it gives up, the next one. */
    private fun startLink(device: BluetoothDevice, order: List<Int>, rfcomm: List<() -> BrandProtocol>) {
        if (linkAddress != device.address) return
        val kind = order.firstOrNull()
        if (kind == null) {
            _headset.update { h -> if (h != null && h.address == device.address) h.copy(link = "No control protocol answered", linking = false) else h }
            return
        }
        val rest = order.drop(1)
        if (kind == RFCOMM && rfcomm.isEmpty()) { startLink(device, rest, rfcomm); return }
        var self: ControlLink? = null
        // A closed link's reader can still post one last update: only the current link may change the headset.
        val onStatus: (String, Boolean) -> Unit = { status, trying -> main.post { if (link === self) _headset.update { h -> if (h != null && h.address == device.address) h.copy(link = status, linking = trying) else h } } }
        val onState: (BrandState) -> Unit = { state -> main.post { if (link === self) _headset.update { h -> if (h != null && h.address == device.address) h.copy(brand = state) else h } } }
        val onGiveUp: () -> Unit = { main.post { if (link === self) { self?.close(); link = null; startLink(device, rest, rfcomm) } } }
        val l = if (kind == RFCOMM) RfcommLink(device, rfcomm, onStatus, onState, log, onGiveUp)
        else GattLink(context, device, Brands.gattCandidates(), onStatus, onState, log, onGiveUp)
        self = l
        link = l
        l.start()
    }

    private fun closeLink() {
        link?.close()
        link = null
        linkAddress = null
    }

    private fun nameOf(d: BluetoothDevice): String = runCatching {
        (if (Build.VERSION.SDK_INT >= 30) d.alias else null) ?: d.name
    }.getOrNull() ?: d.address

    /** BluetoothDevice.getBatteryLevel() is hidden but has been present since Android 8.1. */
    private fun batteryOf(d: BluetoothDevice): Int? = runCatching {
        (d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int).takeIf { it in 0..100 }
    }.getOrNull()

    private fun codecOf(d: BluetoothDevice): CodecInfo? = runCatching {
        val proxy = a2dp ?: return null
        CodecInfo.from(proxy.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java).invoke(proxy, d))
    }.getOrNull()

    private fun Intent.device(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    companion object {
        private const val RFCOMM = 0
        private const val GATT = 1
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        const val ACTION_CODEC_CONFIG_CHANGED = "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED"
        const val EXTRA_CODEC_STATUS = "android.bluetooth.extra.CODEC_STATUS"
    }
}
