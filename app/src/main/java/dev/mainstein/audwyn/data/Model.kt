package dev.mainstein.audwyn.data

import dev.mainstein.audwyn.audio.Bands
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import kotlinx.serialization.Serializable
import kotlin.math.ln

@Serializable
enum class PresetKind { FLAT, AUTOEQ, BUILTIN, CUSTOM, SAVED }

/** What a device (or an app on that device) plays through. */
@Serializable
data class PresetRef(val kind: PresetKind = PresetKind.FLAT, val name: String = "")

@Serializable
data class DeviceProfile(
    val name: String = "",
    val eqEnabled: Boolean = true,
    val preset: PresetRef = PresetRef(),
    val custom: EqCurve = EqCurve.FLAT,
    /** AutoEq model chosen for this device, used as the starting point of the custom curve. */
    val model: String? = null,
    val hearingCorrection: Boolean = false,
    /** Package name to preset, used when per-app EQ is on. */
    val appPresets: Map<String, PresetRef> = emptyMap(),
    /** Package name to the noise mode to use while that app plays, when per-app EQ is on. */
    val appNoise: Map<String, dev.mainstein.audwyn.bt.NoiseMode> = emptyMap(),
    /** Quick tone on top of every preset, in dB (see Tone). */
    val bass: Float = 0f,
    val treble: Float = 0f,
    /** Left/right balance in dB: positive turns the left side down, negative the right. */
    val balance: Float = 0f,
    /** This headset's own hearing test; null uses the shared one. */
    val hearing: HearingProfile? = null,
    /** Adds bass and a little treble as the media volume goes down (see Loudness). */
    val loudness: Boolean = false,
    /** Source of the AutoEq measurement used for [model]; null is AutoEq's recommended one. */
    val measurement: String? = null,
    /** How much of the preset curve plays, 0..1 (1 = as measured). Tone controls are not scaled. */
    val strength: Float = 1f,
    /** Media volume in percent to set when this headset connects; null leaves it alone. */
    val connectVolume: Int? = null,
    /**
     * Opens the control link only while Audwyn is on screen, so the headset maker's app can connect the rest of the time.
     * Null follows the phone: on where earbud settings for this headset are built in (see MakerApps.builtIn).
     */
    val shareLink: Boolean? = null,
    /** Evens out loud and quiet parts (see EqEngine's compressor). */
    val nightMode: Boolean = false,
    /** Catches peaks above [limiterThreshold] dB. */
    val limiter: Boolean = true,
    val limiterThreshold: Float = -0.5f,
    /** Tilts the whole sound around 1 kHz, in dB per octave: positive is brighter, negative warmer (see Tilt). */
    val tilt: Float = 0f,
    /** Noise mode to set once when this headset connects; null leaves it alone. Bluetooth only. */
    val connectNoise: dev.mainstein.audwyn.bt.NoiseMode? = null,
    /** Not a setting: the noise cancelling strength this headset last had, see BrandState.noiseStrength. */
    val noiseStrength: Int? = null,
    /** When this headset connects, turns night mode on between [nightStart] and [nightEnd] and off at any other hour. */
    val nightAtNight: Boolean = false,
    /** Hours of the day, 0..23. The night may run past midnight (see NightWindow). */
    val nightStart: Int = NightWindow.START,
    val nightEnd: Int = NightWindow.END,
    /** The exact model [model] was last matched to, from headsets that say more than their name (see BrandState.model). */
    val exact: String? = null,
    /** The user's own name for this headset, only shown in Audwyn. [name] stays what Bluetooth says, for matching models. */
    val nickname: String = "",
) {
    fun displayName(fallback: String = ""): String = nickname.ifBlank { name.ifBlank { fallback } }

    /**
     * This headset as the model [entry], playing its correction. The custom curve starts out as the model's: it still
     * does while it is the one of the model before, [old]. A curve the user made stays.
     */
    fun withModel(entry: AutoEqEntry, old: EqCurve?): DeviceProfile {
        val untouched = custom == EqCurve.FLAT || custom.sanitized() == old?.sanitized()
        return copy(
            model = entry.name, measurement = null, eqEnabled = true,
            preset = PresetRef(PresetKind.AUTOEQ, entry.name),
            custom = if (untouched) entry.curve else custom,
        )
    }

    /**
     * This headset once it turned out to be [exact], measured as [entry]. [guess] is what its name alone led to. Only that
     * guess is corrected: another model, measurement or preset the user picked stays, and so does an EQ that is off.
     */
    fun refined(exact: String, entry: AutoEqEntry?, guess: AutoEqEntry?): DeviceProfile {
        if (entry == null || entry.name == model || (model != null && model != guess?.name) || measurement != null) return copy(exact = exact)
        val old = PresetRef(PresetKind.AUTOEQ, model ?: "")
        val new = PresetRef(PresetKind.AUTOEQ, entry.name)
        fun moved(ref: PresetRef) = if (model != null && ref == old) new else ref
        return withModel(entry, guess?.curve).copy(
            exact = exact, eqEnabled = eqEnabled, preset = if (model == null && preset == PresetRef()) new else moved(preset),
            appPresets = appPresets.mapValues { moved(it.value) },
        )
    }

    /**
     * This headset with the sound of [other]. Names, the hearing test and connection settings stay. A measured
     * correction only fits the model it was made for, so between different models each headset keeps its own.
     */
    fun withSoundOf(other: DeviceProfile): DeviceProfile {
        val same = model == other.model
        fun corrects(ref: PresetRef) = !same && ref.kind == PresetKind.AUTOEQ
        val mine = model?.let { PresetRef(PresetKind.AUTOEQ, it) }
        val keep = corrects(other.preset)
        return copy(
            eqEnabled = other.eqEnabled,
            preset = if (keep) mine ?: preset else other.preset,
            custom = if (keep) custom else other.custom,
            measurement = if (same) other.measurement else measurement,
            strength = other.strength,
            bass = other.bass, treble = other.treble, tilt = other.tilt, balance = other.balance,
            loudness = other.loudness, nightMode = other.nightMode, limiter = other.limiter, limiterThreshold = other.limiterThreshold,
            appPresets = other.appPresets.mapNotNull { (app, ref) -> (if (corrects(ref)) mine else ref)?.let { app to it } }.toMap(),
        )
    }

    companion object {
        /** A nickname as it is stored: one line, trimmed and short. */
        fun cleanNickname(text: String): String = text.replace(BREAKS, " ").trim().take(AppState.MAX_NAME).trim()

        private val BREAKS = Regex("[\\p{Cntrl}\u2028\u2029]+")
    }
}

