package dev.mainstein.tunelace.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.tunelace.Core
import dev.mainstein.tunelace.audio.ToneSynth
import dev.mainstein.tunelace.data.HearingProfile
import java.text.DateFormat
import java.util.Date
import kotlin.math.ln

private const val MIN_DB = -90f
private const val MAX_DB = -10f

@Composable
fun HearingScreen(core: Core) {
    val state by core.store.state.collectAsState()
    val headset by core.monitor.headset.collectAsState()
    var testing by remember { mutableStateOf(false) }
    Screen {
        Header("Personal sound", "Hearing test")
        if (testing) {
            Test(onCancel = { testing = false }) { result ->
                core.store.update { it.copy(hearing = result) }
                headset?.address?.let { a -> core.store.updateDevice(a) { it.copy(hearingCorrection = true) } }
                testing = false
            }
            return@Screen
        }
        val hp = state.hearing
        if (hp.isValid) {
            Card {
                Title("Your result")
                Sub("Taken ${DateFormat.getDateInstance().format(Date(hp.takenAt))}")
                Spacer(Modifier.height(10.dp))
                ThresholdGraph(hp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("━ Left", color = LocalPalette.current.primary, fontSize = 12.sp)
                    Text("━ Right", color = LocalPalette.current.accent, fontSize = 12.sp)
                }
                Sub("Lower on the graph means a tone had to be louder before you heard it. Half of each difference is added back, up to 10 dB.", Modifier.padding(top = 6.dp), maxLines = 4)
            }
            headset?.let { h ->
                val on = state.devices[h.address]?.hearingCorrection == true
                Card(padding = 0.dp) {
                    ListRow("Apply to ${h.name}", "Each headset can turn it on or off") {
                        Toggle(on, { v -> core.store.updateDevice(h.address) { it.copy(hearingCorrection = v) } })
                    }
                }
            }
        }
        Card {
            Title(if (hp.isValid) "Take the test again" else "Tune the sound to your ears")
            Spacer(Modifier.height(4.dp))
            Sub(
                "About three minutes. Sit somewhere quiet, wear the headset you use most and set the media volume to about half. " +
                    "For each tone, raise the slider until you can just hear it. This is not a medical test.",
                maxLines = 6,
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Start", Modifier.fillMaxWidth()) { testing = true }
        }
    }
}

@Composable
private fun Test(onCancel: () -> Unit, onDone: (HearingProfile) -> Unit) {
    val p = LocalPalette.current
    val freqs = ToneSynth.TEST_FREQS
    val synth = remember { ToneSynth() }
    var step by remember { mutableIntStateOf(0) }
    var level by remember { mutableFloatStateOf(MIN_DB) }
    val heard = remember { mutableStateListOf<Float>() }
    val total = freqs.size * 2
    val left = step < freqs.size
    val freq = freqs[step % freqs.size]

    DisposableEffect(Unit) { synth.start(); onDispose { synth.stop() } }
    LaunchedEffect(step) { synth.leftEar = left; synth.freq = freq.toDouble(); level = MIN_DB; synth.levelDb = MIN_DB.toDouble() }

    Card {
        Sub("${if (left) "Left" else "Right"} ear · tone ${step + 1} of $total")
        Text(hz(freq), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = p.text)
        Spacer(Modifier.height(16.dp))
        Sub("Raise until you can just hear it")
        Slider(
            (level - MIN_DB) / (MAX_DB - MIN_DB),
            { v -> level = MIN_DB + v * (MAX_DB - MIN_DB); synth.levelDb = level.toDouble() },
            Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Cancel", Modifier.weight(1f), onClick = onCancel)
            PrimaryButton("I hear it", Modifier.weight(2f), enabled = level > MIN_DB) {
                heard += level
                if (step + 1 < total) step++ else {
                    // Relative to the best 1 kHz threshold of either ear.
                    val l = heard.take(freqs.size); val r = heard.drop(freqs.size)
                    val k = freqs.indexOf(1000f)
                    val ref = minOf(l[k], r[k])
                    onDone(HearingProfile(freqs, l.map { (it - ref).coerceAtLeast(0f) }, r.map { (it - ref).coerceAtLeast(0f) }, System.currentTimeMillis()))
                }
            }
        }
    }
}

@Composable
private fun ThresholdGraph(hp: HearingProfile) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val lo = ln(hp.freqs.first().toDouble()); val hi = ln(hp.freqs.last().toDouble())
        val max = maxOf(30f, (hp.left + hp.right).max())
        fun pt(i: Int, v: Float) = Offset(((ln(hp.freqs[i].toDouble()) - lo) / (hi - lo) * size.width).toFloat(), v / max * (size.height - 8f) + 4f)
        drawLine(p.line, Offset(0f, 4f), Offset(size.width, 4f), 1.dp.toPx())
        listOf(hp.left to p.primary, hp.right to p.accent).forEach { (ear, color) ->
            val path = Path()
            ear.forEachIndexed { i, v -> val o = pt(i, v); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, color, style = Stroke(3.dp.toPx()))
            ear.forEachIndexed { i, v -> drawCircle(color, 4.dp.toPx(), pt(i, v)) }
        }
    }
}
