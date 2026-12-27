package dev.mainstein.audwyn.ui


import dev.mainstein.audwyn.S
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading

import androidx.compose.foundation.layout.imePadding
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    val top = LocalToTop.current
    var seen by remember { mutableStateOf(top) }
    androidx.compose.runtime.LaunchedEffect(top) { if (top != seen) { seen = top; scroll.animateScrollTo(0) } }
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

/** Counts the taps on the tab that is already open: each one takes the screen back to its top. */
val LocalToTop = androidx.compose.runtime.compositionLocalOf { 0 }

/** What the Device screen is about. A new [key] is another screen; the same one with newer values just updates. */
private data class DeviceView(val key: String, val headset: Headset?, val wired: dev.mainstein.audwyn.audio.Target?)

@Composable
fun Header(over: String, title: String, trailing: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Sub(over, maxLines = 1)
            Text(title, Modifier.semantics { heading() }, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

fun presetLabel(ref: PresetRef, p: DeviceProfile): String = when (ref.kind) {
    PresetKind.FLAT -> S(R.string.flat)
    PresetKind.AUTOEQ -> if (ref.name == p.model) S(R.string.recommended) else ref.name
    PresetKind.BUILTIN -> Labels.of(ref.name)
    PresetKind.CUSTOM -> S(R.string.custom)
    PresetKind.SAVED -> ref.name
}

@Composable
fun DeviceScreen(core: Core, askPermissions: () -> Unit, onOpen: (Tab) -> Unit, onTool: (Tool) -> Unit = {}) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val headset by core.monitor.headset.collectAsState()
    val state by core.store.state.collectAsState()
    val permitted by core.monitor.permitted.collectAsState()
    val target by core.target.collectAsState()
    // The monitor may have been created before the permission was granted (by a widget or tile): check again.
    androidx.compose.runtime.LaunchedEffect(Unit) { core.monitor.hasPermission() }
    val view = headset.let { h ->
        val w = target?.takeIf { it.wired }
        when {
            !permitted -> DeviceView("permission", null, null)
            h != null -> DeviceView(h.address, h, null)
            w != null -> DeviceView(w.key, null, w)
            else -> DeviceView("none", null, null)
        }
    }
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    Screen {
        crash?.let { report ->
            Card {
                Title(S(R.string.audwyn_closed_unexpectedly))
                Spacer(Modifier.height(4.dp))
                Sub(S(R.string.a_crash_report_was_saved_on))
                Spacer(Modifier.height(12.dp))
                Wrap(gap = 10.dp) {
                    PrimaryButton(S(R.string.copy_report)) {
                        copyText(context, S(R.string.audwyn_crash_report), report)
                    }
                    SecondaryButton(S(R.string.dismiss)) { CrashLog.clear(context); crash = null }
                }
            }
        }
        // A headset that comes or goes changes the whole screen: the one fades into the other.
        androidx.compose.animation.AnimatedContent(view, transitionSpec = { swapMotion(260) }, contentKey = { it.key }, label = "device") { v -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val h = v.headset
        if (v.key == "permission") {
            Header(S(R.string.welcome), "Audwyn")
            Card {
                Title(S(R.string.allow_bluetooth_access))
                Spacer(Modifier.height(4.dp))
                Sub(S(R.string.needed_to_see_your_headset_its))
                Spacer(Modifier.height(12.dp))
                PrimaryButton(S(R.string.allow), onClick = askPermissions)
            }
            return@Column
        }
        if (h == null) {
            val w = v.wired
            if (w != null) {
                // Wired headphones have no battery or controls, but get their own EQ like any headset.
                val wiredProfile = state.devices[w.key] ?: DeviceProfile(name = w.name)
                Header(S(R.string.wired), Labels.of(wiredProfile, w.name))
                EqCard(core, w.key, wiredProfile, onOpen)
                NicknameCard(core, w.key, w.name, wiredProfile)
                return@Column
            }
            Header(S(R.string.not_connected), S(R.string.no_headset_2))
            if (state.devices.isNotEmpty()) Card(onClick = { onOpen(Tab.SOUND) }) {
                Title(S(R.string.saved_headsets))
                Sub(state.devices.values.joinToString(" · ") { Labels.of(it, S(R.string.headset)) }, maxLines = 2)
                Sub(S(R.string.tap_to_look_at_or_change))
            }
            Card(padding = 20.dp) {
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(96.dp).clip(androidx.compose.foundation.shape.CircleShape).background(p.soft), contentAlignment = Alignment.Center) {
                        Icon(R.drawable.ic_bt, p.primary, 44.dp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(S(R.string.connect_your_headphones), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.height(4.dp))
                Sub(S(R.string.pair_or_connect_them_in_bluetooth))
                Spacer(Modifier.height(16.dp))
                PrimaryButton(S(R.string.bluetooth_settings), Modifier.fillMaxWidth()) { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }
            }
            ListeningCard(core) { onTool(Tool.LISTENING) }
            return@Column
        }
        val profile = state.devices[h.address] ?: DeviceProfile(name = h.name)
        var codecInfo by remember { mutableStateOf(false) }
        Column {
            Expand(!state.onboarded) { WelcomeCard(core); Spacer(Modifier.height(12.dp)) }
            // "AirPods Pro" are three models: say which, unless the name already does.
            val exact = h.brand?.model?.takeIf { !h.name.contains(it, ignoreCase = true) }
            Header(listOfNotNull(S(R.string.connected), exact).joinToString(" · "), Labels.of(profile, h.name)) {
                h.codec?.let { c ->
                    Column(
                        Modifier.padding(start = 8.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = S(R.string.about_this_codec)) { codecInfo = true },
                        horizontalAlignment = Alignment.End,
                    ) { Tag(c.label); if (c.detail.isNotEmpty()) Sub(c.detail, maxLines = 1) }
                }
            }
        }
        if (codecInfo) h.codec?.let { c ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { codecInfo = false },
                confirmButton = { androidx.compose.material3.TextButton({ codecInfo = false }) { Text(S(R.string.ok)) } },
                title = { Text(c.name) },
                text = { Text(S(c.about) + if (c.detail.isNotEmpty()) "\n\n" + S(R.string.n_nnow, c.detail) else "") },
            )
        }
        val others by core.monitor.connected.collectAsState()
        if (others.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                others.forEach { (address, name) -> Chip(state.devices[address]?.let { Labels.of(it, name) } ?: name, address == h.address) { core.monitor.choose(address) } }
            }
        }
        // Cards that come and go bring their own gap, so the ones below glide instead of jumping.
        Column {
            BatteryCard(core, h)
            if (android.os.Build.VERSION.SDK_INT >= 31) AirPodsBatteryCard(core, h)
            AirPodsControlsCard(core, h)
        }
        // A speaker has no noise control.
        if (h.headphones) Column {
            NoiseCard(core, h)
            // Gone while the headset can't be reached: these would do nothing.
            val extras = h.brand?.extras?.filter { !it.detail || !state.basic }?.takeIf { it.isNotEmpty() && !h.linking && !h.lost }
            Expand(extras != null) { Spacer(Modifier.height(12.dp)); ControlsCard(core, lastOf(extras, emptyList())) }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) SpatialCard(h.address)
        NicknameCard(core, h.address, h.name, profile)
        ShareCard(core, h, profile)
        // The sound cards follow what really plays, like the EQ itself: wired headphones can take over from the headset above.
        val eqKey = target?.key ?: h.address
        val eqProfile = state.devices[eqKey] ?: DeviceProfile(name = target?.name ?: h.name)
        EqCard(core, eqKey, eqProfile, onOpen, output = target?.takeIf { it.wired }?.let { Labels.of(eqProfile, it.name) })
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.weight(1f).fillMaxHeight(), padding = 16.dp, onClick = { onOpen(Tab.SOUND) }) {
                IconBadge(R.drawable.ic_search, ToolColors.blue, 36.dp)
                Spacer(Modifier.height(12.dp))
                Sub(S(R.string.model_2))
                Text(eqProfile.model ?: S(R.string.not_matched), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 6, overflow = TextOverflow.Ellipsis)
                val unmeasured = h.appleModel?.takeIf { eqKey == h.address && it.measured == null && eqProfile.model != null && !eqProfile.model.contains(it.title) }
                if (unmeasured != null) Sub(S(R.string.apple_not_measured, unmeasured.title), Modifier.padding(top = 4.dp))
            }
            Card(Modifier.weight(1f).fillMaxHeight(), padding = 16.dp, onClick = { onTool(Tool.HEARING) }) {
                IconBadge(R.drawable.ic_ear, ToolColors.blue, 36.dp)
                Spacer(Modifier.height(12.dp))
                Sub(S(R.string.hearing_test))
                Text(
                    when { !(eqProfile.hearing ?: state.hearing).isValid -> S(R.string.not_taken); eqProfile.hearingCorrection -> S(R.string.applied); else -> S(R.string.off) },
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text,
                )
            }
        }
        ListeningCard(core) { onTool(Tool.LISTENING) }
        } }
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
        androidx.compose.animation.AnimatedContent(b?.takeIf { it.left != null || it.right != null || it.case != null }, transitionSpec = { swapMotion(220) }, contentKey = { it != null }, label = "battery") { b -> if (b != null) {
            // An unconfirmed wear sensor is shown only in Headset details, never as "in ear" here.
            val leftIn = b.leftInEar.takeIf { b.wearTrusted }
            val rightIn = b.rightInEar.takeIf { b.wearTrusted }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                BatteryRing(S(R.string.left), b.left, b.leftCharging, low, leftIn, Modifier.weight(1f)) { c -> EarBadge("L", c) }
                BatteryRing(S(R.string.right), b.right, b.rightCharging, low, rightIn, Modifier.weight(1f)) { c -> EarBadge("R", c) }
                if (b.case != null || b.caseCharging) BatteryRing(S(R.string.case_label), b.case, b.caseCharging, low, null, Modifier.weight(1f)) { c -> Icon(R.drawable.ic_case, c, 24.dp) }
            }
        } else {
            val level = h.brand?.single ?: h.battery
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ring(level, levelColor(level, low, p.primary)) { Icon(R.drawable.ic_device, p.text, 22.dp) }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(level?.let { "$it%" } ?: "–", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.text)
                    // Known, only not heard right now.
                    val quiet = h.lost || b?.protocol == dev.mainstein.audwyn.bt.AirPodsParser.PROTOCOL
                    Sub(if (level == null && !quiet) S(R.string.this_headset_doesn_t_report_its) else S(R.string.battery))
                }
            }
        } }
        // Ticks once a minute so the 24-hour chart and time left move even when the headset sends nothing new.
        val now by produceState(System.currentTimeMillis() / 1000) {
            while (true) { kotlinx.coroutines.delay(60_000); value = System.currentTimeMillis() / 1000 }
        }
        val recent = samples.filter { now - it.t <= 24 * 3600 }
        // In the first half hour there is nothing to see but an empty box with a line at its edge.
        if (recent.size >= 2 && now - recent.first().t >= 1800) {
            Spacer(Modifier.height(14.dp))
            Wrap(Modifier.fillMaxWidth(), gap = 0.dp, apart = true) {
                Text(S(R.string.last_hours), fontSize = 12.sp, color = p.muted, modifier = Modifier.padding(end = 8.dp))
                dev.mainstein.audwyn.data.BatteryMath.minutesLeft(samples, now)?.let { m ->
                    Text(S(R.string.about_left, formatDuration(m)), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                }
            }
            Spacer(Modifier.height(6.dp))
            BatteryGraph(recent, now, Modifier.fillMaxWidth().height(56.dp))
        }
    }
}