/** The hours in which night mode turns itself on when a headset connects. */
object NightWindow {
    const val START = 22
    const val END = 7

    /** Whether [hour] is from [start] up to, but not including, [end], also across midnight. */
    fun contains(hour: Int, start: Int, end: Int): Boolean =
        if (start <= end) hour in start until end else hour >= start || hour < end
}

/**
 * Hearing thresholds from the in-app test, in dB relative to the quietest tone the user heard at 1 kHz.
 * Positive numbers mean the user needed that much more level to hear the tone.
 */
@Serializable
data class HearingProfile(
    val freqs: List<Float> = emptyList(),
    val left: List<Float> = emptyList(),
    val right: List<Float> = emptyList(),
    val takenAt: Long = 0,
) {
    val isValid get() = freqs.size >= 2 && left.size == freqs.size && right.size == freqs.size &&
        freqs.zipWithNext().all { (a, b) -> b > a } && freqs.first() > 0f && (freqs + left + right).all { it.isFinite() }

    /** Per-band boost for one ear: half of the measured loss, capped at 10 dB, interpolated on a log scale. */
    fun correction(ear: List<Float>): FloatArray {
        if (!isValid) return FloatArray(Bands.COUNT)
        val lf = freqs.map { ln(it.toDouble()) }
        return FloatArray(Bands.COUNT) { i ->
            val x = ln(Bands.centers[i])
            val db = when {
                x <= lf.first() -> ear.first().toDouble()
                x >= lf.last() -> ear.last().toDouble()
                else -> {
                    val j = lf.indexOfLast { it <= x }
                    val t = (x - lf[j]) / (lf[j + 1] - lf[j])
                    ear[j] + (ear[j + 1] - ear[j]) * t
                }
            }
            (db * 0.5).toFloat().coerceIn(0f, 10f)
        }
    }
}

