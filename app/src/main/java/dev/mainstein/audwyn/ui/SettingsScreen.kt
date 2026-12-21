package dev.mainstein.audwyn.ui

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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

private class AppInfo(val pkg: String, val label: String)

@Composable
fun SettingsScreen(core: Core) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by core.store.state.collectAsState()
    val headset by core.monitor.headset.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var presetFor by remember { mutableStateOf<String?>(null) }
    var forgetting by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .filter { it.pkg != context.packageName }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
        }
    }
    val label = { pkg: String -> apps.firstOrNull { it.pkg == pkg }?.label ?: pkg }
    val h = headset
    // App rules belong to whatever plays now: a Bluetooth headset, wired headphones or a USB DAC.
    val target by core.target.collectAsState()
    val t = target
    val profile = t?.let { state.devices[it.key] ?: DeviceProfile(name = it.name) }

    Screen {
        Header(S(R.string.app_name), S(R.string.settings))

        Card(padding = 0.dp) {
            ListRow(S(R.string.per_app), S(R.string.different_presets_and_noise_control_for)) {
                Toggle(state.perAppEq, { on -> core.store.update { it.copy(perAppEq = on) } })
            }
            if (state.perAppEq) {
                if (t == null || profile == null) {
                    Sub(S(R.string.connect_a_headset_to_set_app), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                } else {
                    (profile.appPresets.keys + profile.appNoise.keys).forEach { pkg ->
                        val ref = profile.appPresets[pkg]
                        HorizontalDivider(color = p.line)
                        val noise = profile.appNoise[pkg]?.let { " · " + noiseLabel(it) } ?: ""
                        ListRow(label(pkg), (ref?.let { presetLabel(it, profile) } ?: S(R.string.headset_preset)) + noise, onClick = { presetFor = pkg }) {
                            Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                core.store.updateDevice(t.key) { it.copy(appPresets = it.appPresets - pkg, appNoise = it.appNoise - pkg) }
                            }.padding(4.dp)) { Icon(R.drawable.ic_trash, p.muted, 18.dp, S(R.string.remove)) }
                        }
                    }
                    HorizontalDivider(color = p.line)
                    ListRow(S(R.string.add_an_app), onClick = { picking = true }) { Icon(R.drawable.ic_add, p.primary) }
                    Sub(
                        S(R.string.works_with_players_that_announce_their),
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), maxLines = 3,
                    )
                }
            }
        }

        Card(padding = 0.dp) {
            ListRow(S(R.string.global_mode), S(R.string.also_equalize_apps_that_don_t)) {
                Toggle(state.globalMode, { on -> core.store.update { it.copy(globalMode = on) } })
            }
        }

        Card(padding = 0.dp) {
            ListRow(S(R.string.low_battery_alert), S(R.string.notify_when_an_earbud_or_the, state.lowBatteryLevel)) {
                Toggle(state.lowBatteryAlert, { on -> core.store.update { it.copy(lowBatteryAlert = on) } })
            }
            if (state.lowBatteryAlert) {
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

        Card(padding = 0.dp) {
            ListRow(S(R.string.pause_when_taken_out), S(R.string.pause_music_when_both_earbuds_come)) {
                Toggle(state.earPause, { on -> core.store.update { it.copy(earPause = on) } })
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= 33) {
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

        if (android.os.Build.VERSION.SDK_INT >= 31) {
            Card(padding = 0.dp) {
                ListRow(S(R.string.wallpaper_colours), S(R.string.use_the_colours_of_your_wallpaper)) {
                    Toggle(state.dynamicColor, { on -> core.store.update { it.copy(dynamicColor = on) } })
                }
            }
        }

        if (state.devices.isNotEmpty()) {
            Card(padding = 0.dp) {
                Title(S(R.string.headsets), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                Sub(S(R.string.each_keeps_its_own_eq_and), Modifier.padding(horizontal = 16.dp), maxLines = 2)
                state.devices.forEach { (address, d) ->
                    HorizontalDivider(color = p.line, modifier = Modifier.padding(top = 8.dp))
                    ListRow(Labels.of(d.name).ifEmpty { S(R.string.headset) }, d.model ?: S(R.string.no_model)) {
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { forgetting = address }.padding(4.dp)) {
                            Icon(R.drawable.ic_trash, p.muted, 18.dp, S(R.string.forget))
                        }
                    }
                }
            }
        }

        if (h != null) {
            val details = buildString {
                append(h.name).append('\n')
                append("Control: ").append(h.brand?.protocol ?: h.link ?: "none").append('\n')
                h.brand?.firmware?.let { append("Firmware: ").append(it).append('\n') }
                h.codec?.let { append("Codec: ").append(it.label).append('\n') }
                h.brand?.let { wearLine(it) }?.let { append("Wear sensor: ").append(it).append('\n') }
                append("Services:")
                h.services.forEach { append('\n').append(it) }
            }
            Card {
                Title(S(R.string.headset_details))
                Spacer(Modifier.height(6.dp))
                Sub(S(R.string.if_noise_control_or_the_case), maxLines = 5)
                Spacer(Modifier.height(10.dp))
                Text(details, fontSize = 12.sp, color = p.muted, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Spacer(Modifier.height(10.dp))
                Sub(S(R.string.do_something_on_the_headset_then), maxLines = 3)
                Spacer(Modifier.height(6.dp))
                var marked by remember { mutableStateOf<String?>(null) }
                Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(S(R.string.opened_the_case), S(R.string.closed_the_case), S(R.string.took_one_out), S(R.string.put_it_back), S(R.string.changed_noise_mode_on_the_headset), S(R.string.pressed_a_button))
                        .forEach { m -> Chip(m, marked == m) { core.monitor.log.mark(m); marked = m } }
                }
                var full by remember { mutableStateOf(core.monitor.log.full) }
                ListRow(S(R.string.keep_whole_messages), S(R.string.up_to_kb_each_instead_of), padding = 0.dp) {
                    Toggle(full, { v -> full = v; core.monitor.log.full = v })
                }
                Spacer(Modifier.height(6.dp))
                fun report() = buildString {
                    append("Audwyn ").append(BuildConfig.VERSION_NAME).append(" · Android ").append(android.os.Build.VERSION.RELEASE).append('\n')
                    append(details).append("\n\nTraffic (oldest first):\n")
                    core.monitor.log.snapshot().forEach { append(it).append('\n') }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(S(R.string.share_report)) {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Audwyn headset report: ${h.name}")
                            .putExtra(Intent.EXTRA_TEXT, report())
                        runCatching { context.startActivity(Intent.createChooser(send, S(R.string.share_report))) }
                    }
                    SecondaryButton(S(R.string.copy)) {
                        copyText(context, "Headset report", report())
                    }
                }
            }
        }

        BackupCard(core)

        var notice by remember { mutableIntStateOf(0) }
        when (notice) {
            1 -> ChangesDialog(dev.mainstein.audwyn.data.WhatsNew.releases) { notice = 0 }
            2 -> FeatureDialog(dev.mainstein.audwyn.data.WhatsNew.tour) { notice = 0 }
            3 -> DisclaimerDialog { notice = 0 }
        }
        Card {
            Title(S(R.string.about))
            Spacer(Modifier.height(6.dp))
            Sub("Audwyn ${BuildConfig.VERSION_NAME} · GPL-3.0-or-later", maxLines = 2)
            Sub(S(R.string.presets_autoeq_by_jaakko_pasanen_mit), maxLines = 3)
            Sub(S(R.string.headset_protocols_implemented_from_public_docume), maxLines = 6)
            Sub(S(R.string.works_offline_no_internet_permission_no), maxLines = 2)
            Spacer(Modifier.height(10.dp))
            Spacer(Modifier.height(4.dp))
            ListRow(S(R.string.what_s_new), S(R.string.changes_in_the_latest_versions), onClick = { notice = 1 }, padding = 0.dp)
            ListRow(S(R.string.feature_tour), S(R.string.what_audwyn_can_do_one_screen), onClick = { notice = 2 }, padding = 0.dp)
            ListRow(S(R.string.disclaimer), S(R.string.what_audwyn_is_and_isn_t), onClick = { notice = 3 }, padding = 0.dp)
            Text(
                S(R.string.source_code), Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Mainsteinn/Audwyn"))) }
                }.padding(vertical = 4.dp),
                color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }

    forgetting?.let { address ->
        val d = state.devices[address]
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text(S(R.string.forget_1, d?.name?.ifEmpty { null } ?: "this headset")) },
            text = { Text(S(R.string.its_eq_app_rules_hearing_test)) },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    core.store.update { it.copy(devices = it.devices - address) }
                    core.batteryHistory.forget(address)
                    forgetting = null
                }) { Text(S(R.string.forget), color = p.danger) }
            },
            dismissButton = { androidx.compose.material3.TextButton({ forgetting = null }) { Text(S(R.string.cancel)) } },
        )
    }

    if (picking) {
        PickerDialog(S(R.string.choose_an_app), onDismiss = { picking = false }) {
            var filter by remember { mutableStateOf("") }
            SearchField(filter, S(R.string.search_apps)) { filter = it.take(40) }
            Spacer(Modifier.height(8.dp))
            val shown = remember(apps, filter) { apps.filter { filter.isBlank() || it.label.contains(filter.trim(), ignoreCase = true) || it.pkg.contains(filter.trim(), ignoreCase = true) } }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                items(shown, key = { it.pkg }) { a ->
                    Text(
                        a.label, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { picking = false; presetFor = a.pkg }.padding(12.dp),
                        fontSize = 14.sp, color = p.text,
                    )
                }
            }
        }
    }
    val pkg = presetFor
    if (pkg != null && t != null && profile != null) {
        val refs = buildList {
            profile.model?.let { add(PresetRef(PresetKind.AUTOEQ, it)) }
            add(PresetRef(PresetKind.FLAT))
            BuiltinPresets.all.keys.forEach { add(PresetRef(PresetKind.BUILTIN, it)) }
            add(PresetRef(PresetKind.CUSTOM))
            state.saved.keys.forEach { add(PresetRef(PresetKind.SAVED, it)) }
        }
        PickerDialog(S(R.string.settings_for, label(pkg)), onDismiss = { presetFor = null }) {
            if (!t.wired) {
                Sub(S(R.string.noise_control_while_it_plays))
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val current = profile.appNoise[pkg]
                    Chip(S(R.string.keep), current == null) { core.store.updateDevice(t.key) { it.copy(appNoise = it.appNoise - pkg) } }
                    dev.mainstein.audwyn.bt.NoiseMode.entries.forEach { m ->
                        Chip(noiseLabel(m), current == m) { core.store.updateDevice(t.key) { it.copy(appNoise = it.appNoise + (pkg to m)) } }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            Sub(S(R.string.preset))
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) { refs.forEach { r ->
                Text(
                    presetLabel(r, profile), Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        core.store.updateDevice(t.key) { it.copy(appPresets = it.appPresets + (pkg to r)) }
                        presetFor = null
                    }.padding(12.dp),
                    fontSize = 14.sp, color = p.text,
                )
            } }
        }
    }
}

