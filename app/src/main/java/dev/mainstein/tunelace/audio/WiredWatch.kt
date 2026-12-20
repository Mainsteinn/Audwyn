package dev.mainstein.tunelace.audio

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
        _current.value = outs.firstNotNullOfOrNull { of(it.type, it.productName?.toString()) }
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
