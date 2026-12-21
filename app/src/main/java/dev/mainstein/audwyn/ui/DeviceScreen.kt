package dev.mainstein.audwyn.ui


import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.ui.semantics.contentDescription

import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.CrashLog
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.BuiltinPresets
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef

@Composable
fun Screen(
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
    overlay: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {},
    content: @Composable () -> Unit,
) = Box(Modifier.fillMaxSize()) {
    // On tablets and in landscape the cards keep a readable width, centred.
    // imePadding keeps a focused text field (EQ values) above the keyboard in edge-to-edge mode.
    Box(Modifier.fillMaxSize().imePadding().verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
        Column(
            // The status bar stays clear of scrolled content; the bottom space leaves room for the floating menu.
            Modifier.widthIn(max = 640.dp).fillMaxWidth().statusBarsPadding().displayCutoutPadding()
                .padding(horizontal = 14.dp).navigationBarsPadding().padding(bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
    overlay()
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
    PresetKind.SAVED -> ref.name
}

@Composable
fun DeviceScreen(core: Core, askPermissions: () -> Unit, onOpen: (Tab) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val headset by core.monitor.headset.collectAsState()
    val state by core.store.state.collectAsState()
    val permitted by core.monitor.permitted.collectAsState()
    // The monitor may have been created before the permission was granted (by a widget or tile): check again.
    androidx.compose.runtime.LaunchedEffect(Unit) { core.monitor.hasPermission() }
    val h = headset
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    Screen {
        crash?.let { report ->
            Card {
                Title("Audwyn closed unexpectedly")
                Spacer(Modifier.height(4.dp))
                Sub("A crash report was saved on this device. Copy it and send it to the developer to get it fixed.", maxLines = 3)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Copy report") {
                        copyText(context, "Audwyn crash report", report)
                    }
                    SecondaryButton("Dismiss") { CrashLog.clear(context); crash = null }
                }
            }
        }
        if (!permitted) {
            Header("Welcome", "Audwyn")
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
            val wired by core.target.collectAsState()
            val w = wired?.takeIf { it.wired }
            if (w != null) {
                // Wired headphones have no battery or controls, but get their own EQ like any headset.
                Header("Wired", w.name)
                EqCard(core, w.key, state.devices[w.key] ?: DeviceProfile(name = w.name), onOpen)
                return@Screen
            }
            Header("Not connected", "No headset")
            if (state.devices.isNotEmpty()) Card(onClick = { onOpen(Tab.EQ) }) {
                Title("Saved headsets")
                Sub(state.devices.values.joinToString(" · ") { it.name.ifEmpty { "Headset" } }, maxLines = 2)
                Sub("Tap to look at or change their EQ while they're away.", maxLines = 2)
            }
            Card {
                Title("Connect your headphones")
                Spacer(Modifier.height(4.dp))
                Sub("Pair or connect them in Bluetooth settings. Audwyn finds the model and loads its EQ automatically.", maxLines = 3)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Bluetooth settings") { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }
            }
            return@Screen
        }
        val profile = state.devices[h.address] ?: DeviceProfile(name = h.name)
        if (!state.onboarded) WelcomeCard(core)
        var codecInfo by remember { mutableStateOf(false) }
        Header("Connected", h.name) {
            h.codec?.let { c ->
                Column(
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "About this codec") { codecInfo = true },
                    horizontalAlignment = Alignment.End,
                ) { Tag(c.label); if (c.detail.isNotEmpty()) Sub(c.detail) }
            }
        }
        if (codecInfo) h.codec?.let { c ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { codecInfo = false },
                confirmButton = { androidx.compose.material3.TextButton({ codecInfo = false }) { Text("OK") } },
                title = { Text(c.name) },
                text = { Text(c.about + if (c.detail.isNotEmpty()) "\n\nNow: ${c.detail}." else "") },
            )
        }
        val others by core.monitor.connected.collectAsState()
        if (others.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                others.forEach { (address, name) -> Chip(name, address == h.address) { core.monitor.choose(address) } }
            }
        }
        BatteryCard(core, h)
        NoiseCard(core, h)
        h.brand?.extras?.takeIf { it.isNotEmpty() }?.let { ControlsCard(core, it) }
        if (android.os.Build.VERSION.SDK_INT >= 33) SpatialCard(h.address)
        EqCard(core, h.address, profile, onOpen)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.weight(1f), padding = 14.dp, onClick = { onOpen(Tab.EQ) }) {
                Sub("Model")
                Text(profile.model ?: "Not matched", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Card(Modifier.weight(1f), padding = 14.dp, onClick = { onOpen(Tab.HEARING) }) {
                Sub("Hearing test")
                Text(
                    when { !(profile.hearing ?: state.hearing).isValid -> "Not taken"; profile.hearingCorrection -> "Applied"; else -> "Off" },
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text,
                )
            }
        }
    }
}

