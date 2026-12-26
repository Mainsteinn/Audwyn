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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.semantics.Role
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


private class AppInfo(val pkg: String, val label: String, val media: Boolean = false)

/** App rules (preset and noise control per app) and global mode: shown in the Sound tab's Apps section. */
@Composable
fun PerAppSection(core: Core) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by core.store.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var presetFor by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            // Music, podcast and video apps first: players that offer a media browser, or that call themselves audio or video.
            val players = runCatching {
                pm.queryIntentServices(Intent("android.media.browse.MediaBrowserService"), 0).map { it.serviceInfo.packageName }.toSet()
            }.getOrDefault(emptySet())
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                .map {
                    val info = it.activityInfo.applicationInfo
                    val media = it.activityInfo.packageName in players ||
                        info.category == android.content.pm.ApplicationInfo.CATEGORY_AUDIO || info.category == android.content.pm.ApplicationInfo.CATEGORY_VIDEO
                    AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString(), media)
                }
                .filter { it.pkg != context.packageName }
                .distinctBy { it.pkg }
                // The alphabet of the phone's language: Ç after C and not after Z.
                .sortedWith(compareBy<AppInfo> { !it.media }.thenBy(java.text.Collator.getInstance()) { it.label })
        }
    }
    val label = { pkg: String -> apps.firstOrNull { it.pkg == pkg }?.label ?: pkg }
    // App rules belong to whatever plays now: a Bluetooth headset, wired headphones or a USB DAC.
    val target by core.target.collectAsState()
    val t = target
    val profile = t?.let { state.devices[it.key] ?: DeviceProfile(name = it.name) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(padding = 0.dp) {
            ListRow(S(R.string.per_app), S(R.string.different_presets_and_noise_control_for)) {
                Toggle(state.perAppEq, { on -> core.store.update { it.copy(perAppEq = on) } })
            }
            Expand(state.perAppEq) {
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
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    )
                }
            }
        }

        Card(padding = 0.dp) {
            ListRow(S(R.string.global_mode), S(R.string.also_equalize_apps_that_don_t)) {
                Toggle(state.globalMode, { on -> core.store.update { it.copy(globalMode = on) } })
            }
        }

    }

    if (picking) {
        PickerDialog(S(R.string.choose_an_app), onDismiss = { picking = false }) {
            var filter by remember { mutableStateOf("") }
            SearchField(filter, S(R.string.search_apps)) { filter = it.take(40) }
            Spacer(Modifier.height(8.dp))
            val shown = remember(apps, filter) { apps.filter { filter.isBlank() || it.label.contains(filter.trim(), ignoreCase = true) || it.pkg.contains(filter.trim(), ignoreCase = true) } }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                val media = shown.filter { it.media }
                if (media.isNotEmpty()) {
                    item(key = "h-media") { Sub(S(R.string.music_and_video), Modifier.padding(start = 12.dp, top = 6.dp, bottom = 2.dp)) }
                    items(media, key = { "m-" + it.pkg }) { a ->
                        Text(
                            a.label, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { picking = false; presetFor = a.pkg }.padding(12.dp),
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text,
                        )
                    }
                    item(key = "h-all") { Sub(S(R.string.all_apps), Modifier.padding(start = 12.dp, top = 10.dp, bottom = 2.dp)) }
                }
                items(shown.filter { !it.media }, key = { it.pkg }) { a ->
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
        val headset by core.monitor.headset.collectAsState()
        PickerDialog(S(R.string.settings_for, label(pkg)), onDismiss = { presetFor = null }) {
            val current = profile.appNoise[pkg]
            val modes = if (t.wired) emptyList() else noiseChoices(headset, t.key, current)
            if (modes.isNotEmpty()) {
                Sub(S(R.string.noise_control_while_it_plays))
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(S(R.string.keep), current == null) { core.store.updateDevice(t.key) { it.copy(appNoise = it.appNoise - pkg) } }
                    modes.forEach { m ->
                        Chip(noiseLabel(m), current == m) { core.store.updateDevice(t.key) { it.copy(appNoise = it.appNoise + (pkg to m)) } }
                    }
                }
                Expand(current != null && sharesControls(core, headset, t.key, profile)) {
                    Sub(S(R.string.needs_audwyn_open), Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(10.dp))
            }
            Sub(S(R.string.preset))
            val own = profile.appPresets[pkg]
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
                // The first one is no rule: the app plays with whatever the headset plays.
                (listOf<PresetRef?>(null) + refs).forEach { r ->
                    Text(
                        r?.let { presetLabel(it, profile) } ?: S(R.string.headset_preset),
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).selectable(own == r, role = Role.RadioButton) {
                            core.store.updateDevice(t.key) { it.copy(appPresets = if (r == null) it.appPresets - pkg else it.appPresets + (pkg to r)) }
                            presetFor = null
                        }.padding(12.dp),
                        fontSize = 14.sp, fontWeight = if (own == r) FontWeight.SemiBold else null, color = if (own == r) p.primary else p.text,
                    )
                }
            }
        }
    }
}

internal fun noiseLabel(m: dev.mainstein.audwyn.bt.NoiseMode) = when (m) {
    dev.mainstein.audwyn.bt.NoiseMode.OFF -> S(R.string.off)
    dev.mainstein.audwyn.bt.NoiseMode.TRANSPARENCY -> S(R.string.transparency)
    dev.mainstein.audwyn.bt.NoiseMode.ADAPTIVE -> S(R.string.noise_adaptive)
    dev.mainstein.audwyn.bt.NoiseMode.ANC -> "ANC"
}

internal fun noiseIcon(m: dev.mainstein.audwyn.bt.NoiseMode) = when (m) {
    dev.mainstein.audwyn.bt.NoiseMode.OFF -> R.drawable.ic_noise_off
    dev.mainstein.audwyn.bt.NoiseMode.TRANSPARENCY -> R.drawable.ic_transparency
    dev.mainstein.audwyn.bt.NoiseMode.ADAPTIVE -> R.drawable.ic_adaptive
    dev.mainstein.audwyn.bt.NoiseMode.ANC -> R.drawable.ic_anc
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

