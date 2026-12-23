package dev.mainstein.audwyn.ui

import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S

/**
 * Names that are stored or sent in English (preset and template names, headset control labels) shown in the
 * app's language. Unknown names, such as presets the user saved, are shown as they are.
 */
object Labels {
    private val ids = mapOf(
        "Flat" to R.string.flat,
        "Bass boost" to R.string.label_bass_boost,
        "Vocal" to R.string.label_vocal,
        "Bright" to R.string.label_bright,
        "Warm" to R.string.label_warm,
        "Podcast" to R.string.label_podcast,
        "Low volume" to R.string.label_low_volume,
        "Less harsh" to R.string.label_less_harsh,
        "Gaming" to R.string.label_gaming,
        "Bass+" to R.string.label_bass,
        "Treble+" to R.string.label_treble,
        "Loudness" to R.string.label_loudness,
        "Neutral" to R.string.label_neutral,
        "Less bass" to R.string.label_less_bass,
        "More bass" to R.string.label_more_bass,
        "Noise cancelling type" to R.string.label_noise_cancelling_type,
        "Standard" to R.string.label_standard,
        "Adaptive" to R.string.label_adaptive,
        "Wind" to R.string.label_wind,
        "Ring earbuds" to R.string.label_ring_earbuds,
        "Earbud EQ" to R.string.label_earbud_eq,
        "Off" to R.string.off,
        // Names that wired profiles are saved under.
        "Wired headphones" to R.string.wired_headphones,
        "USB audio" to R.string.usb_audio,
        "Soft" to R.string.label_soft,
        "Dynamic" to R.string.label_dynamic,
        "Clear" to R.string.label_clear,
        "Treble boost" to R.string.label_treble_boost,
        "Touch lock" to R.string.label_touch_lock,
        "V-shape" to R.string.label_v_shape,
    )

    fun of(name: String): String = ids[name]?.let { S(it) } ?: name

    /** What to call a headset: the user's own name for it as typed, or the one it came with. */
    fun of(p: dev.mainstein.audwyn.data.DeviceProfile, fallback: String = ""): String = p.nickname.ifBlank { of(p.displayName(fallback)) }

    /** The same for the one stored under [key], also before anything is stored for it. */
    fun of(devices: Map<String, dev.mainstein.audwyn.data.DeviceProfile>, key: String, name: String): String = devices[key]?.let { of(it, name) } ?: of(name)
}