@Composable
private fun BatteryCard(core: Core, h: Headset) {
    val p = LocalPalette.current
    val b = h.brand
    val history by core.batteryHistory.all.collectAsState()
    val samples = history[h.address].orEmpty()
    val settings by core.store.state.collectAsState()
    val low = settings.lowBatteryLevel
    Card {
        if (b?.left != null || b?.right != null || b?.case != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // An unconfirmed wear sensor is shown only in Headset details, never as "in ear" here.
                Earbuds(b.leftInEar.takeIf { b.wearTrusted }, b.rightInEar.takeIf { b.wearTrusted })
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BatteryBar("Left", b.left, b.leftCharging, low) { Text("L", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = p.text) }
                    BatteryBar("Right", b.right, b.rightCharging, low) { Text("R", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = p.text) }
                    if (b.case != null || b.caseCharging) BatteryBar("Case", b.case, b.caseCharging, low) { Icon(R.drawable.ic_case, p.text, 16.dp) }
                }
            }
        } else {
            val level = b?.single ?: h.battery
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ring(level, levelColor(level, low, p.primary)) { Icon(R.drawable.ic_device, p.text, 22.dp) }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(level?.let { "$it%" } ?: "–", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.text)
                    Sub(if (level == null) "This headset doesn't report its battery" else "Battery")
                }
            }
        }
        // Ticks once a minute so the 24-hour chart and time left move even when the headset sends nothing new.
        val now by produceState(System.currentTimeMillis() / 1000) {
            while (true) { kotlinx.coroutines.delay(60_000); value = System.currentTimeMillis() / 1000 }
        }
        val recent = samples.filter { now - it.t <= 24 * 3600 }
        if (recent.size >= 2) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Last 24 hours", fontSize = 12.sp, color = p.muted, modifier = Modifier.weight(1f))
                dev.mainstein.audwyn.data.BatteryMath.minutesLeft(samples, now)?.let { m ->
                    Text("About ${formatDuration(m)} left", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                }
            }
            Spacer(Modifier.height(6.dp))
            BatteryGraph(recent, now, Modifier.fillMaxWidth().height(44.dp))
        }
    }
}

internal fun formatDuration(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes < 600 -> "${minutes / 60} h ${minutes % 60} min"
    else -> "${minutes / 60} h"
}

/** Battery level over the last day, as steps (the level holds until the next reading). Gaps over an hour stay empty. */
@Composable
private fun BatteryGraph(samples: List<dev.mainstein.audwyn.data.BatterySample>, now: Long, modifier: Modifier) {
    val p = LocalPalette.current
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val from = now - 24 * 3600
        fun x(t: Long) = ((t - from).toFloat() / (24 * 3600) * w).coerceIn(0f, w)
        fun y(l: Int) = h - l / 100f * h
        drawLine(p.line, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(w, h), 1.dp.toPx())
        val stroke = 2.dp.toPx()
        for (i in samples.indices) {
            val a = samples[i]
            val end = samples.getOrNull(i + 1)?.t ?: now
            if (end - a.t > 3600) continue
            val x0 = x(a.t)
            val x1 = x(end)
            drawRect(p.accent.copy(alpha = 0.16f), androidx.compose.ui.geometry.Offset(x0, y(a.level)), androidx.compose.ui.geometry.Size((x1 - x0).coerceAtLeast(1f), h - y(a.level)))
            drawLine(p.primary, androidx.compose.ui.geometry.Offset(x0, y(a.level)), androidx.compose.ui.geometry.Offset(x1, y(a.level)), stroke)
            samples.getOrNull(i + 1)?.let { n -> if (n.t - a.t <= 3600) drawLine(p.primary, androidx.compose.ui.geometry.Offset(x1, y(a.level)), androidx.compose.ui.geometry.Offset(x1, y(n.level)), stroke) }
        }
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
            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            Segmented(all, b?.noise, enabled = settable) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                core.monitor.setNoise(it as NoiseMode)
            }
            if (!settable) {
                Spacer(Modifier.height(8.dp))
                Sub("Shown from the headset. Switch it with a touch on the earbuds.", maxLines = 2)
            }
        }
    }
}

