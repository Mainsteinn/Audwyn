package dev.mainstein.audwyn.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the EQ is set up for: a Bluetooth headset (by address) or wired headphones (by a stable key). */
data class Target(val key: String, val name: String, val wired: Boolean)

/**
 * Watches for wired headphones: the 3.5 mm jack and USB-C (headsets, adapters and DACs). Each gets its own profile,
 * keyed by type and, for USB, by product name, so a DAC keeps its EQ apart from another one.
 */
class WiredWatch(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val _current = MutableStateFlow<Target?>(null)
    val current: StateFlow<Target?> = _current
    private val _arrivals = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Keys of wired headphones as they are plugged in; those plugged in before the app started aren't listed. */
    val arrivals: kotlinx.coroutines.flow.SharedFlow<String> = _arrivals
    private var present: Set<String>? = null

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = update()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = update()
    }

    init {
        runCatching { am?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) }
        update()
    }

    private fun update() {
        val outs = runCatching { am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        val targets = outs.mapNotNull { of(it.type, it.productName?.toString()) }
        _current.value = targets.firstOrNull()
        val keys = targets.mapTo(HashSet()) { it.key }
        present?.let { before -> keys.filter { it !in before }.forEach { _arrivals.tryEmit(it) } }
        present = keys
    }

    companion object {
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