internal fun formatDuration(minutes: Int): String = when {
    minutes < 60 -> S(R.string.minutes_short, minutes)
    minutes < 600 -> S(R.string.hours_minutes_short, minutes / 60, minutes % 60)
    else -> S(R.string.hours_short, minutes / 60)
}

/** Battery level over the last day, as steps (the level holds until the next reading). Gaps over an hour stay empty. */
@Composable
internal fun BatteryGraph(samples: List<dev.mainstein.audwyn.data.BatterySample>, now: Long, modifier: Modifier, hours: Int = 24) {
    val p = LocalPalette.current
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val span = hours * 3600L
        val from = now - span
        fun x(t: Long) = ((t - from).toFloat() / span * w).coerceIn(0f, w)
        fun y(l: Int) = h - l / 100f * h
        drawLine(p.line, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(w, h), 1.dp.toPx())
        val stroke = 2.dp.toPx()
        for (i in samples.indices) {
            val a = samples[i]
            val end = samples.getOrNull(i + 1)?.t ?: now
            if (end - a.t > 3600 || end < from) continue
            val x0 = x(a.t)
            val x1 = x(end)
            drawRect(p.accent.copy(alpha = 0.16f), androidx.compose.ui.geometry.Offset(x0, y(a.level)), androidx.compose.ui.geometry.Size((x1 - x0).coerceAtLeast(1f), h - y(a.level)))
            drawLine(p.primary, androidx.compose.ui.geometry.Offset(x0, y(a.level)), androidx.compose.ui.geometry.Offset(x1, y(a.level)), stroke)
            samples.getOrNull(i + 1)?.let { n -> if (n.t - a.t <= 3600) drawLine(p.primary, androidx.compose.ui.geometry.Offset(x1, y(a.level)), androidx.compose.ui.geometry.Offset(x1, y(n.level)), stroke) }
        }
    }
}


