package dev.mainstein.audwyn.data

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dev.mainstein.audwyn.R

/** The release history the app shows, and which notice is due when it starts. */
object WhatsNew {
    data class Feature(@DrawableRes val icon: Int, @StringRes val title: Int, @StringRes val text: Int)

    /** One release. A release with [features] brings something big enough to introduce on its own screens. */
    data class Release(val code: Int, val name: String, val changes: List<Int>, val features: List<Feature> = emptyList())

    enum class Notice { DISCLAIMER, VIEW, FEATURES, LOG }

    /** Newest first. Add the new release at the top with every version bump. */
    val releases = listOf(
        Release(12100, "1.21.0", listOf(R.string.wn_pods_noise, R.string.wn_pods_battery, R.string.wn_pods_talk, R.string.wn_pods_settings, R.string.wn_pods_model, R.string.wn_honor, R.string.wn_tribit)),
        Release(12003, "1.20.3", listOf(R.string.wn_battery_moves, R.string.wn_low_after_loss, R.string.wn_model_right, R.string.wn_undo_named, R.string.wn_report_link)),
        Release(12002, "1.20.2", listOf(R.string.wn_oneplus, R.string.wn_share_all, R.string.wn_says_why, R.string.wn_when_worn, R.string.wn_reconnect, R.string.wn_codec_names, R.string.wn_link_crash)),
        Release(12001, "1.20.1", listOf(R.string.wn_soundcore, R.string.wn_newer, R.string.wn_real_mode, R.string.wn_once, R.string.wn_typed, R.string.wn_app_rule, R.string.wn_history, R.string.wn_renamed, R.string.wn_test_stops, R.string.wn_font)),
        Release(
            12000, "1.20.0",
            listOf(R.string.wn_sleep, R.string.wn_night, R.string.wn_ears, R.string.wn_poweramp, R.string.wn_beats, R.string.wn_names, R.string.wn_basic, R.string.wn_tools),
            features = listOf(Feature(R.drawable.ic_moon, R.string.sleep_timer, R.string.wn_feat_sleep), Feature(R.drawable.ic_settings, R.string.view_basic_title, R.string.wn_feat_basic)),
        ),
        Release(
            11900, "1.19.0",
            listOf(R.string.wn_dynamics, R.string.wn_tilt, R.string.wn_connect_noise, R.string.wn_airpods, R.string.wn_le_audio, R.string.wn_eq_help),
            features = listOf(
                Feature(R.drawable.ic_moon, R.string.night_mode, R.string.wn_feat_dynamics),
                Feature(R.drawable.ic_anc, R.string.noise_when_it_connects, R.string.noise_when_it_connects_text),
            ),
        ),
        Release(11802, "1.18.2", listOf(R.string.wn_oled, R.string.wn_no_access, R.string.wn_real_output, R.string.wn_retry_reset, R.string.wn_loud_warning)),
        Release(11801, "1.18.1", listOf(R.string.wn_smoother, R.string.wn_accurate)),
        Release(
            11800, "1.18.0",
            listOf(
                R.string.wn_only_headphones,
                R.string.wn_share_link,
                R.string.wn_widget_more,
                R.string.wn_model_search_owner,
                R.string.wn_mono_and_info,
                R.string.wn_hearing_volume,
            ),
        ),
        Release(
            11700, "1.17.0",
            listOf(
                R.string.wn_new_tabs,
                R.string.wn_listening_time,
                R.string.wn_settings_groups,
                R.string.wn_noise_icons,
                R.string.wn_check_updates,
            ),
            features = listOf(
                Feature(R.drawable.ic_clock, R.string.listening_time, R.string.wn_feat_listening),
                Feature(R.drawable.ic_tools, R.string.tools, R.string.wn_feat_tools),
            ),
        ),
        Release(
            11600, "1.16.0",
            listOf(
                R.string.wn_languages,
                R.string.wn_language_setting,
                R.string.wn_language_fallback,
                R.string.wn_battery_rings,
            ),
        ),
        Release(
            11500, "1.15.0",
            listOf(
                R.string.a_short_disclaimer_on_first_launch,
                R.string.this_list_of_changes_after_every,
                R.string.settings_about_opens_the_changes_the,
                R.string.volume_on_connect_works_only_when,
                R.string.eq_graphs_follow_sliders_at_once,
                R.string.fixes_for_the_model_comparison_line,
            ),
        ),
        Release(
            11400, "1.14.0",
            listOf(
                R.string.tunelace_is_now_audwyn_same_app,
                R.string.backups_made_by_tunelace_restore_in,
            ),
        ),
        Release(
            11300, "1.13.0",
            listOf(
                R.string.the_equalizer_is_split_into_adjust,
                R.string.the_hearing_tab_switches_between_the,
                R.string.each_earbud_is_drawn_with_its,
                R.string.clearing_filters_resetting_bands_or_deleting,
            ),
        ),
        Release(
            11200, "1.12.0",
            listOf(
                R.string.strength_play_any_share_of_a,
                R.string.other_measurements_of_the_same_model,
                R.string.sound_check_left_right_phase_and,
                R.string.volume_when_a_headset_connects,
            ),
        ),
        Release(
            11100, "1.11.0",
            listOf(
                R.string.profiles_for_wired_and_usb_headphones,
                R.string.dynamic_loudness_that_keeps_bass_and,
                R.string.an_eq_switch_on_the_widget,
            ),
        ),
    )

    /** What the app does, for the feature tour in Settings. */
    val tour = listOf(
        Feature(R.drawable.ic_eq, R.string.measured_eq, R.string.audwyn_recognises_your_headphones_among_measured),
        Feature(R.drawable.ic_case, R.string.battery_and_case, R.string.each_earbud_and_the_case_on),
        Feature(R.drawable.ic_anc, R.string.tile_noise, R.string.off_transparency_and_anc_from_the),
        Feature(R.drawable.ic_hearing, R.string.personal_sound, R.string.a_three_minute_hearing_test_adds),
        Feature(R.drawable.ic_device, R.string.private_label, R.string.no_internet_permission_no_accounts_no),
    )

    /** The notice to show at start, or null. */
    fun pending(state: AppState, current: Int): Notice? = when {
        !state.disclaimerAccepted -> Notice.DISCLAIMER
        // Only on a new install: whoever used the app before keeps every control where it was.
        state.askView -> Notice.VIEW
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
        askView = state.seenVersion == 0 && !state.onboarded,
        seenVersion = when {
            state.seenVersion > 0 -> state.seenVersion
            state.onboarded -> releases.firstOrNull { it.code < current }?.code ?: current
            else -> current
        },
    )
}
