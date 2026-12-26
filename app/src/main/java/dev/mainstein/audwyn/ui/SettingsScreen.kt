package dev.mainstein.audwyn.ui

import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.mainstein.audwyn.S
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.mainstein.audwyn.BuildConfig
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.data.BuiltinPresets
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import dev.mainstein.audwyn.data.Backup
import kotlinx.coroutines.withContext


/** The groups on the Settings tab; each opens its own page. */
enum class SettingsPage { HEADSETS, NOTIFICATIONS, PLAYBACK, APPEARANCE, PRIVACY, ABOUT }

const val RELEASES_URL = "https://github.com/Mainsteinn/Audwyn/releases/latest"

@Composable
fun SettingsScreen(core: Core, open: SettingsPage?, onOpen: (SettingsPage?) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by core.store.state.collectAsState()
    // Deleting the headset that plays now would only bring it straight back, so that one is reset instead.
    val target by core.target.collectAsState()
    var forgetting by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<String?>(null) }
    val back = { onOpen(null) }

    val kept = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    PageHost(open, back, "settings") { page -> when (page) {
        SettingsPage.HEADSETS -> SubPage(S(R.string.headsets), back, R.drawable.ic_device, ToolColors.blue) {
            if (state.devices.isEmpty()) Card { Sub(S(R.string.no_saved_headsets_yet)) }
            if (state.devices.isNotEmpty()) {
                Card(padding = 0.dp) {
                    Title(S(R.string.headsets), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                    Sub(S(R.string.each_keeps_its_own_eq_and), Modifier.padding(horizontal = 16.dp))
                    state.devices.forEach { (address, d) ->
                        HorizontalDivider(color = p.line, modifier = Modifier.padding(top = 8.dp))
                        ListRow(Labels.of(d, S(R.string.headset)), listOfNotNull(Labels.of(d.name).takeIf { d.nickname.isNotBlank() && it.isNotEmpty() }, d.model ?: S(R.string.no_model)).distinct().joinToString(" · "), onClick = { naming = address }) {
                            Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { forgetting = address }.padding(4.dp)) {
                                if (address == target?.key) Icon(R.drawable.ic_refresh, p.muted, 18.dp, S(R.string.reset_to_defaults))
                                else Icon(R.drawable.ic_trash, p.muted, 18.dp, S(R.string.forget))
                            }
                        }
                    }
                }
            }

        }
        SettingsPage.NOTIFICATIONS -> SubPage(S(R.string.notifications), back, R.drawable.ic_bell, ToolColors.indigo) {
            NotificationsOff(state.lowBatteryAlert)
            Card(padding = 0.dp) {
                ListRow(S(R.string.low_battery_alert), S(R.string.notify_when_an_earbud_or_the, state.lowBatteryLevel)) {
                    Toggle(state.lowBatteryAlert, { on -> core.store.update { it.copy(lowBatteryAlert = on) } })
                }
                Expand(state.lowBatteryAlert) {
                    Wrap(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), gap = 6.dp) {
                        listOf(10, 15, 20, 30).forEach { v ->
                            Chip("$v%", state.lowBatteryLevel == v) { core.store.update { it.copy(lowBatteryLevel = v) } }
                        }
                    }
                    ListRow(S(R.string.include_the_case), S(R.string.warn_when_the_charging_case_runs)) {
                        Toggle(state.caseAlert, { on -> core.store.update { it.copy(caseAlert = on) } })
                    }
                }
                HorizontalDivider(color = p.line)
                ListRow(S(R.string.battery_on_lock_screen), S(R.string.show_the_headset_battery_in_the)) {
                    Toggle(state.lockScreenBattery, { on -> core.store.update { it.copy(lockScreenBattery = on) } })
                }
            }

        }
        SettingsPage.PLAYBACK -> SubPage(S(R.string.playback), back, R.drawable.ic_play, ToolColors.sky) {
            Card(padding = 0.dp) {
                ListRow(S(R.string.pause_when_taken_out), S(R.string.pause_music_when_both_earbuds_come)) {
                    Toggle(state.earPause, { on -> core.store.update { it.copy(earPause = on) } })
                }
            }

            BackgroundRow()
            MonoAudioRow()
            Card(padding = 0.dp) {
                ListRow(S(R.string.per_app_and_global_mode), S(R.string.now_in_the_sound_tab), padding = 16.dp)
            }
        }
        SettingsPage.APPEARANCE -> SubPage(S(R.string.appearance), back, R.drawable.ic_palette, ToolColors.steel) {
            Card {
                Title(S(R.string.theme))
                Spacer(Modifier.height(10.dp))
                val system = if (androidx.compose.foundation.isSystemInDarkTheme()) AppTheme.DARK else AppTheme.LIGHT
                Segmented(
                    listOf(Segment(S(R.string.theme_light), null, AppTheme.LIGHT), Segment(S(R.string.theme_dark), null, AppTheme.DARK), Segment("OLED", null, AppTheme.OLED)),
                    if (state.theme == AppTheme.SYSTEM) system else state.theme,
                ) { m -> core.store.update { it.copy(theme = m as Int) } }
                Spacer(Modifier.height(6.dp))
                // Off keeps what is on screen; choosing a theme above turns it off too.
                ListRow(S(R.string.theme_follow), S(R.string.theme_follow_text), padding = 0.dp) {
                    Toggle(state.theme == AppTheme.SYSTEM, { on -> core.store.update { it.copy(theme = if (on) AppTheme.SYSTEM else system) } })
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                Card(padding = 0.dp) {
                    ListRow(S(R.string.wallpaper_colours), S(R.string.use_the_colours_of_your_wallpaper)) {
                        Toggle(state.dynamicColor, { on -> core.store.update { it.copy(dynamicColor = on) } })
                    }
                }
            }

            LanguageCard()
        }
        SettingsPage.PRIVACY -> SubPage(S(R.string.privacy_and_data), back, R.drawable.ic_shield, ToolColors.sky) { PrivacyPage(core) }
        SettingsPage.ABOUT -> SubPage(S(R.string.about), back, R.drawable.ic_info, ToolColors.blue) {
            var notice by remember { mutableIntStateOf(0) }
            when (notice) {
                1 -> ChangesDialog(dev.mainstein.audwyn.data.WhatsNew.releases) { notice = 0 }
                2 -> FeatureDialog(dev.mainstein.audwyn.data.WhatsNew.tour) { notice = 0 }
                3 -> DisclaimerDialog { notice = 0 }
            }
            Card {
                Title(S(R.string.about))
                Spacer(Modifier.height(6.dp))
                Sub("Audwyn ${BuildConfig.VERSION_NAME} · GPL-3.0-or-later")
                Sub(S(R.string.presets_autoeq_by_jaakko_pasanen_mit))
                Sub(S(R.string.headset_protocols_implemented_from_public_docume))
                Sub(S(R.string.works_offline_no_internet_permission_no))
                Spacer(Modifier.height(10.dp))
                ListRow(S(R.string.what_s_new), S(R.string.changes_in_the_latest_versions), onClick = { notice = 1 }, padding = 0.dp)
                ListRow(S(R.string.feature_tour), S(R.string.what_audwyn_can_do_one_screen), onClick = { notice = 2 }, padding = 0.dp)
                ListRow(S(R.string.disclaimer), S(R.string.what_audwyn_is_and_isn_t), onClick = { notice = 3 }, padding = 0.dp)
                ListRow(S(R.string.check_for_updates), S(R.string.opens_the_latest_release), onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))) }
                }, padding = 0.dp)
                Text(
                    S(R.string.source_code), Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Mainsteinn/Audwyn"))) }
                    }.padding(vertical = 4.dp),
                    color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        null -> kept.SaveableStateProvider("settings") { Screen {
            Header(S(R.string.app_name), S(R.string.settings))
            Card {
                Title(S(R.string.view_level))
                Sub(S(R.string.view_level_text))
                Spacer(Modifier.height(10.dp))
                Segmented(listOf(Segment(S(R.string.view_basic), null, true), Segment(S(R.string.advanced), null, false)), state.basic) { v -> core.store.update { it.copy(basic = v as Boolean) } }
            }
            Card(padding = 0.dp) {
                GroupRow(R.drawable.ic_device, ToolColors.blue, S(R.string.headsets), if (state.devices.isEmpty()) S(R.string.none_yet) else S(R.string.n_saved, state.devices.size)) { onOpen(SettingsPage.HEADSETS) }
                HorizontalDivider(color = p.line)
                GroupRow(R.drawable.ic_bell, ToolColors.indigo, S(R.string.notifications), if (state.lowBatteryAlert) S(R.string.low_battery_at, state.lowBatteryLevel) else S(R.string.off)) { onOpen(SettingsPage.NOTIFICATIONS) }
                HorizontalDivider(color = p.line)
                GroupRow(R.drawable.ic_play, ToolColors.sky, S(R.string.playback), S(R.string.pause_when_taken_out)) { onOpen(SettingsPage.PLAYBACK) }
            }
            Card(padding = 0.dp) {
                GroupRow(R.drawable.ic_palette, ToolColors.steel, S(R.string.appearance), S(R.string.theme_colours_and_language)) { onOpen(SettingsPage.APPEARANCE) }
                HorizontalDivider(color = p.line)
                GroupRow(R.drawable.ic_shield, ToolColors.sky, S(R.string.privacy_and_data), if (state.listeningTime) S(R.string.listening_time_on) else S(R.string.works_offline_short)) { onOpen(SettingsPage.PRIVACY) }
            }
            Card(padding = 0.dp) {
                GroupRow(R.drawable.ic_info, ToolColors.blue, S(R.string.about), "Audwyn ${BuildConfig.VERSION_NAME}") { onOpen(SettingsPage.ABOUT) }
                HorizontalDivider(color = p.line)
                GroupRow(R.drawable.ic_refresh, ToolColors.indigo, S(R.string.check_for_updates), S(R.string.opens_the_latest_release)) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))) }
                }
            }
        } }
    } }

    naming?.let { address ->
        state.devices[address]?.let { d -> NicknameDialog(core, address, d.nickname, Labels.of(d.name)) { naming = null } }
    }
    forgetting?.let { address ->
        val d = state.devices[address]
        val name = d?.let { Labels.of(it, S(R.string.headset)) } ?: S(R.string.headset)
        val connected = address == target?.key
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text(S(if (connected) R.string.reset_1 else R.string.forget_1, name)) },
            text = { Text(S(if (connected) R.string.reset_explained else R.string.its_eq_app_rules_hearing_test)) },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    core.reset(address)
                    if (!connected) core.batteryHistory.forget(address)
                    forgetting = null
                }) { Text(S(if (connected) R.string.reset_to_defaults else R.string.forget), color = p.danger) }
            },
            dismissButton = { androidx.compose.material3.TextButton({ forgetting = null }) { Text(S(R.string.cancel)) } },
        )
    }

}