private fun noiseLabel(m: dev.mainstein.audwyn.bt.NoiseMode) = when (m) {
    dev.mainstein.audwyn.bt.NoiseMode.OFF -> S(R.string.off)
    dev.mainstein.audwyn.bt.NoiseMode.TRANSPARENCY -> S(R.string.transparency)
    dev.mainstein.audwyn.bt.NoiseMode.ANC -> "ANC"
}

@Composable
private fun PickerDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Sheet(onDismiss) {
        Title(title)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

/** Save all settings to a file of the user's choosing, or restore them from one. */
@Composable
private fun BackupCard(core: Core) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = Backup.export(core.store.state.value)
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.encodeToByteArray()) } != null }.getOrDefault(false)
            }
            message = if (ok) S(R.string.settings_saved) else S(R.string.couldn_t_save_the_file)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val restored = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(Backup.MAX_BYTES + 1)
                        var n = 0
                        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        if (n > Backup.MAX_BYTES) null else Backup.restore(buf.decodeToString(0, n), core.store.state.value)
                    }
                }.getOrNull()
            }
            if (restored != null) core.store.update { restored }
            message = if (restored != null) S(R.string.settings_restored_for_headsets, restored.devices.size) else S(R.string.that_file_isn_t_an_audwyn)
        }
    }
    Card(padding = 0.dp) {
        ListRow(S(R.string.back_up_settings), S(R.string.save_eq_curves_profiles_and_preferences), onClick = { save.launch("audwyn-settings.json") })
        HorizontalDivider(color = LocalPalette.current.line)
        ListRow(S(R.string.restore_settings), message ?: S(R.string.load_a_backup_file_this_replaces), onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
    }
}

/** "L in · R out" for headsets that report where the earbuds are, with a note while the reading is unconfirmed. */
fun wearLine(b: dev.mainstein.audwyn.bt.BrandState): String? {
    fun side(v: Boolean?) = when (v) { true -> S(R.string.wear_in); false -> S(R.string.wear_out); null -> "?" }
    if (b.leftInEar == null && b.rightInEar == null) return null
    val text = if (b.leftInEar == b.rightInEar) (if (b.leftInEar == true) S(R.string.in_ear_2) else S(R.string.wear_out)) else "L ${side(b.leftInEar)} · R ${side(b.rightInEar)}"
    return if (b.wearTrusted) text else S(R.string.not_used_to_pause_yet, text)
}