/**
 * Android's own spatial audio (13 and later) for the connected headset. Apps can only read it; the switch lives in the
 * system's Bluetooth settings for the device, so this links there.
 */
@androidx.annotation.RequiresApi(33)
@Composable
private fun SpatialCard(address: String) {
    val context = LocalContext.current
    val sp = remember { context.getSystemService(android.media.AudioManager::class.java)?.spatializer } ?: return
    if (sp.immersiveAudioLevel == android.media.Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE) return
    var tick by remember { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(sp) {
        val l = object : android.media.Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerEnabledChanged(s: android.media.Spatializer, enabled: Boolean) { tick++ }
            override fun onSpatializerAvailableChanged(s: android.media.Spatializer, available: Boolean) { tick++ }
        }
        runCatching { sp.addOnSpatializerStateChangedListener(context.mainExecutor, l) }
        onDispose { runCatching { sp.removeOnSpatializerStateChangedListener(l) } }
    }
    val available = remember(tick, address) { runCatching { sp.isAvailable }.getOrDefault(false) }
    val enabled = remember(tick, address) { runCatching { sp.isEnabled }.getOrDefault(false) }
    val tracker = remember(tick, address) { runCatching { sp.isHeadTrackerAvailable }.getOrDefault(false) }
    Card(padding = 0.dp) {
        ListRow(
            "Spatial audio",
            when {
                !available -> "Not offered for this headset by your phone"
                enabled && tracker -> "On, with head tracking available. Change it in the headset's Bluetooth settings."
                enabled -> "On. Change it in the headset's Bluetooth settings."
                else -> "Off. Turn it on in the headset's Bluetooth settings."
            },
            onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
        ) { Icon(R.drawable.ic_chevron, LocalPalette.current.muted, 18.dp) }
    }
}

