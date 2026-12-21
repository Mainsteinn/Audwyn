package dev.mainstein.audwyn.data

import androidx.annotation.DrawableRes
import dev.mainstein.audwyn.R

/** The release history the app shows, and which notice is due when it starts. */
object WhatsNew {
    data class Feature(@DrawableRes val icon: Int, val title: String, val text: String)

    /** One release. A release with [features] brings something big enough to introduce on its own screens. */
    data class Release(val code: Int, val name: String, val changes: List<String>, val features: List<Feature> = emptyList())

    enum class Notice { DISCLAIMER, FEATURES, LOG }

    /** Newest first. Add the new release at the top with every version bump. */
    val releases = listOf(
        Release(
            11500, "1.15.0",
            listOf(
                "A short disclaimer on first launch.",
                "This list of changes after every update, and a tour when a big new feature arrives.",
                "Settings › About opens the changes, the feature tour and the disclaimer at any time.",
                "Volume on connect works only when a headset connects, not when the app opens or you switch headsets.",
                "EQ graphs follow sliders at once, and Advanced shows strength, bass and treble in its 40-band dots.",
                "Fixes for the model comparison line, in-ear labels, older backups and large font sizes.",
            ),
        ),
        Release(
            11400, "1.14.0",
            listOf(
                "Tunelace is now Audwyn: same app, new name.",
                "Backups made by Tunelace restore in Audwyn.",
            ),
        ),
        Release(
            11300, "1.13.0",
            listOf(
                "The Equalizer is split into Adjust, Tone and Tools.",
                "The Hearing tab switches between the hearing test, the sound check and the microphone test.",
                "Each earbud is drawn with its battery and whether it is in your ear.",
                "Clearing filters, resetting bands or deleting a preset can be undone.",
            ),
        ),
        Release(
            11200, "1.12.0",
            listOf(
                "Strength: play any share of a preset's correction.",
                "Other measurements of the same model, from other sources and rigs.",
                "Sound check: left, right, phase and a frequency sweep.",
                "Volume when a headset connects.",
            ),
        ),
        Release(
            11100, "1.11.0",
            listOf(
                "Profiles for wired and USB headphones.",
                "Dynamic loudness that keeps bass and treble at low volume.",
                "An EQ switch on the widget and a warning when the case runs low.",
            ),
        ),
    )

    /** What the app does, for the feature tour in Settings. */
    val tour = listOf(
        Feature(R.drawable.ic_eq, "Measured EQ", "Audwyn recognises your headphones among 6,032 measured models and corrects their sound. Fine-tune it with ten sliders or parametric filters."),
        Feature(R.drawable.ic_case, "Battery and case", "Each earbud and the case on supported brands, with a 24-hour graph, the time left and low battery alerts."),
        Feature(R.drawable.ic_anc, "Noise control", "Off, Transparency and ANC from the app, the widget or Quick Settings, and per app if you like."),
        Feature(R.drawable.ic_hearing, "Personal sound", "A three-minute hearing test adds a gentle correction for each ear. The sound check finds channel and phase problems."),
        Feature(R.drawable.ic_device, "Private", "No internet permission, no accounts, no ads. Everything stays on your phone."),
    )

    /** The notice to show at start, or null. */
    fun pending(state: AppState, current: Int): Notice? = when {
        !state.disclaimerAccepted -> Notice.DISCLAIMER
        state.seenVersion in 1 until current -> if (since(state.seenVersion, current).any { it.features.isNotEmpty() }) Notice.FEATURES else Notice.LOG
        else -> null
    }

    /** Releases after [seen] up to [current], newest first. */
    fun since(seen: Int, current: Int): List<Release> = releases.filter { it.code in (seen + 1)..current }

    /**
     * The state after the disclaimer is accepted. A fresh install has nothing new to show; someone who used the
     * app before this notice existed sees what changed since the last version without one.
     */
    fun accept(state: AppState, current: Int): AppState = state.copy(
        disclaimerAccepted = true,
        seenVersion = when {
            state.seenVersion > 0 -> state.seenVersion
            state.onboarded -> releases.firstOrNull { it.code < current }?.code ?: current
            else -> current
        },
    )
}
