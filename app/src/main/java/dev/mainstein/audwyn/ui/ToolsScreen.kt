package dev.mainstein.audwyn.ui

import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.data.BatteryMath
import dev.mainstein.audwyn.data.ListeningMath

/** The tools a tile or row opens. */
enum class Tool { LISTENING, SLEEP, HEARING, SOUND_CHECK, MIC, BATTERY, FIND, REPORT, BACKUP }

@Composable
fun ToolsScreen(core: Core, open: Tool?, onOpen: (Tool?) -> Unit) {
    val back = { onOpen(null) }
    // The tools keep their place in the list while one of them is open.
    val kept = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    PageHost(open, back, "tool") { t ->
        when (t) {
            Tool.LISTENING -> ListeningPage(core, back)
            Tool.SLEEP -> SleepPage(core, back)
            Tool.HEARING -> HearingTestPage(core, back)
            Tool.SOUND_CHECK -> SubPage(S(R.string.sound_check), back, R.drawable.ic_speaker, ToolColors.sky, S(R.string.channels_phase_and_sweep)) { SoundCheckCard(core) }
            Tool.MIC -> SubPage(S(R.string.microphone_test), back, R.drawable.ic_mic, ToolColors.indigo, S(R.string.record_and_listen_back)) {
                val headset by core.monitor.headset.collectAsState()
                MicTestCard(headset != null)
            }
            Tool.BATTERY -> BatteryHistoryPage(core, back)
            Tool.FIND -> FindPage(core, back)
            Tool.REPORT -> SubPage(S(R.string.headset_report), back, R.drawable.ic_doc, ToolColors.sky, S(R.string.for_adding_support_for_your_model)) { HeadsetReportCard(core) }
            Tool.BACKUP -> SubPage(S(R.string.backup_restore), back, R.drawable.ic_download, ToolColors.steel, S(R.string.all_settings_in_one_file)) { BackupCard(core) }
            null -> kept.SaveableStateProvider("tools") { ToolsHome(core, onOpen) }
        }
    }
}