/** Offers another try when the headset's controls were lost, never answered or belong to another app right now. */
@Composable
internal fun RetryRow(core: Core, h: Headset) {
    if (!h.canRetry) return
    val context = LocalContext.current
    // Most likely the maker's app has them, and only its owner can stop it.
    val app = remember(h.model, h.services, h.busy) { if (h.busy) dev.mainstein.audwyn.bt.MakerApps.installed(context, h) else null }
    if (app != null) {
        Sub(S(R.string.controls_busy_app, app.name), Modifier.padding(top = 8.dp))
        Wrap(Modifier.padding(top = 8.dp)) {
            Chip(S(R.string.retry), false) { core.monitor.reconnect() }
            Chip(S(R.string.app_info), false) { openAppSettings(context, app.pkg) }
        }
    } else Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Sub(S(if (h.busy) R.string.controls_busy else R.string.controls_not_connected), Modifier.weight(1f).padding(end = 8.dp))
        Chip(S(R.string.retry), false) { core.monitor.reconnect() }
    }
}

/** The user's own name for a headset, with the Bluetooth name kept in sight. */
@Composable
private fun NicknameCard(core: Core, address: String, hardware: String, profile: DeviceProfile) {
    var editing by androidx.compose.runtime.saveable.rememberSaveable(address) { mutableStateOf(false) }
    Card(padding = 0.dp) {
        ListRow(S(R.string.nickname), if (profile.nickname.isBlank()) S(R.string.nickname_none) else S(R.string.nickname_original, Labels.of(hardware))) {
            Chip(S(R.string.edit), false) { editing = true }
        }
    }
    if (editing) NicknameDialog(core, address, profile.nickname, Labels.of(hardware)) { editing = false }
}