@Composable
private fun ControlsCard(core: Core, extras: List<dev.mainstein.audwyn.bt.Extra>) {
    val p = LocalPalette.current
    Card(padding = 0.dp) {
        Title("Headset controls", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
        extras.forEachIndexed { i, x ->
            if (i > 0) androidx.compose.material3.HorizontalDivider(color = p.line)
            when (x.kind) {
                dev.mainstein.audwyn.bt.Extra.Kind.TOGGLE -> ListRow(x.label) {
                    Toggle(x.value == 1, { on -> core.monitor.setExtra(x.id, if (on) 1 else 0) })
                }
                dev.mainstein.audwyn.bt.Extra.Kind.CHOICE -> Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(x.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        x.options.forEachIndexed { k, o -> Chip(o, x.value == k) { core.monitor.setExtra(x.id, k) } }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun EqCard(core: Core, address: String, profile: DeviceProfile, onOpen: (Tab) -> Unit) {
    val p = LocalPalette.current
    val curve = core.effectiveCurve(profile)
    val state by core.store.state.collectAsState()
    val saved = remember(state.saved) { state.saved.keys.toList() }
    Card(onClick = { onOpen(Tab.EQ) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title("Equalizer")
                Sub(if (profile.eqEnabled) presetLabel(profile.preset, profile) + (profile.model?.let { " · $it" } ?: "") else "Off")
            }
            Toggle(profile.eqEnabled, { on -> core.store.updateDevice(address) { it.copy(eqEnabled = on) } })
        }
        CurveGraph(if (profile.eqEnabled) curve else dev.mainstein.audwyn.audio.EqCurve.FLAT, Modifier.fillMaxWidth().height(84.dp).padding(vertical = 8.dp))
        PresetChips(profile, compact = true, saved = saved) { ref -> core.store.updateDevice(address) { it.copy(preset = ref, eqEnabled = true) } }
        if (saved.isEmpty()) Sub("Save your own presets in Equalizer › Tools to switch here with one tap.", Modifier.padding(top = 6.dp), maxLines = 2)
    }
}

@Composable
fun PresetChips(profile: DeviceProfile, compact: Boolean = false, saved: List<String> = emptyList(), onPick: (PresetRef) -> Unit) {
    val refs = buildList {
        profile.model?.let { add(PresetRef(PresetKind.AUTOEQ, it)) }
        add(PresetRef(PresetKind.FLAT))
        BuiltinPresets.all.keys.map { PresetRef(PresetKind.BUILTIN, it) }
            .filter { !compact || it == profile.preset }.forEach { add(it) }
        add(PresetRef(PresetKind.CUSTOM))
        saved.forEach { add(PresetRef(PresetKind.SAVED, it)) }
        if (profile.preset.kind == PresetKind.SAVED && profile.preset.name !in saved) add(profile.preset)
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
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(p.soft).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) p.primary else p.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/**
 * Shown once: why the notification stays, and where to let Audwyn run in the background on phones that stop
 * background apps (common on Xiaomi, Samsung, OnePlus and others).
 */
@Composable
private fun WelcomeCard(core: Core) {
    val context = LocalContext.current
    val pm = context.getSystemService(android.os.PowerManager::class.java)
    val free = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    Card {
        Title("Before you start")
        Sub(
            "Audwyn keeps a small notification so the EQ and battery readings keep working while you use other apps." +
                if (free) "" else " Some phones stop background apps to save power: if the EQ or battery stops updating, set Audwyn's battery use to Unrestricted.",
            maxLines = 6,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!free) SecondaryButton("App battery settings") {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
                }
            }
            PrimaryButton("Got it") { core.store.update { it.copy(onboarded = true) } }
        }
    }
}

/** Red at or below the low battery level, amber up to 30%, otherwise [normal]. */
@Composable
fun levelColor(value: Int?, low: Int, normal: androidx.compose.ui.graphics.Color): androidx.compose.ui.graphics.Color {
    val p = LocalPalette.current
    return when {
        value == null -> normal
        value <= low -> p.danger
        value <= 30 -> p.warn
        else -> normal
    }
}

/**
 * The two earbuds, drawn flat: a round body with the ear tip pointing inward, the right one mirrored. An earbud
 * the headset reports as out of the ear is drawn light; when nothing is reported, both are drawn as worn.
 */
@Composable
private fun Earbuds(leftIn: Boolean?, rightIn: Boolean?) {
    val p = LocalPalette.current
    val known = leftIn != null || rightIn != null
    val leftOn = !known || leftIn == true
    val rightOn = !known || rightIn == true
    val lc by animateColorAsState(if (leftOn) p.primary else p.track, label = "l")
    val rc by animateColorAsState(if (rightOn) p.primary else p.track, label = "r")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Bud(lc, mirror = false)
            Bud(rc, mirror = true)
        }
        if (known) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (leftIn == true) "in ear" else "out", Modifier.width(58.dp), fontSize = 11.sp, color = if (leftIn == true) p.text else p.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text(if (rightIn == true) "in ear" else "out", Modifier.width(58.dp), fontSize = 11.sp, color = if (rightIn == true) p.text else p.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Bud(color: androidx.compose.ui.graphics.Color, mirror: Boolean) {
    // Ear tip: the body colour mixed toward white, so it reads as a softer silicone part.
    val tip = androidx.compose.ui.graphics.lerp(color, androidx.compose.ui.graphics.Color.White, 0.35f)
    androidx.compose.foundation.Canvas(Modifier.size(58.dp).graphicsLayer { if (mirror) scaleX = -1f }) {
        val u = size.width / 70f
        rotate(-38f, androidx.compose.ui.geometry.Offset(30 * u, 38 * u)) {
            drawRoundRect(tip, androidx.compose.ui.geometry.Offset(30 * u, 27 * u), androidx.compose.ui.geometry.Size(36 * u, 22 * u), androidx.compose.ui.geometry.CornerRadius(11 * u))
        }
        drawCircle(color, 23 * u, androidx.compose.ui.geometry.Offset(30 * u, 38 * u))
    }
}

/** One battery as a label, a bar and the percentage, red or amber when low and with a bolt while charging. */
@Composable
private fun BatteryBar(name: String, value: Int?, charging: Boolean, low: Int, label: @Composable () -> Unit) {
    val p = LocalPalette.current
    val color = levelColor(value, low, p.primary)
    val fill by androidx.compose.animation.core.animateFloatAsState((value ?: 0) / 100f, label = "bar")
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "$name " + (value?.let { "$it percent" } ?: "unknown") + if (charging) ", charging" else ""
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) { label() }
        Box(Modifier.weight(1f).padding(horizontal = 8.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.line)) {
            Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(color))
        }
        Text(value?.let { "$it%" } ?: "–", Modifier.widthIn(min = 40.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (color == p.primary) p.text else color, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        if (charging) Text("⚡", Modifier.padding(start = 2.dp), fontSize = 12.sp, color = p.warn)
    }
}