/** Alerts that Android holds back look switched on here: say so, and where to change it. */
@Composable
private fun NotificationsOff(wanted: Boolean) {
    val context = LocalContext.current
    fun allowed() = runCatching { androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(true)
    var ok by remember { mutableStateOf(allowed()) }
    // Looked at again on the way back from Android's settings.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { ok = allowed(); onPauseOrDispose {} }
    if (ok || !wanted) return
    Card {
        Title(S(R.string.notifications_off))
        Spacer(Modifier.height(4.dp))
        Sub(S(R.string.notifications_off_text))
        Spacer(Modifier.height(12.dp))
        SecondaryButton(S(R.string.app_settings)) {
            runCatching {
                context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
            }.onFailure { openAppSettings(context) }
        }
    }
}

@Composable
private fun GroupRow(icon: Int, tint: androidx.compose.ui.graphics.Color, title: String, subtitle: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        IconBadge(icon, tint, 40.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Sub(subtitle)
        }
        Icon(R.drawable.ic_chevron, p.muted, 18.dp)
    }
}

@Composable
private fun LanguageCard() {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    // Android 13+ keeps a language per app; its own settings page lists the ones in locales_config.
    val language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].let { it.getDisplayLanguage(it).replaceFirstChar { c -> c.titlecase(it) } }
    Card(padding = 0.dp) {
        ListRow(S(R.string.language), language, onClick = {
            runCatching {
                context.startActivity(Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        })
    }
}

@Composable
private fun PrivacyPage(core: Core) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    var deleting by remember { mutableStateOf(false) }
    Card {
        Title(S(R.string.on_this_phone_only))
        Spacer(Modifier.height(6.dp))
        Sub(S(R.string.works_offline_no_internet_permission_no))
    }
    Card(padding = 0.dp) {
        ListRow(S(R.string.listening_time), S(R.string.listening_privacy)) {
            Toggle(state.listeningTime, { on -> core.store.update { it.copy(listeningTime = on) } })
        }
        HorizontalDivider(color = p.line)
        ListRow(S(R.string.delete_listening_data), S(R.string.removes_every_day_counted_so_far), onClick = { deleting = true }) {
            Icon(R.drawable.ic_trash, p.danger, 20.dp)
        }
    }
    if (deleting) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(S(R.string.delete_listening_data)) },
            text = { Text(S(R.string.removes_every_day_counted_so_far)) },
            confirmButton = { androidx.compose.material3.TextButton({ core.listening.clear(); deleting = false }) { Text(S(R.string.delete), color = p.danger) } },
            dismissButton = { androidx.compose.material3.TextButton({ deleting = false }) { Text(S(R.string.cancel)) } },
        )
    }
}

