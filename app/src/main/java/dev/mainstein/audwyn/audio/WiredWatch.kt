package dev.mainstein.audwyn.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the EQ is set up for: a Bluetooth headset (by address) or wired headphones (by a stable key). */
data class Target(val key: String, val name: String, val wired: Boolean, val model: String = name)

/** Where Android sends music: decides between a Bluetooth headset and wired headphones when both are connected. */
enum class Route {
    BLUETOOTH, WIRED, UNKNOWN;

    /** What the EQ is for. Without a clear answer from Android, Bluetooth goes first. */
    fun pick(bluetooth: Target?, wired: Target?): Target? = if (this == WIRED) wired ?: bluetooth else bluetooth ?: wired

    companion object {
        /** The route from the output device types music goes to. */
        fun of(types: List<Int>): Route = when {
            types.any { WiredWatch.of(it, null) != null } -> WIRED
            types.any { it == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it == AudioDeviceInfo.TYPE_BLE_HEADSET || it == AudioDeviceInfo.TYPE_BLE_SPEAKER } -> BLUETOOTH
            else -> UNKNOWN
        }
    }
}

/**
 * Watches for wired headphones: the 3.5 mm jack and USB-C (headsets, adapters and DACs). Each gets its own profile,
 * keyed by type and, for USB, by product name, so a DAC keeps its EQ apart from another one. Also follows which
 * output music really goes to ([route]); it only reads this and never changes it.
 */
class WiredWatch(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val _current = MutableStateFlow<Target?>(null)
    val current: StateFlow<Target?> = _current
    private val _arrivals = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Keys of wired headphones as they are plugged in; those plugged in before the app started aren't listed. */
    val arrivals: kotlinx.coroutines.flow.SharedFlow<String> = _arrivals
    private val _route = MutableStateFlow(Route.UNKNOWN)
    /** Where music goes now; [Route.UNKNOWN] before Android 13, which can't tell. */
    val route: StateFlow<Route> = _route
    private var present: Set<String>? = null
    private val main = Handler(Looper.getMainLooper())
    private val recheck = Runnable { update() }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = changed()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = changed()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) = changed()
    }

    init {
        runCatching { am?.registerAudioDeviceCallback(callback, main) }
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            // Both are protected broadcasts; the first comes from the Bluetooth stack, so the receiver has to be exported.
            val filter = IntentFilter(ACTION_ACTIVE_DEVICE_CHANGED).apply { addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }
        update()
    }

    /** Android moves the sound a moment after it announces the device, so the route is read once more. */
    private fun changed() {
        update()
        main.removeCallbacks(recheck)
        main.postDelayed(recheck, SETTLE_MS)
    }

    private fun update() {
        val outs = runCatching { am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        val targets = outs.mapNotNull { of(it.type, it.productName?.toString()) }
        val playing = if (Build.VERSION.SDK_INT >= 33) runCatching { am?.getAudioDevicesForAttributes(MUSIC) }.getOrNull().orEmpty() else emptyList()
        // With two wired outputs, the one that plays.
        _current.value = playing.firstNotNullOfOrNull { of(it.type, it.productName?.toString()) }?.takeIf { it in targets } ?: targets.firstOrNull()
        _route.value = Route.of(playing.map { it.type })
        val keys = targets.mapTo(HashSet()) { it.key }
        present?.let { before -> keys.filter { it !in before }.forEach { _arrivals.tryEmit(it) } }
        present = keys
    }

    companion object {
        private const val ACTION_ACTIVE_DEVICE_CHANGED = "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED"
        private const val SETTLE_MS = 700L
        private val MUSIC: AudioAttributes by lazy { AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build() }

        /** The profile for an output of [type], or null when it isn't wired headphones. */
        fun of(type: Int, product: String?): Target? {
            val name = product?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
            return when (type) {
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> Target("wired:jack", "Wired headphones", true)
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE ->
                    Target("wired:usb:" + (name ?: "audio").lowercase(java.util.Locale.ROOT), name ?: "USB audio", true)
                else -> null
            }
        }

        fun isWired(key: String) = key.startsWith("wired:")
    }
}
