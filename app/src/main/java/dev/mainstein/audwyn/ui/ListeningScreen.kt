package dev.mainstein.audwyn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.data.ListeningMath

@Composable
fun ListeningPage(core: Core, onBack: () -> Unit) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    val all by core.listening.days.collectAsState()
    var span by rememberSaveable { mutableIntStateOf(7) }
    var deleting by remember { mutableStateOf(false) }
    SubPage(S(R.string.listening_time), onBack, R.drawable.ic_clock, ToolColors.blue) {
        if (!state.listeningTime) {
            ListeningSetupCard(core)
            if (all.isEmpty()) return@SubPage
        }
        Segmented(listOf(Segment(S(R.string.n_days, 7), null, 7), Segment(S(R.string.n_days, 30), null, 30)), span) { span = it as Int }
        val today = ListeningMath.dayOf(System.currentTimeMillis())
        androidx.compose.animation.AnimatedContent(span, transitionSpec = { sideMotion(targetState > initialState, 5, 180) }, label = "span") { shown -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val days = ListeningMath.window(all, today, shown)
        val total = days.sumOf { it.total }
        Card {
            Sub(if (shown == 7) S(R.string.this_week) else S(R.string.last_30_days))
            Text(listenDuration(total), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = p.text)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatPill(S(R.string.stat_day_avg), formatDuration((total / 60 / shown).toInt()), Modifier.weight(1f))
                StatPill(S(R.string.stat_active_days), "${days.count { it.total > 0 }} / $shown", Modifier.weight(1f))
                StatPill(S(R.string.stat_best_day), formatDuration(((days.maxOfOrNull { it.total } ?: 0L) / 60).toInt()), Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
            DayBars(days.map { it.total }, days.map { it.day }, p.primary, p.muted, today, Modifier.fillMaxWidth().height(150.dp))
        }
        val apps = ListeningMath.byApp(days)
        if (apps.isEmpty()) {
            Card { Sub(S(R.string.nothing_counted_yet), maxLines = 3) }
        } else {
            Card {
                Title(S(R.string.apps))
                Spacer(Modifier.height(4.dp))
                val max = apps.first().second.coerceAtLeast(1)
                apps.take(10).forEach { (pkg, s) -> ShareRow(appLabel(pkg), s, s.toFloat() / max, p.primary) }
            }
            val sets = ListeningMath.byHeadset(days)
            Card {
                Title(S(R.string.headsets))
                Spacer(Modifier.height(4.dp))
                val max = sets.firstOrNull()?.second?.coerceAtLeast(1) ?: 1
                sets.forEach { (key, s) ->
                    val name = state.devices[key]?.let { Labels.of(it) }?.ifEmpty { null }
                        ?: when { key == "wired:jack" -> S(R.string.wired_headphones); key.startsWith("wired:usb") -> S(R.string.usb_audio); else -> S(R.string.headset) }
                    ShareRow(name, s, s.toFloat() / max, p.accent)
                }
            }
        }
        } }
        Card(padding = 0.dp) {
            ListRow(S(R.string.delete_listening_data), S(R.string.removes_every_day_counted_so_far), onClick = { deleting = true }) {
                Icon(R.drawable.ic_trash, p.danger, 20.dp)
            }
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

/** Explains what listening time counts and turns it on. */
@Composable
fun ListeningSetupCard(core: Core) {
    Card {
        Title(S(R.string.see_how_long_you_listen))
        Spacer(Modifier.height(6.dp))
        Sub(S(R.string.listening_privacy), maxLines = 8)
        Spacer(Modifier.height(14.dp))
        PrimaryButton(S(R.string.turn_on), Modifier.fillMaxWidth()) { core.store.update { it.copy(listeningTime = true) } }
    }
}

@Composable
private fun ShareRow(name: String, seconds: Long, fraction: Float, color: androidx.compose.ui.graphics.Color) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listenDuration(seconds), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.muted)
        }
        Spacer(Modifier.height(5.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.line)) {
            val width = grow(fraction.coerceIn(0.02f, 1f))
            Box(Modifier.fillMaxWidth().height(6.dp).drawBehind { drawRoundRect(color, size = size.copy(width = size.width * width.value.coerceIn(0f, 1f)), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)) })
        }
    }
}