/** Headset details and the traffic log, for adding support for a model: a page under Tools. */
@Composable
internal fun HeadsetReportCard(core: Core) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val headset by core.monitor.headset.collectAsState()
    val h = headset
    if (h == null) Card { Sub(S(R.string.connect_a_headset_to_make_a_report)) }
    if (h != null) {
        // Android names AirPods after their owner, which is nobody's business here.
        val shown = dev.mainstein.audwyn.bt.LinkLog.withoutAddresses(dev.mainstein.audwyn.data.withoutOwner(h.model))
        val details = buildString {
            append(shown).append('\n')
            h.brand?.model?.let { append("Model: ").append(it).append('\n') }
            append("Control: ").append(h.control ?: "none").append('\n')
            h.brand?.firmware?.let { append("Firmware: ").append(it).append('\n') }
            h.codec?.let { append("Codec: ").append(it.label).append('\n') }
            h.brand?.let { wearLine(it) }?.let { append("Wear sensor: ").append(it).append('\n') }
            append("Services:")
            h.services.forEach { append('\n').append(it) }
        }
        NoteCard(R.drawable.ic_info, ToolColors.sky, null, S(R.string.if_noise_control_or_the_case))
        Card {
            Title(S(R.string.headset_details))
            Sub(listOfNotNull(Labels.of(h.model), h.brand?.model).joinToString(" · "))
            Spacer(Modifier.height(8.dp))
            MetaRow(S(R.string.report_control), h.control ?: "—")
            MetaRow(S(R.string.report_codec), h.codec?.label ?: "—")
            MetaRow(S(R.string.report_firmware), h.brand?.firmware ?: "—")
            MetaRow(S(R.string.report_wear), h.brand?.let { wearLine(it) } ?: "—")
            if (h.services.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Sub(S(R.string.report_services))
                Spacer(Modifier.height(5.dp))
                Text(
                    h.services.joinToString("\n"), Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.bg).horizontalScroll(rememberScrollState()).padding(12.dp),
                    fontSize = 11.sp, lineHeight = 16.sp, color = p.muted, softWrap = false, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
            }
            RetryRow(core, h)
        }
        Card {
            Title(S(R.string.report_capture))
            Spacer(Modifier.height(4.dp))
            Sub(S(R.string.do_something_on_the_headset_then))
            Spacer(Modifier.height(6.dp))
            var marked by remember { mutableStateOf<String?>(null) }
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(S(R.string.opened_the_case), S(R.string.closed_the_case), S(R.string.took_one_out), S(R.string.put_it_back), S(R.string.changed_noise_mode_on_the_headset), S(R.string.pressed_a_button))
                    .forEach { m -> Chip(m, marked == m, icon = if (marked == m) R.drawable.ic_check else null) { core.monitor.log.mark(m); marked = m } }
            }
            var full by remember { mutableStateOf(core.monitor.log.full) }
            ListRow(S(R.string.keep_whole_messages), S(R.string.up_to_kb_each_instead_of), padding = 0.dp) {
                Toggle(full, { v -> full = v; core.monitor.log.full = v })
            }
            Spacer(Modifier.height(6.dp))
            fun report() = buildString {
                append("Audwyn ").append(BuildConfig.VERSION_NAME).append(" · Android ").append(android.os.Build.VERSION.RELEASE).append(" · ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n')
                append(details).append("\n\nTraffic (oldest first):\n")
                core.monitor.log.snapshot().forEach { append(it).append('\n') }
            }
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(S(R.string.share_report), Modifier.weight(1f).fillMaxHeight()) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Audwyn headset report: $shown")
                        .putExtra(Intent.EXTRA_TEXT, report())
                    runCatching { context.startActivity(Intent.createChooser(send, S(R.string.share_report))) }
                }
                SecondaryButton(S(R.string.copy), Modifier.weight(1f).fillMaxHeight()) {
                    copyText(context, "Headset report", report())
                }
            }
        }
    }


}