@Composable
internal fun NicknameDialog(core: Core, address: String, current: String, hardware: String, onDone: () -> Unit) {
    var text by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(current) }
    fun save(name: String) { core.store.updateDevice(address) { it.copy(nickname = DeviceProfile.cleanNickname(name)) }; onDone() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        title = { Text(S(R.string.nickname)) },
        text = {
            NicknameForm(text, { text = it }, hardware) { save(text) }
        },
        confirmButton = { androidx.compose.material3.TextButton({ save(text) }) { Text(S(R.string.save)) } },
        dismissButton = {
            if (current.isNotBlank()) androidx.compose.material3.TextButton({ save("") }) { Text(S(R.string.clear)) }
            else androidx.compose.material3.TextButton(onDone) { Text(S(R.string.cancel)) }
        },
    )
}

@Composable
internal fun NicknameForm(text: String, onText: (String) -> Unit, hardware: String, onSave: () -> Unit) = Column {
    androidx.compose.material3.OutlinedTextField(
        text, { onText(it.take(dev.mainstein.audwyn.data.AppState.MAX_NAME)) }, Modifier.fillMaxWidth(), singleLine = true,
        placeholder = { Text(hardware) },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onSave() }),
    )
    Sub(S(R.string.nickname_text), Modifier.padding(top = 8.dp))
}