@Composable
private fun ToolsHome(core: Core, onOpen: (Tool?) -> Unit) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    val headset by core.monitor.headset.collectAsState()
    val target by core.target.collectAsState()
    Screen {
        Header(S(R.string.app_name), S(R.string.tools))
        ListeningHero(core) { onOpen(Tool.LISTENING) }
        SleepCard(core) { onOpen(Tool.SLEEP) }

        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val own = target?.let { state.devices[it.key]?.hearing }?.takeIf { it.isValid }
            val hp = own ?: state.hearing
            val applied = target?.let { state.devices[it.key]?.hearingCorrection } == true
            ToolTile(R.drawable.ic_ear, ToolColors.blue, S(R.string.hearing_test), S(R.string.left_and_right_ear),
                badge = if (!hp.isValid) S(R.string.not_taken) else if (applied) S(R.string.applied) else null, onClick = { onOpen(Tool.HEARING) }) {
                if (hp.isValid) ThresholdGraph(hp, Modifier.fillMaxWidth().height(40.dp), dots = false)
                else MiniLines(ToolColors.blue)
            }
            if (!state.basic) ToolTile(R.drawable.ic_speaker, ToolColors.sky, S(R.string.sound_check), S(R.string.channels_phase_and_sweep), onClick = { onOpen(Tool.SOUND_CHECK) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("L", fontWeight = FontWeight.ExtraBold, color = ToolColors.sky, fontSize = 14.sp)
                    Box(Modifier.padding(horizontal = 8.dp).weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp))
                        .background(Brush.horizontalGradient(listOf(ToolColors.sky, ToolColors.sky.copy(alpha = 0.25f), ToolColors.sky))))
                    Text("R", fontWeight = FontWeight.ExtraBold, color = ToolColors.sky, fontSize = 14.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ToolTile(R.drawable.ic_mic, ToolColors.indigo, S(R.string.microphone_test), S(R.string.record_and_listen_back), onClick = { onOpen(Tool.MIC) }) {
                Waveform(ToolColors.indigo)
            }
            val history by core.batteryHistory.all.collectAsState()
            val samples = (headset?.address ?: history.maxByOrNull { it.value.lastOrNull()?.t ?: 0 }?.key)?.let { history[it] }.orEmpty()
            val now by produceState(System.currentTimeMillis() / 1000) {
                while (true) { kotlinx.coroutines.delay(60_000); value = System.currentTimeMillis() / 1000 }
            }
            ToolTile(R.drawable.ic_battery, ToolColors.steel, S(R.string.battery_history), S(R.string.last_48_hours),
                badge = BatteryMath.minutesLeft(samples, now)?.let { formatDuration(it) }, onClick = { onOpen(Tool.BATTERY) }) {
                Sparkline(samples.map { it.t to it.level }, ToolColors.steel)
            }
        }

        SectionLabel(S(R.string.headset))
        Card(padding = 0.dp) {
            val canFind = headset?.brand?.extras?.any { it.id == dev.mainstein.audwyn.bt.SamsungBuds.X_FIND } == true
            if (canFind) {
                ToolRow(R.drawable.ic_pin, ToolColors.blue, S(R.string.find_earbuds), S(R.string.ring_them_to_find_them)) { onOpen(Tool.FIND) }
                HorizontalDivider(color = p.line)
            }
            if (!state.basic) {
                ToolRow(R.drawable.ic_doc, ToolColors.sky, S(R.string.headset_report), S(R.string.for_adding_support_for_your_model)) { onOpen(Tool.REPORT) }
                HorizontalDivider(color = p.line)
            }
            ToolRow(R.drawable.ic_download, ToolColors.steel, S(R.string.backup_restore), S(R.string.all_settings_in_one_file)) { onOpen(Tool.BACKUP) }
        }
    }
}

/** The clock time the running timer ends at. */
@Composable
private fun endTime(core: Core): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    return android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(core.sleepTimer.endsAtWallMs))
}

/** The sleep timer on the Tools screen: a way in, or the time left while it runs. */
@Composable
private fun SleepCard(core: Core, onClick: () -> Unit) {
    val p = LocalPalette.current
    val left by core.sleepTimer.remainingSec.collectAsState()
    Card(padding = 0.dp, onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(R.drawable.ic_moon, ToolColors.indigo, 38.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(S(R.string.sleep_timer), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                Sub(left?.let { S(R.string.sleep_ends, endTime(core)) } ?: S(R.string.sleep_card_text))
            }
            left?.let {
                Text(
                    S(R.string.minutes_short, (it + 59) / 60), Modifier.clip(RoundedCornerShape(9.dp)).background(p.primary).padding(horizontal = 9.dp, vertical = 4.dp),
                    color = p.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = tabular(),
                )
                Spacer(Modifier.width(8.dp))
            }
            Icon(R.drawable.ic_chevron, p.muted, 18.dp)
        }
        Expand(left != null) {
            val part = lastOf(left, 0).toFloat() / core.sleepTimer.totalSec.coerceAtLeast(1)
            Box(Modifier.fillMaxWidth().height(3.dp).background(p.line)) {
                Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(p.primary))
            }
        }
    }
}

@Composable
private fun SleepPage(core: Core, onBack: () -> Unit) {
    val timer = core.sleepTimer
    val left by timer.remainingSec.collectAsState()
    SubPage(S(R.string.sleep_timer), onBack, R.drawable.ic_moon, ToolColors.indigo, S(R.string.sleep_card_text)) {
        Card {
            androidx.compose.animation.AnimatedContent(left != null, transitionSpec = { swapMotion(200) }, label = "sleep") { running ->
                if (running) SleepRunning(core, lastOf(left, 0)) else SleepChoice { timer.start(it) }
            }
        }
        NoteCard(R.drawable.ic_info, ToolColors.indigo, S(R.string.sleep_note_title), S(R.string.sleep_note))
    }
}

