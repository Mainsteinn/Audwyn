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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.data.ListeningMath
import dev.mainstein.audwyn.service.ListeningService

/** Whether notification access is on, checked again each time the user comes back from system settings. */
@Composable
fun rememberListeningAccess(): Boolean {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ListeningService.granted(context)) }
    LifecycleResumeEffect(Unit) {
        granted = ListeningService.granted(context)
        onPauseOrDispose { }
    }
    return granted
}

@Composable
fun ListeningPage(core: Core, onBack: () -> Unit) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    val all by core.listening.days.collectAsState()
    val granted = rememberListeningAccess()
    var span by rememberSaveable { mutableIntStateOf(7) }
    var deleting by remember { mutableStateOf(false) }
    SubPage(S(R.string.listening_time), onBack) {
        if (!state.listeningTime || !granted) {
            ListeningSetupCard(core, state.listeningTime, granted)
            if (all.isEmpty()) return@SubPage
        }
        Segmented(listOf(Segment(S(R.string.n_days, 7), null, 7), Segment(S(R.string.n_days, 30), null, 30)), span) { span = it as Int }
        val today = ListeningMath.dayOf(System.currentTimeMillis())
        val days = ListeningMath.window(all, today, span)
        val total = days.sumOf { it.total }
        Card {
            Sub(if (span == 7) S(R.string.this_week) else S(R.string.last_30_days))
            Text(listenDuration(total), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = p.text)
            Sub(S(R.string.per_day_on_average, formatDuration((total / 60 / span).toInt())))
            Spacer(Modifier.height(14.dp))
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
                    val name = state.devices[key]?.name?.ifEmpty { null }?.let { Labels.of(it) }
                        ?: when { key == "wired:jack" -> S(R.string.wired_headphones); key.startsWith("wired:usb") -> S(R.string.usb_audio); else -> S(R.string.headset) }
                    ShareRow(name, s, s.toFloat() / max, p.accent)
                }
            }
        }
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

/** Explains what listening time needs and turns it on: the setting, then notification access. */
@Composable
fun ListeningSetupCard(core: Core, on: Boolean, granted: Boolean) {
    val context = LocalContext.current
    Card {
        Title(S(R.string.see_how_long_you_listen))
        Spacer(Modifier.height(6.dp))
        Sub(S(R.string.listening_privacy), maxLines = 8)
        Spacer(Modifier.height(14.dp))
        PrimaryButton(if (on && !granted) S(R.string.allow_access) else S(R.string.turn_on), Modifier.fillMaxWidth()) {
            core.store.update { it.copy(listeningTime = true) }
            if (!granted) runCatching { context.startActivity(ListeningService.accessIntent(context)) }
        }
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
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        }
    }
}