/** Only for AirPods and Beats: offers the optional permission their battery levels need. Nobody else is ever asked for it. */
@androidx.annotation.RequiresApi(31)
@Composable
private fun AirPodsBatteryCard(core: Core, h: Headset) {
    val allowed by core.monitor.scanPermitted.collectAsState()
    var asked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        asked = true
        core.monitor.updateScan()
    }
    val offer = !allowed && h.headphones && h.link != dev.mainstein.audwyn.bt.HeadsetMonitor.HELD && h.apple &&
        // Where their controls answer, or may do so any moment, there is no need for it.
        !(h.linking || h.brand?.protocol == dev.mainstein.audwyn.bt.AirPodsControl.NAME && !h.lost)
    Expand(offer) { Spacer(Modifier.height(12.dp)); Card {
        Title(S(R.string.airpods_battery))
        Spacer(Modifier.height(4.dp))
        Sub(S(R.string.airpods_battery_text))
        Spacer(Modifier.height(12.dp))
        // After a refusal Android may not ask again: the app's settings page always works.
        if (asked) SecondaryButton(S(R.string.app_settings)) { openAppSettings(context) }
        else SecondaryButton(S(R.string.allow)) { ask.launch(android.Manifest.permission.BLUETOOTH_SCAN) }
    } }
}

/** Says where the phone keeps the controls of AirPods and Beats closed. */
@Composable
private fun AirPodsControlsCard(core: Core, h: Headset) {
    val tried = h.link == dev.mainstein.audwyn.bt.HeadsetMonitor.APPLE_REFUSED
    Expand(h.apple && h.appleShut) { Spacer(Modifier.height(12.dp)); Card {
        Title(S(R.string.apple_controls))
        Spacer(Modifier.height(4.dp))
        Sub(S(lastOf((if (tried) R.string.apple_controls_refused else R.string.apple_controls_text).takeIf { h.appleShut }, R.string.apple_controls_text)))
        Spacer(Modifier.height(12.dp))
        SecondaryButton(S(if (tried) R.string.retry else R.string.apple_try)) { core.monitor.tryApple() }
    } }
}