/** The time to play for, on two wheels like a clock app's timer. The usual times roll them there with one tap. */
@Composable
private fun SleepChoice(onStart: (Int) -> Unit) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val p = LocalPalette.current
    val hours = rememberWheel(SLEEP_HOURS, 0)
    val minutes = rememberWheel(60, 30, endless = true)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val chosen by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { hours.value * 60 + minutes.value } }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // The band the chosen row rests on.
        Box(Modifier.fillMaxWidth().height(WHEEL_ROW).clip(RoundedCornerShape(13.dp)).background(p.soft))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Wheel(hours, S(R.string.pick_hours), S(if (hours.value == 1) R.string.unit_hour else R.string.unit_hours), Modifier.width(64.dp))
            Box {
                // One hour or two, the minutes stay where they are.
                WheelUnit(S(R.string.unit_hours), hours.value != 1)
                WheelUnit(S(R.string.unit_hour), hours.value == 1)
            }
            Spacer(Modifier.width(18.dp))
            Wheel(minutes, S(R.string.pick_minutes), S(R.string.unit_minutes), Modifier.width(64.dp))
            WheelUnit(S(R.string.unit_minutes))
        }
    }
    Spacer(Modifier.height(8.dp))
    val now by produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(60_000 - System.currentTimeMillis() % 60_000); value = System.currentTimeMillis() } }
    val context = androidx.compose.ui.platform.LocalContext.current
    Text(
        S(R.string.sleep_ends, android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(now + chosen * 60_000L))),
        fontSize = 13.sp, color = if (chosen > 0) p.muted else Color.Transparent, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = tabular(),
    )
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SLEEP_TIMES.forEach { m ->
            PillButton(m.toString(), Modifier.weight(1f).semantics { contentDescription = S(R.string.minutes_short, m) }, selected = chosen == m, height = 40.dp) {
                scope.launch { hours.roll(m / 60) }
                scope.launch { minutes.roll(m % 60) }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    PrimaryButton(S(R.string.start), Modifier.fillMaxWidth(), enabled = chosen > 0) { onStart(chosen) }
}

/** Up to 3 hours and 59 minutes, just below the timer's own limit. */
private const val SLEEP_HOURS = 4
private val SLEEP_TIMES = listOf(15, 30, 45, 60, 90)

@Composable
private fun WheelUnit(text: String, shown: Boolean = true) = Text(text, if (shown) Modifier else Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {}, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = LocalPalette.current.text)

@Composable
private fun SleepRunning(core: Core, now: Int) = Column {
    val p = LocalPalette.current
    val timer = core.sleepTimer
    val fading by timer.fading.collectAsState()
    // A tick a second, drawn as one steady movement.
    val part = androidx.compose.animation.core.animateFloatAsState(
        (now.toFloat() / timer.totalSec.coerceAtLeast(1)).coerceIn(0f, 1f), androidx.compose.animation.core.tween(850, easing = androidx.compose.animation.core.LinearEasing), label = "countdown",
    )
    val glow = if (fading) pulse(0.45f, 600) else null
    val ends = lastOf(timer.endsAtWallMs.takeIf { it != 0L }?.let { endTime(core) }, "")
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
        // The same colour at both ends of the sweep, so the ring has no seam at the top.
        val stroke = Brush.sweepGradient(listOf(p.primary, p.accent, p.primary))
        Canvas(Modifier.size(232.dp)) {
            val w = 11.dp.toPx()
            val area = Size(size.width - w, size.height - w)
            drawArc(p.line, 0f, 360f, false, Offset(w / 2, w / 2), area, style = Stroke(w))
            rotate(-90f) { drawArc(stroke, 0f, 360f * part.value, false, Offset(w / 2, w / 2), area, alpha = glow?.value ?: 1f, style = Stroke(w, cap = StrokeCap.Round)) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val time = if (now >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, now / 3600, now / 60 % 60, now % 60) else "%d:%02d".format(java.util.Locale.ROOT, now / 60, now % 60)
            Text(time, fontSize = if (now >= 3600) 38.sp else 46.sp, fontWeight = FontWeight.ExtraBold, color = p.text, style = tabular())
            Sub(if (fading) S(R.string.sleep_fading) else S(R.string.sleep_ends, ends), Modifier.graphicsLayer { alpha = glow?.value ?: 1f })
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(S(R.string.sleep_add, 10), Modifier.weight(1f)) { timer.add(10) }
        PrimaryButton(S(R.string.cancel), Modifier.weight(1f)) { timer.cancel() }
    }
}

/** The navy card at the top: this week's listening, or how to turn it on. */
@Composable
private fun ListeningHero(core: Core, onClick: () -> Unit) {
    val state by core.store.state.collectAsState()
    val days by core.listening.days.collectAsState()
    val p = LocalPalette.current
    val today = ListeningMath.dayOf(System.currentTimeMillis())
    val week = ListeningMath.window(days, today, 7)
    val total = week.sumOf { it.total }
    val top = ListeningMath.byApp(week).firstOrNull()?.first
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.pressScale(press).fillMaxWidth().clip(RoundedCornerShape(24.dp))
            // Navy, or grey on OLED: the dark theme's primary is a light blue that white text can't sit on.
            .background(Brush.linearGradient(p.hero))
            .clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick).padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(R.drawable.ic_clock, Color.White, 20.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text(S(R.string.listening_time), Modifier.weight(1f), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        if (!state.listeningTime) {
            Spacer(Modifier.height(14.dp))
            Text(S(R.string.see_how_long_you_listen), color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp, maxLines = 3)
            Spacer(Modifier.height(14.dp))
            Text(
                S(R.string.turn_on), Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(horizontal = 16.dp, vertical = 9.dp),
                color = p.hero.first(), fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
            return@Column
        }
        Spacer(Modifier.height(12.dp))
        Text(listenDuration(total), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            S(R.string.this_week) + (top?.let { " · " + S(R.string.most_played, appLabel(it)) } ?: ""),
            color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(14.dp))
        DayBars(week.map { it.total }, week.map { it.day }, Color.White, Color.White.copy(alpha = 0.75f), today, Modifier.fillMaxWidth().height(86.dp), highlight = p.heroBar)
    }
}

/** A white tile with a coloured icon, a small live picture and a title. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ToolTile(
    icon: Int, tint: Color, title: String, subtitle: String, badge: String? = null, onClick: () -> Unit,
    picture: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.weight(1f).fillMaxHeight().pressScale(press).heightIn(min = 168.dp).clip(RoundedCornerShape(22.dp)).background(p.surface)
            .clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, tint)
            // Never taller than the icon beside it, so that the tile's height doesn't depend on it.
            if (badge != null) Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.heightIn(min = 30.dp).clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
                    Text(
                        badge, color = tint, fontWeight = FontWeight.Bold, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 7.5.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) { picture() }
        Column {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Sub(subtitle)
        }
    }
}

@Composable
private fun ToolRow(icon: Int, tint: Color, title: String, subtitle: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, tint, 38.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Sub(subtitle)
        }
        Icon(R.drawable.ic_chevron, p.muted, 18.dp)
    }
}

/** Two gently falling lines, standing in for a hearing result not taken yet. */
@Composable
private fun MiniLines(color: Color) = Canvas(Modifier.fillMaxWidth().height(40.dp)) {
    listOf(0f to color.copy(alpha = 0.35f), 5f to color.copy(alpha = 0.2f)).forEach { (dy, c) ->
        val path = Path().apply {
            moveTo(0f, size.height * 0.3f + dy)
            cubicTo(size.width * 0.4f, size.height * 0.25f + dy, size.width * 0.6f, size.height * 0.45f + dy, size.width, size.height * 0.8f + dy)
        }
        drawPath(path, c, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun Waveform(color: Color) {
    val heights = listOf(6, 12, 20, 28, 16, 10, 24, 30, 18, 8, 14, 26, 20, 10, 6, 12, 22, 14, 8, 4)
    Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        val step = size.width / heights.size
        val w = step * 0.55f
        heights.forEachIndexed { i, h ->
            val bh = h / 30f * size.height
            drawRoundRect(color.copy(alpha = 0.75f), Offset(i * step, (size.height - bh) / 2), Size(w, bh), CornerRadius(w / 2))
        }
    }
}

/** A thin line of battery levels over the last two days. */
@Composable
private fun Sparkline(points: List<Pair<Long, Int>>, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        if (points.size < 2) {
            drawLine(color.copy(alpha = 0.3f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.5.dp.toPx(), cap = StrokeCap.Round)
            return@Canvas
        }
        val t0 = points.first().first; val t1 = maxOf(points.last().first, t0 + 1)
        // Scaled to the levels shown, so a small drop still reads as a slope.
        val lo = points.minOf { it.second } - 5; val hi = maxOf(points.maxOf { it.second } + 5, lo + 20)
        val path = Path()
        points.forEachIndexed { i, (t, l) ->
            val x = (t - t0).toFloat() / (t1 - t0) * size.width
            val y = size.height - (l - lo).toFloat() / (hi - lo) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Seven (or thirty) day bars with weekday letters; today in the accent colour. */
@Composable
fun DayBars(values: List<Long>, days: List<Long>, color: Color, label: Color, today: Long, modifier: Modifier, highlight: Color = LocalPalette.current.accent) {
    val max = maxOf(values.maxOrNull() ?: 0L, 60L).toFloat()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val letters = days.map { d -> java.time.LocalDate.ofEpochDay(d).dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE, locale) }
    val showLetters = values.size <= 10
    Column(modifier) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(if (showLetters) 8.dp else 3.dp), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, v ->
                val frac = (v / max).coerceIn(0.04f, 1f)
                val height = grow(frac)
                val fill = if (days[i] == today) highlight else color.copy(alpha = if (v == 0L) 0.25f else 0.85f)
                Box(Modifier.weight(1f).fillMaxHeight().drawBehind {
                    val h = size.height * height.value.coerceIn(0f, 1f)
                    val r = minOf((if (showLetters) 6.dp else 3.dp).toPx(), h / 2)
                    drawRoundRect(fill, Offset(0f, size.height - h), Size(size.width, h), CornerRadius(r))
                })
            }
        }
        if (showLetters) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            letters.forEach { Text(it, Modifier.weight(1f), color = label, fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

/** Listening totals: hours and minutes even past ten hours, where [formatDuration] rounds to hours. */
internal fun listenDuration(seconds: Long): String {
    val m = (seconds / 60).toInt()
    return if (m < 60) S(R.string.minutes_short, m) else S(R.string.hours_minutes_short, m / 60, m % 60)
}

/** An app's name, or its package name when it can't be looked up (uninstalled since). */
@Composable
internal fun appLabel(pkg: String): String {
    if (pkg == ListeningMath.OTHER) return S(R.string.other_apps)
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }
}

@Composable
private fun BatteryHistoryPage(core: Core, onBack: () -> Unit) {
    val state by core.store.state.collectAsState()
    val history by core.batteryHistory.all.collectAsState()
    val headset by core.monitor.headset.collectAsState()
    val now = System.currentTimeMillis() / 1000
    SubPage(S(R.string.battery_history), onBack, R.drawable.ic_battery, ToolColors.steel, S(R.string.last_48_hours)) {
        if (history.isEmpty()) {
            Card {
                Column(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    IconBadge(R.drawable.ic_battery, ToolColors.steel, 56.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(S(R.string.no_battery_readings_yet), fontSize = 13.sp, color = LocalPalette.current.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            return@SubPage
        }
        history.entries.sortedByDescending { it.value.lastOrNull()?.t ?: 0 }.forEach { (address, samples) ->
            val name = state.devices[address]?.let { Labels.of(it, S(R.string.headset)) } ?: S(R.string.headset)
            Card {
                Title(name)
                Spacer(Modifier.height(12.dp))
                BatteryGraph(samples, now, Modifier.fillMaxWidth().height(120.dp), hours = 48)
                Spacer(Modifier.height(12.dp))
                val recent = samples.filter { it.t >= now - 48 * 3600L }.ifEmpty { samples.takeLast(1) }
                StatPills(
                    S(if (address == headset?.address) R.string.stat_now else R.string.stat_last) to (samples.lastOrNull()?.let { "${it.level}%" } ?: "—"),
                    S(R.string.stat_range) to range(recent.map { it.level }),
                    S(R.string.stat_left) to (BatteryMath.minutesLeft(samples, now)?.let { formatDuration(it) } ?: "—"),
                )
            }
        }
    }
}

private fun range(levels: List<Int>): String {
    val lo = levels.minOrNull() ?: return "—"
    val hi = levels.max()
    return if (lo == hi) "$lo%" else "$lo–$hi%"
}

@Composable
private fun FindPage(core: Core, onBack: () -> Unit) {
    val headset by core.monitor.headset.collectAsState()
    val find = headset?.brand?.extras?.firstOrNull { it.id == dev.mainstein.audwyn.bt.SamsungBuds.X_FIND }
    val ringing = find?.value == 1
    val p = LocalPalette.current
    SubPage(S(R.string.find_earbuds), onBack, R.drawable.ic_pin, ToolColors.blue, S(R.string.ring_them_to_find_them)) {
        Card {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Sonar(ringing)
                Spacer(Modifier.height(8.dp))
                Title(headset?.let { h -> core.store.state.collectAsState().value.devices[h.address]?.let { Labels.of(it, h.name) } ?: h.name } ?: S(R.string.headset))
            }
            Spacer(Modifier.height(16.dp))
            if (find == null) Text(S(R.string.connect_your_headphones), Modifier.fillMaxWidth(), fontSize = 13.sp, color = p.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            else {
                val color by androidx.compose.animation.animateColorAsState(if (ringing) p.danger else p.primary, androidx.compose.animation.core.tween(180), label = "ring")
                PrimaryButton(if (ringing) S(R.string.stop) else S(R.string.ring), Modifier.fillMaxWidth(), color = color) {
                    core.monitor.setExtra(find.id, if (ringing) 0 else 1)
                }
            }
        }
        NoteCard(R.drawable.ic_info, ToolColors.blue, null, S(R.string.the_earbuds_beep_loudly))
    }
}

/** Rings around a pin: still while quiet, spreading while the earbuds beep. */
@Composable
internal fun Sonar(ringing: Boolean) {
    val tint = ToolColors.blue
    val live = presence(ringing)
    val wave = if (live.lingers()) loop(1800) else null
    Box(Modifier.size(196.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
            val full = size.minDimension / 2 - 2.dp.toPx()
            fun ring(q: Float, alpha: Float) = drawCircle(tint.copy(alpha = alpha.coerceIn(0f, 1f)), full * (0.36f + 0.64f * q), style = Stroke(2.dp.toPx()))
            // The still rings and the spreading ones fade into each other.
            repeat(3) { i ->
                ring((i + 1) / 3f, (0.26f - i * 0.07f) * (1f - live.value))
                if (wave != null) { val q = (wave.value + i / 3f) % 1f; ring(q, (1f - q) * 0.65f * live.value) }
            }
        }
        IconBadge(if (ringing) R.drawable.ic_speaker else R.drawable.ic_pin, tint, 60.dp)
    }
}