@Composable
private fun MetaRow(label: String, value: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, Modifier.weight(0.4f), fontSize = 13.sp, color = p.muted)
        Text(value, Modifier.weight(0.6f), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.text)
    }
}

/** Save all settings to a file of the user's choosing, or restore them from one after a look at what is in it. */
@Composable
internal fun BackupCard(core: Core) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    val undoBar = LocalUndo.current
    // What happened, and whether it went well: each result shows in the card it belongs to.
    var saved by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var loaded by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // A backup that was read, waiting for a yes.
    var found by remember { mutableStateOf<dev.mainstein.audwyn.data.AppState?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val now = core.store.state.value
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(Backup.export(now).encodeToByteArray()) } != null }.getOrDefault(false)
            }
            if (ok) core.store.update { it.copy(lastBackup = System.currentTimeMillis()) }
            saved = (if (ok) S(R.string.settings_saved) else S(R.string.couldn_t_save_the_file)) to ok
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            found = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(Backup.MAX_BYTES + 1)
                        var n = 0
                        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        if (n > Backup.MAX_BYTES) null else Backup.restore(buf.decodeToString(0, n), core.store.state.value)
                    }
                }.getOrNull()
            }
            loaded = if (found == null) S(R.string.that_file_isn_t_an_audwyn) to false else null
        }
    }
    Card {
        BackupHead(R.drawable.ic_download, ToolColors.blue, S(R.string.back_up_settings), S(R.string.backup_text))
        Spacer(Modifier.height(14.dp))
        BackupContents(state)
        Spacer(Modifier.height(14.dp))
        PrimaryButton(S(R.string.backup_button), Modifier.fillMaxWidth()) {
            // Some work profiles and stripped-down phones have no file picker.
            runCatching { save.launch("audwyn-settings.json") }.onFailure { saved = S(R.string.no_file_picker) to false }
        }
        Banner(saved)
        val last = if (state.lastBackup == 0L) S(R.string.backup_never)
        else S(R.string.backup_last, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(state.lastBackup)))
        Text(last, Modifier.fillMaxWidth().padding(top = 10.dp), fontSize = 12.sp, color = p.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    Card {
        BackupHead(R.drawable.ic_refresh, ToolColors.indigo, S(R.string.restore_settings), S(R.string.restore_text))
        Spacer(Modifier.height(14.dp))
        SecondaryButton(S(R.string.restore_button), Modifier.fillMaxWidth()) {
            runCatching { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }.onFailure { loaded = S(R.string.no_file_picker) to false }
        }
        Banner(loaded)
    }
    NoteCard(R.drawable.ic_shield, ToolColors.steel, S(R.string.backup_stays), S(R.string.backup_stays_text))
    found?.let { backup ->
        RestoreDialog(backup, { found = null }) {
            val before = core.store.state.value
            core.store.update { backup }
            found = null
            val text = S(R.string.settings_restored_for_headsets, backup.devices.size)
            loaded = text to true
            undoBar.show(text) { core.store.update { before }; loaded = null }
        }
    }
}