@Composable
private fun NoiseCard(core: Core, h: Headset) {
    val modes = h.brand?.noiseModes.orEmpty()
    Card {
        Title(S(R.string.tile_noise))
        Spacer(Modifier.height(12.dp))
        val b = h.brand
        androidx.compose.animation.AnimatedContent(modes, transitionSpec = { swapMotion(220) }, contentKey = { it.isEmpty() }, label = "noise") { modes -> if (modes.isEmpty()) {
            // Sharing lets go of the controls while Audwyn is away; back on screen it connects at once.
            val connecting = h.linking || h.link == dev.mainstein.audwyn.bt.HeadsetMonitor.HELD
            val plain = h.appleModel?.takeIf { it.noise == false }
            // While another app has the controls, the line below says so.
            if (!h.busy) Sub(
                when {
                    plain != null -> S(R.string.apple_no_noise, plain.title)
                    b != null && b.protocol != dev.mainstein.audwyn.bt.AirPodsParser.PROTOCOL -> S(R.string.the_headset_hasn_t_reported_noise)
                    connecting -> S(R.string.connecting_controls)
                    h.apple -> S(R.string.apple_noise_needs)
                    else -> S(R.string.not_available_for_this_model_yet)
                },
            )
        } else Column {
            val all = NoiseMode.entries.filter { it in modes }.map { Segment(noiseLabel(it), noiseIcon(it), it) }
            val settable = b?.noiseSettable != false
            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            Segmented(all, b?.noise, enabled = h.switchable != null) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                core.monitor.setNoise(it as NoiseMode)
            }
            if (!settable && !h.busy) {
                Spacer(Modifier.height(8.dp))
                Sub(S(R.string.shown_from_the_headset_switch_it))
            }
            // Why a tap wouldn't switch it, or didn't.
            val why = when {
                h.linking -> R.string.connecting_controls
                b?.noiseKept == true -> R.string.noise_kept
                else -> null
            }
            Expand(why != null) {
                Spacer(Modifier.height(8.dp))
                Sub(S(lastOf(why, R.string.noise_kept)))
            }
        } }
        RetryRow(core, h)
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
            S(R.string.spatial_audio),
            when {
                !available -> S(R.string.not_offered_for_this_headset_by)
                enabled && tracker -> S(R.string.on_with_head_tracking_available_change)
                enabled -> S(R.string.on_change_it_in_the_headset)
                else -> S(R.string.off_turn_it_on_in_the)
            },
            onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
        ) {
            InfoButton(S(R.string.spatial_audio), S(R.string.spatial_audio_explained))
            Icon(R.drawable.ic_chevron, LocalPalette.current.muted, 18.dp)
        }
    }
}

/**
 * The maker's app and the earbud settings built into some phones can't reach the headset's controls while Audwyn holds
 * the link. With sharing on, Audwyn opens the link only while it's on screen. Every headset with such controls has the
 * switch.
 */
@Composable
private fun ShareCard(core: Core, h: Headset, profile: DeviceProfile) {
    val context = LocalContext.current
    val shared = remember(h.model, h.services, profile.shareLink) { core.shares(h, profile) }
    val app = remember(h.model, h.services) { dev.mainstein.audwyn.bt.MakerApps.installed(context, h) }
    // There is no app of Apple's for AirPods here to share them with.
    val controls = !h.airPods && (h.busy || h.brand != null && h.brand.protocol != dev.mainstein.audwyn.bt.AirPodsParser.PROTOCOL)
    Expand(h.headphones && (shared || app != null || controls)) {
        Card(padding = 0.dp) {
            ListRow(
                S(R.string.share_with_the_headsets_own_app),
                when {
                    shared && profile.shareLink == null -> S(R.string.share_auto_hint)
                    shared -> S(R.string.share_on_hint)
                    app != null -> S(R.string.maker_app_found, app.name)
                    else -> S(R.string.share_off_hint)
                },
            ) {
                InfoButton(S(R.string.share_with_the_headsets_own_app), S(R.string.share_explained))
                Toggle(shared, { on -> core.store.updateDevice(h.address) { it.copy(shareLink = on) } })
            }
        }
    }
}

