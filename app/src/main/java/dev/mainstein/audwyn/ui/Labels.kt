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
        "Transparency" to R.string.transparency,
        "Conversation awareness" to R.string.label_talk,
        "Adaptive noise control" to R.string.label_blend,
        "More surroundings" to R.string.label_more_surroundings,
        "Balanced" to R.string.label_balanced,
        "Less noise" to R.string.label_less_noise,
        "Modes when you press and hold" to R.string.label_cycle,
        "Press and hold, left" to R.string.label_hold_left,
        "Press and hold, right" to R.string.label_hold_right,
        "Noise control" to R.string.tile_noise,
        "Voice assistant" to R.string.label_assistant,
        "Noise control with one earbud" to R.string.label_one_earbud,
        "Personal volume" to R.string.label_personal_volume,
        "Volume by swiping" to R.string.label_swipe,
        "Wait between swipes" to R.string.label_swipe_wait,
        "Longer" to R.string.label_longer,
        "Longest" to R.string.label_longest,
        "Speed of presses" to R.string.label_press_speed,
        "How long to hold" to R.string.label_hold_time,
        "Slower" to R.string.label_slower,
        "Slowest" to R.string.label_slowest,
        "Volume of their tones" to R.string.label_tones,
        "Quiet" to R.string.label_quiet,
        "Medium" to R.string.label_medium,
        "Loud" to R.string.label_loud,
        "Sounds of the case" to R.string.label_case_sounds,
        "Turn the crown the other way" to R.string.label_crown,
    )

    private val hints = mapOf(
        "Conversation awareness" to R.string.hint_talk,
        "Noise control with one earbud" to R.string.hint_one_earbud,
        "Personal volume" to R.string.hint_personal_volume,
        "Volume by swiping" to R.string.hint_swipe,
    )

    /** What a headset control does, where its label doesn't say it all. */
    fun hint(label: String): String? = hints[label]?.let { S(it) }

    fun of(name: String): String = ids[name]?.let { S(it) } ?: name

    /** What to call a headset: the user's own name for it as typed, or the one it came with. */
    fun of(p: dev.mainstein.audwyn.data.DeviceProfile, fallback: String = ""): String = p.nickname.ifBlank { of(p.displayName(fallback)) }

    /** The same for the one stored under [key], also before anything is stored for it. */
    fun of(devices: Map<String, dev.mainstein.audwyn.data.DeviceProfile>, key: String, name: String): String = devices[key]?.let { of(it, name) } ?: of(name)
}
