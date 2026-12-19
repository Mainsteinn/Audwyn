package dev.mainstein.tunelace.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.tunelace.Core
import dev.mainstein.tunelace.CrashLog
import dev.mainstein.tunelace.R
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.data.BuiltinPresets
import dev.mainstein.tunelace.data.DeviceProfile
import dev.mainstein.tunelace.data.PresetKind
import dev.mainstein.tunelace.data.PresetRef

@Composable
fun Screen(content: @Composable () -> Unit) {
    Column(
        // The status bar stays clear of scrolled content; the bottom space leaves room for the floating menu.
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp).navigationBarsPadding().padding(bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
fun Header(over: String, title: String, trailing: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Sub(over)
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

fun presetLabel(ref: PresetRef, p: DeviceProfile): String = when (ref.kind) {
    PresetKind.FLAT -> "Flat"
    PresetKind.AUTOEQ -> if (ref.name == p.model) "Recommended" else ref.name
    PresetKind.BUILTIN -> ref.name
    PresetKind.CUSTOM -> "Custom"
}

@Composable
fun DeviceScreen(core: Core, askPermissions: () -> Unit, onOpen: (Tab) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val headset by core.monitor.headset.collectAsState()
    val state by core.store.state.collectAsState()
    val h = headset
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    Screen {
        crash?.let { report ->
            Card {
                Title("Tunelace closed unexpectedly")
                Spacer(Modifier.height(4.dp))
                Sub("A crash report was saved on this device. Copy it and send it to the developer to get it fixed.", maxLines = 3)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Copy report") {
                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Tunelace crash report", report))
                    }
                    SecondaryButton("Dismiss") { CrashLog.clear(context); crash = null }
                }
            }
        }
        if (!core.monitor.hasPermission()) {
            Header("Welcome", "Tunelace")
            Card {
                Title("Allow Bluetooth access")
                Spacer(Modifier.height(4.dp))
                Sub("Needed to see your headset, its battery and codec, and to switch noise control.", maxLines = 3)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Allow", onClick = askPermissions)
            }
            return@Screen
        }
        if (h == null) {
            Header("Not connected", "No headset")
            Card {
                Title("Connect your headphones")
                Spacer(Modifier.height(4.dp))
                Sub("Pair or connect them in Bluetooth settings. Tunelace finds the model and loads its EQ automatically.", maxLines = 3)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Bluetooth settings") { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            }
            return@Screen
        }
        val profile = state.devices[h.address] ?: DeviceProfile(name = h.name)
        Header("Connected", h.name) {
            h.codec?.let { c -> Column(horizontalAlignment = Alignment.End) { Tag(c.label); if (c.detail.isNotEmpty()) Sub(c.detail) } }
        }
        BatteryCard(h)
        NoiseCard(core, h)
        EqCard(core, h.address, profile, onOpen)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.weight(1f), padding = 14.dp, onClick = { onOpen(Tab.EQ) }) {
                Sub("Model")
                Text(profile.model ?: "Not matched", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Card(Modifier.weight(1f), padding = 14.dp, onClick = { onOpen(Tab.HEARING) }) {
                Sub("Hearing test")
                Text(
                    when { !state.hearing.isValid -> "Not taken"; profile.hearingCorrection -> "Applied"; else -> "Off" },
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text,
                )
            }
        }
    }
}

@Composable
private fun BatteryCard(h: Headset) {
    val p = LocalPalette.current
    val b = h.brand
    Card {
        if (b?.left != null || b?.right != null || b?.case != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Battery("Left", b.left, b.leftCharging) { Text("L", fontWeight = FontWeight.Bold, color = p.text) }
                Battery("Right", b.right, b.rightCharging) { Text("R", fontWeight = FontWeight.Bold, color = p.text) }
                Battery("Case", b.case, b.caseCharging, p.accent) { Icon(R.drawable.ic_case, p.text, 22.dp) }
            }
        } else {
            val level = b?.single ?: h.battery
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ring(level, p.primary) { Icon(R.drawable.ic_device, p.text, 22.dp) }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(level?.let { "$it%" } ?: "–", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.text)
                    Sub(if (level == null) "This headset doesn't report its battery" else "Battery")
                }
            }
        }
    }
}

@Composable
private fun Battery(label: String, value: Int?, charging: Boolean, color: androidx.compose.ui.graphics.Color = LocalPalette.current.primary, icon: @Composable () -> Unit) {
    val p = LocalPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Ring(value, color) { icon() }
        Spacer(Modifier.height(6.dp))
        Text(value?.let { "$it%" } ?: "–", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.text)
        Sub(if (charging) "$label · charging" else label)
    }
}

@Composable
private fun NoiseCard(core: Core, h: Headset) {
    val modes = h.brand?.noiseModes.orEmpty()
    Card {
        Title("Noise control")
        Spacer(Modifier.height(12.dp))
        val b = h.brand
        if (modes.isEmpty()) {
            Sub(
                when {
                    b != null -> "The headset hasn't reported noise control. If it has ANC, use its buttons or the maker's app."
                    h.link?.startsWith("Trying") == true -> "Connecting to the headset's controls…"
                    else -> "Not available for this model yet. Equalizer, battery and codec still work. Settings › Headset details shows what it offers."
                },
                maxLines = 3,
            )
        } else {
            val all = listOf(
                Segment("Off", R.drawable.ic_noise_off, NoiseMode.OFF),
                Segment("Transparency", R.drawable.ic_transparency, NoiseMode.TRANSPARENCY),
                Segment("ANC", R.drawable.ic_anc, NoiseMode.ANC),
            ).filter { it.key in modes }
            val settable = b?.noiseSettable != false
            Segmented(all, b?.noise, enabled = settable) { core.monitor.setNoise(it as NoiseMode) }
            if (!settable) {
                Spacer(Modifier.height(8.dp))
                Sub("Shown from the headset. Switch it with a touch on the earbuds.", maxLines = 2)
            }
        }
    }
}

@Composable
private fun EqCard(core: Core, address: String, profile: DeviceProfile, onOpen: (Tab) -> Unit) {
    val p = LocalPalette.current
    val curve = core.curveOf(profile.preset, profile)
    Card(onClick = { onOpen(Tab.EQ) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title("Equalizer")
                Sub(if (profile.eqEnabled) presetLabel(profile.preset, profile) + (profile.model?.let { " · $it" } ?: "") else "Off")
            }
            Toggle(profile.eqEnabled, { on -> core.store.updateDevice(address) { it.copy(eqEnabled = on) } })
        }
        CurveGraph(if (profile.eqEnabled) curve else dev.mainstein.tunelace.audio.EqCurve.FLAT, Modifier.fillMaxWidth().height(84.dp).padding(vertical = 8.dp))
        PresetChips(profile) { ref -> core.store.updateDevice(address) { it.copy(preset = ref, eqEnabled = true) } }
    }
}

@Composable
fun PresetChips(profile: DeviceProfile, onPick: (PresetRef) -> Unit) {
    val refs = buildList {
        profile.model?.let { add(PresetRef(PresetKind.AUTOEQ, it)) }
        add(PresetRef(PresetKind.FLAT))
        BuiltinPresets.all.keys.forEach { add(PresetRef(PresetKind.BUILTIN, it)) }
        add(PresetRef(PresetKind.CUSTOM))
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        refs.forEach { r -> Chip(presetLabel(r, profile), profile.preset == r) { onPick(r) } }
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(if (enabled) p.primary else p.track)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = p.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(p.soft).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = p.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

