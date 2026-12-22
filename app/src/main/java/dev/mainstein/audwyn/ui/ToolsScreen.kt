package dev.mainstein.audwyn.ui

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
    when (open) {
        Tool.LISTENING -> return ListeningPage(core, back)
        Tool.SLEEP -> return SleepPage(core, back)
        Tool.HEARING -> return HearingTestPage(core, back)
        Tool.SOUND_CHECK -> return SubPage(S(R.string.sound_check), back) { SoundCheckCard(core) }
        Tool.MIC -> return SubPage(S(R.string.microphone_test), back) {
            val headset by core.monitor.headset.collectAsState()
            MicTestCard(headset != null)
        }
        Tool.BATTERY -> return BatteryHistoryPage(core, back)
        Tool.FIND -> return FindPage(core, back)
        Tool.REPORT -> return SubPage(S(R.string.headset_report), back) { HeadsetReportCard(core) }
        Tool.BACKUP -> return SubPage(S(R.string.backup_restore), back) { BackupCard(core) }
        null -> Unit
    }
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

/** The clock time [seconds] from now. It only moves when the end does, not with every tick. */
@Composable
private fun endTime(core: Core, seconds: Int): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    val end = androidx.compose.runtime.remember(core.sleepTimer.totalSec, seconds == core.sleepTimer.totalSec) { System.currentTimeMillis() + seconds * 1000L }
    return android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(end))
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
                Sub(left?.let { S(R.string.sleep_ends, endTime(core, it)) } ?: S(R.string.sleep_card_text), maxLines = 2)
            }
            left?.let {
                Text(
                    S(R.string.minutes_short, (it + 59) / 60), Modifier.clip(RoundedCornerShape(9.dp)).background(p.primary).padding(horizontal = 9.dp, vertical = 4.dp),
                    color = p.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
            }
            Icon(R.drawable.ic_chevron, p.muted, 18.dp)
        }
        left?.let {
            Box(Modifier.fillMaxWidth().height(3.dp).background(p.line)) {
                Box(Modifier.fillMaxWidth((it.toFloat() / core.sleepTimer.totalSec.coerceAtLeast(1)).coerceIn(0f, 1f)).fillMaxHeight().background(p.primary))
            }
        }
    }
}

@Composable
private fun SleepPage(core: Core, onBack: () -> Unit) {
    val p = LocalPalette.current
    val timer = core.sleepTimer
    val left by timer.remainingSec.collectAsState()
    val fading by timer.fading.collectAsState()
    SubPage(S(R.string.sleep_timer), onBack) {
        Card {
            val now = left
            if (now == null) {
                Title(S(R.string.sleep_question))
                Sub(S(R.string.sleep_question_text), maxLines = 2)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(15, 30, 45, 60, 90).forEach { m ->
                        Text(
                            S(R.string.minutes_short, m), Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(p.soft).clickable(role = Role.Button) { timer.start(m) }.padding(vertical = 13.dp),
                            color = p.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1,
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(232.dp)) {
                        val w = 11.dp.toPx()
                        val area = Size(size.width - w, size.height - w)
                        drawArc(p.line, 0f, 360f, false, Offset(w / 2, w / 2), area, style = Stroke(w))
                        drawArc(p.primary, -90f, 360f * (now.toFloat() / timer.totalSec.coerceAtLeast(1)).coerceIn(0f, 1f), false, Offset(w / 2, w / 2), area, style = Stroke(w, cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val time = if (now >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, now / 3600, now / 60 % 60, now % 60) else "%d:%02d".format(java.util.Locale.ROOT, now / 60, now % 60)
                        Text(time, fontSize = if (now >= 3600) 38.sp else 46.sp, fontWeight = FontWeight.ExtraBold, color = p.text)
                        Sub(if (fading) S(R.string.sleep_fading) else S(R.string.sleep_ends, endTime(core, now)))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(S(R.string.sleep_add, 10), Modifier.weight(1f)) { timer.add(10) }
                    PrimaryButton(S(R.string.cancel), Modifier.weight(1f)) { timer.cancel() }
                }
            }
        }
        Card {
            Title(S(R.string.sleep_note_title))
            Spacer(Modifier.height(4.dp))
            Sub(S(R.string.sleep_note), maxLines = 6)
        }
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
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            // Navy, or grey on OLED: the dark theme's primary is a light blue that white text can't sit on.
            .background(Brush.linearGradient(p.hero))
            .clickable(role = Role.Button, onClick = onClick).padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(R.drawable.ic_clock, Color.White, 20.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text(S(R.string.listening_time), Modifier.weight(1f), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                S(R.string.new_badge), Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.22f)).padding(horizontal = 8.dp, vertical = 3.dp),
                color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
            )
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
    Column(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 168.dp).clip(RoundedCornerShape(22.dp)).background(p.surface)
            .clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, tint)
            Spacer(Modifier.weight(1f))
            badge?.let {
                Text(
                    it, Modifier.clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) { picture() }
        Column {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Sub(subtitle, maxLines = 2)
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
            Sub(subtitle, maxLines = 2)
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
                Box(Modifier.weight(1f).fillMaxHeight(frac).clip(RoundedCornerShape(if (showLetters) 6.dp else 3.dp))
                    .background(if (days[i] == today) highlight else color.copy(alpha = if (v == 0L) 0.25f else 0.85f)))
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
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    val history by core.batteryHistory.all.collectAsState()
    val now = System.currentTimeMillis() / 1000
    SubPage(S(R.string.battery_history), onBack) {
        if (history.isEmpty()) {
            Card { Sub(S(R.string.no_battery_readings_yet), maxLines = 3) }
            return@SubPage
        }
        history.entries.sortedByDescending { it.value.lastOrNull()?.t ?: 0 }.forEach { (address, samples) ->
            val name = state.devices[address]?.let { Labels.of(it, S(R.string.headset)) } ?: S(R.string.headset)
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Title(name)
                        Sub(S(R.string.last_48_hours))
                    }
                    samples.lastOrNull()?.let { Text("${it.level}%", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text) }
                }
                Spacer(Modifier.height(12.dp))
                BatteryGraph(samples, now, Modifier.fillMaxWidth().height(120.dp), hours = 48)
                BatteryMath.minutesLeft(samples, now)?.let { m ->
                    Spacer(Modifier.height(8.dp))
                    Sub(S(R.string.about_left, formatDuration(m)))
                }
            }
        }
    }
}

@Composable
private fun FindPage(core: Core, onBack: () -> Unit) {
    val headset by core.monitor.headset.collectAsState()
    val find = headset?.brand?.extras?.firstOrNull { it.id == dev.mainstein.audwyn.bt.SamsungBuds.X_FIND }
    SubPage(S(R.string.find_earbuds), onBack) {
        Card {
            Title(headset?.let { h -> core.store.state.collectAsState().value.devices[h.address]?.let { Labels.of(it, h.name) } ?: h.name } ?: S(R.string.headset))
            Spacer(Modifier.height(6.dp))
            Sub(S(R.string.the_earbuds_beep_loudly), maxLines = 4)
            Spacer(Modifier.height(16.dp))
            if (find == null) Sub(S(R.string.connect_your_headphones), maxLines = 2)
            else {
                val ringing = find.value == 1
                PrimaryButton(if (ringing) S(R.string.stop) else S(R.string.ring), Modifier.fillMaxWidth()) {
                    core.monitor.setExtra(find.id, if (ringing) 0 else 1)
                }
            }
        }
    }
}