/** Asks before a backup replaces the settings, and says what it holds. */
@Composable
internal fun RestoreDialog(backup: dev.mainstein.audwyn.data.AppState, onCancel: () -> Unit, onRestore: () -> Unit) = androidx.compose.material3.AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(S(R.string.restore_question)) },
    text = {
        Column {
            BackupContents(backup)
            Spacer(Modifier.height(14.dp))
            Text(S(R.string.restore_replaces), fontSize = 14.sp)
        }
    },
    confirmButton = { androidx.compose.material3.TextButton(onRestore) { Text(S(R.string.restore_do)) } },
    dismissButton = { androidx.compose.material3.TextButton(onCancel) { Text(S(R.string.cancel)) } },
)

@Composable
private fun BackupHead(icon: Int, tint: androidx.compose.ui.graphics.Color, title: String, text: String) = Row {
    IconBadge(icon, tint, 44.dp)
    Column(Modifier.padding(start = 12.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = LocalPalette.current.text)
        Spacer(Modifier.height(3.dp))
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = LocalPalette.current.muted)
    }
}

/** What a backup of [state] holds, line by line. */
@Composable
private fun BackupContents(state: dev.mainstein.audwyn.data.AppState) {
    val p = LocalPalette.current
    val tested = state.hearing.isValid || state.devices.values.any { it.hearing?.isValid == true }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(horizontal = 14.dp, vertical = 6.dp)) {
        listOf(
            Triple(R.string.backup_has_devices, state.devices.size.toString(), state.devices.isNotEmpty()),
            Triple(R.string.backup_has_presets, state.saved.size.toString(), state.saved.isNotEmpty()),
            Triple(R.string.backup_has_hearing, if (tested) null else S(R.string.not_taken), tested),
            Triple(R.string.backup_has_preferences, null, true),
        ).forEach { (name, value, there) ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 7.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Box(Modifier.size(16.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    if (there) Icon(R.drawable.ic_check, p.primary, 16.dp) else Box(Modifier.size(5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(p.muted))
                }
                Text(S(name), Modifier.weight(1f).padding(horizontal = 10.dp), fontSize = 14.sp, color = if (there) p.text else p.muted)
                if (value != null) Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.muted, style = tabular())
            }
        }
    }
}

/** How an action in this card ended. */
@Composable
private fun Banner(message: Pair<String, Boolean>?) = Expand(message != null) {
    val p = LocalPalette.current
    val (text, ok) = lastOf(message, "" to true)
    val tint = if (ok) p.primary else p.danger
    Row(Modifier.semantics(mergeDescendants = true) { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Icon(if (ok) R.drawable.ic_check else R.drawable.ic_info, tint, 18.dp)
        Text(text, Modifier.padding(start = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.text)
    }
}

/** "L in · R out" for headsets that report where the earbuds are, with a note while the reading is unconfirmed. */
fun wearLine(b: dev.mainstein.audwyn.bt.BrandState): String? {
    fun side(v: Boolean?) = when (v) { true -> S(R.string.wear_in); false -> S(R.string.wear_out); null -> "?" }
    if (b.leftInEar == null && b.rightInEar == null) return null
    val text = if (b.leftInEar == b.rightInEar) (if (b.leftInEar == true) S(R.string.in_ear_2) else S(R.string.wear_out)) else "L ${side(b.leftInEar)} · R ${side(b.rightInEar)}"
    return if (b.wearTrusted) text else S(R.string.not_used_to_pause_yet, text)
}