@Serializable
data class AppState(
    val devices: Map<String, DeviceProfile> = emptyMap(),
    val perAppEq: Boolean = false,
    val globalMode: Boolean = false,
    val hearing: HearingProfile = HearingProfile(),
    val onboarded: Boolean = false,
    val lowBatteryAlert: Boolean = true,
    /** Percent at or below which the low battery notification is shown. */
    val lowBatteryLevel: Int = 20,
    /** Shows the battery notification on the lock screen and in the status bar instead of keeping it minimised. */
    val lockScreenBattery: Boolean = false,
    /** Colours from the wallpaper (Android 12+) instead of the navy theme. */
    val dynamicColor: Boolean = false,
    /** Pauses playback when the earbuds come out and resumes it when one goes back in (headsets that report it). */
    val earPause: Boolean = false,
    /** The user's own named curves, shared by every headset. */
    val saved: Map<String, EqCurve> = emptyMap(),
    /** Plays the hearing test tone in short beeps instead of a steady tone. */
    val pulsedTone: Boolean = true,
    /** Also warns when the charging case runs low, so it gets charged before the earbuds need it. */
    val caseAlert: Boolean = false,
    /** The user has read the disclaimer shown on first launch. */
    val disclaimerAccepted: Boolean = false,
    /** 0 follows the system, 1 always light, 2 always dark, 3 always pure black (ui.AppTheme). */
    val theme: Int = 0,
    /** Counts how long each app plays to headphones. Off unless the user turns it on. */
    val listeningTime: Boolean = false,
    /** versionCode whose "What's new" the user has seen; 0 before the first one. */
    val seenVersion: Int = 0,
    /** Shows only the everyday controls. What is hidden keeps working. */
    val basic: Boolean = false,
    /** When the settings were last saved to a file, on this phone; 0 for never. */
    val lastBackup: Long = 0,
    /** This phone opened the controls of AirPods although it isn't known to do that (see ClassicL2cap.works). */
    val appleLink: Boolean = false,
    /** A new install that has not picked between basic and advanced yet. */
    val askView: Boolean = false,
    /** Layout version of this file, for upgrades of older settings and backups. Files from before 1.10 have none. */
    val schema: Int = 1,
) {
    /**
     * Brings settings written by an older version up to date. Those of a newer one become this version's: with their
     * number kept, the step to that version would be left out later.
     */
    fun upgraded(): AppState {
        // 1 -> 2: saved curves, balance and per-headset hearing tests arrived; all default to "none", nothing to move.
        return copy(schema = SCHEMA)
    }

    companion object {
        const val SCHEMA = 2
        const val MAX_SAVED = 30
        const val MAX_NAME = 24
        const val BALANCE = 6f
        /** Lowest limiter threshold, in dB. */
        const val LIMITER = -6f
    }
}

object BuiltinPresets {
    private fun pk(f: Float, g: Float, q: Float) = EqFilter(FilterType.PEAK, f, g, q)
    private fun ls(f: Float, g: Float) = EqFilter(FilterType.LOW_SHELF, f, g, 0.7f)
    private fun hs(f: Float, g: Float) = EqFilter(FilterType.HIGH_SHELF, f, g, 0.7f)

    val all: Map<String, EqCurve> = linkedMapOf(
        "Bass+" to EqCurve(-6f, listOf(ls(105f, 6f), pk(60f, 1.5f, 0.9f))),
        "Vocal" to EqCurve(-4f, listOf(ls(120f, -2f), pk(1800f, 3f, 0.8f), pk(3500f, 2f, 1.2f))),
        "Treble+" to EqCurve(-5f, listOf(hs(6000f, 5f))),
        "Podcast" to EqCurve(-4f, listOf(ls(150f, -5f), pk(2500f, 3.5f, 0.7f), hs(9000f, -2f))),
        "Loudness" to EqCurve(-6f, listOf(ls(90f, 5.5f), hs(10000f, 4f))),
        "Warm" to EqCurve(-3f, listOf(ls(200f, 2.5f), hs(7000f, -2.5f))),
    )
}