@Composable
private fun ControlsCard(core: Core, extras: List<dev.mainstein.audwyn.bt.Extra>) {
    val p = LocalPalette.current
    val (rare, daily) = extras.partition { it.detail }
    // What is set once and then left alone waits behind a row of its own, unless there is hardly anything to hide or to show.
    val folds = daily.isNotEmpty() && rare.size > 2
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Card(padding = 0.dp) {
        Title(S(R.string.headset_controls), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
        (if (folds) daily else extras).forEachIndexed { i, x ->
            if (i > 0) androidx.compose.material3.HorizontalDivider(color = p.line)
            ExtraRow(core, x)
        }
        if (folds) {
            androidx.compose.material3.HorizontalDivider(color = p.line)
            FoldRow(S(R.string.more_settings), open) { open = it }
            Expand(open) { rare.forEach { x -> androidx.compose.material3.HorizontalDivider(color = p.line); ExtraRow(core, x) } }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** One setting the headset offers: a switch, or its choices side by side. */
@Composable
private fun ExtraRow(core: Core, x: dev.mainstein.audwyn.bt.Extra) = when (x.kind) {
    dev.mainstein.audwyn.bt.Extra.Kind.TOGGLE -> ListRow(Labels.of(x.label), Labels.hint(x.label)) {
        Toggle(x.value == 1, { on -> core.monitor.setExtra(x.id, if (on) 1 else 0) })
    }
    dev.mainstein.audwyn.bt.Extra.Kind.CHOICE, dev.mainstein.audwyn.bt.Extra.Kind.SEVERAL -> Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(Labels.of(x.label), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = LocalPalette.current.text)
        val several = x.kind == dev.mainstein.audwyn.bt.Extra.Kind.SEVERAL
        // A second tap can come before the headset took the first: it counts from what was just picked.
        var picked by remember(x.value) { mutableStateOf(x.value ?: 0) }
        if (several) Sub(S(R.string.pick_at_least_two))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!several) x.options.forEachIndexed { k, o -> Chip(Labels.of(o), x.value == k) { core.monitor.setExtra(x.id, k) } }
            else x.options.forEachIndexed { k, o ->
                Chip(Labels.of(o), picked shr k and 1 == 1, several = true) {
                    val next = picked xor (1 shl k)
                    if (Integer.bitCount(next) >= dev.mainstein.audwyn.bt.Extra.FEWEST) { picked = next; core.monitor.setExtra(x.id, next) }
                }
            }
        }
    }
}

/** The EQ of one output. [output] names it when it isn't the headset the screen is about. */
@Composable
private fun EqCard(core: Core, address: String, profile: DeviceProfile, onOpen: (Tab) -> Unit, output: String? = null) {
    val p = LocalPalette.current
    val curve = core.effectiveCurve(profile)
    val state by core.store.state.collectAsState()
    val saved = remember(state.saved) { state.saved.keys.toList() }
    Card(onClick = { onOpen(Tab.SOUND) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Title(S(R.string.tile_eq))
                val preset = if (profile.eqEnabled) presetLabel(profile.preset, profile) + (profile.model?.let { " · $it" } ?: "") else S(R.string.off)
                Sub(listOfNotNull(output, preset).joinToString(" · "), maxLines = 2)
            }
            Toggle(profile.eqEnabled, { on -> core.store.updateDevice(address) { it.copy(eqEnabled = on) } }, label = S(R.string.tile_eq))
        }
        CurveGraph(if (profile.eqEnabled) curve else dev.mainstein.audwyn.audio.EqCurve.FLAT, Modifier.fillMaxWidth().height(84.dp).padding(vertical = 8.dp))
        PresetChips(profile, compact = true, saved = saved) { ref -> core.store.updateDevice(address) { it.copy(preset = ref, eqEnabled = true) } }
        if (saved.isEmpty()) Sub(S(R.string.save_your_own_presets_in_equalizer), Modifier.padding(top = 6.dp))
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
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: androidx.compose.ui.graphics.Color = LocalPalette.current.primary, onClick: () -> Unit) {
    val p = LocalPalette.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        modifier.pressScale(press, enabled).clip(RoundedCornerShape(16.dp)).background(if (enabled) color else p.track)
            .clickable(press, androidx.compose.foundation.LocalIndication.current, enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = p.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        modifier.pressScale(press, enabled).clip(RoundedCornerShape(16.dp)).background(p.soft).clickable(press, androidx.compose.foundation.LocalIndication.current, enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) p.primary else p.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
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
        Title(S(R.string.before_you_start))
        Sub(
            S(R.string.audwyn_keeps_a_small_notification_so) +
                if (free) "" else " " + S(R.string.some_phones_stop_background_apps_to),
        )
        Spacer(Modifier.height(10.dp))
        Wrap {
            if (!free) SecondaryButton(S(R.string.app_battery_settings)) {
                openAppSettings(context)
            }
            PrimaryButton(S(R.string.got_it)) { core.store.update { it.copy(onboarded = true) } }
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

/** The ear's letter in a circle, as printed on earbuds. Sized in dp, so large system fonts can't push it out of the ring. */
@Composable
private fun EarBadge(letter: String, color: androidx.compose.ui.graphics.Color) {
    val size = with(androidx.compose.ui.platform.LocalDensity.current) { 10.5.dp.toSp() }
    Box(Modifier.size(20.dp).border(1.6.dp, color, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
        Text(letter, color = color, fontSize = size, lineHeight = size, fontWeight = FontWeight.ExtraBold)
    }
}

/**
 * One battery as a ring with the percentage inside, its name below and, when the headset reports it reliably,
 * whether that earbud is in the ear. Red or amber when low, with a bolt while charging.
 */
@Composable
private fun BatteryRing(name: String, value: Int?, charging: Boolean, low: Int, inEar: Boolean?, modifier: Modifier = Modifier, icon: @Composable (androidx.compose.ui.graphics.Color) -> Unit) {
    val p = LocalPalette.current
    val color = levelColor(value, low, p.primary)
    val fill = grow((value ?: 0) / 100f)
    val faded = inEar == false
    val arc by animateColorAsState(if (faded) androidx.compose.ui.graphics.lerp(color, p.track, 0.55f) else color, label = "arc")
    Column(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(
                name,
                value?.let { S(R.string.n_1_percent, it) } ?: S(R.string.unknown),
                S(R.string.charging).takeIf { charging },
                when (inEar) { true -> S(R.string.in_ear_2); false -> S(R.string.wear_out); null -> null },
            ).joinToString(", ")
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.size(84.dp)) {
                val w = 8.dp.toPx()
                val inset = w / 2
                val sz = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                val at = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(p.line, 0f, 360f, false, at, sz, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                if (value != null) drawArc(arc, -90f, 360f * fill.value.coerceIn(0f, 1f), false, at, sz, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value?.let { "$it%" } ?: "–", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (color == p.primary) (if (faded) p.muted else p.text) else color)
                if (charging) Text("⚡", fontSize = 12.sp, color = p.warn)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) { icon(if (faded) p.track else p.text) }
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (inEar != null) Text(if (inEar) S(R.string.in_ear_2) else S(R.string.wear_out), fontSize = 11.sp, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}



/** Today's and this week's listening, when the user has turned listening time on. */
@Composable
private fun ListeningCard(core: Core, onClick: () -> Unit) {
    val state by core.store.state.collectAsState()
    if (!state.listeningTime) return
    val p = LocalPalette.current
    val all by core.listening.days.collectAsState()
    val today = dev.mainstein.audwyn.data.ListeningMath.dayOf(System.currentTimeMillis())
    val week = dev.mainstein.audwyn.data.ListeningMath.window(all, today, 7)
    Card(padding = 16.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(R.drawable.ic_clock, p.primary, 36.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Title(S(R.string.listening_time))
                Sub(S(R.string.today_and_week, listenDuration(week.last().total), listenDuration(week.sumOf { it.total })))
            }
            Icon(R.drawable.ic_chevron, p.muted, 18.dp)
        }
        Spacer(Modifier.height(12.dp))
        DayBars(week.map { it.total }, week.map { it.day }, p.primary, p.muted, today, Modifier.fillMaxWidth().height(70.dp))
    }
}
