package dev.mainstein.audwyn.ui

import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.R
import kotlin.math.pow
import androidx.compose.foundation.horizontalScroll
import dev.mainstein.audwyn.audio.MicTest
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.audio.ToneSynth
import dev.mainstein.audwyn.data.HearingProfile
import java.text.DateFormat
import java.util.Date
import kotlin.math.ln
import kotlin.math.roundToInt

private const val MIN_DB = -90f
private const val MAX_DB = -10f
private const val LOUD_PERCENT = 75

@Composable
fun HearingTestPage(core: Core, onBack: () -> Unit) {
    val state by core.store.state.collectAsState()
    // Results and the per-headset switch follow whatever plays now, wired too; the mic test needs Bluetooth.
    val target by core.target.collectAsState()
    var testing by rememberSaveable { mutableStateOf(false) }
    SubPage(S(R.string.hearing_test), onBack = { if (testing) testing = false else onBack() }) {
        if (testing) {
            Test(core, state.pulsedTone, onCancel = { testing = false }) { result ->
                core.store.update { it.copy(hearing = result) }
                // Each headset sounds different at the same level: keep the result with the headset it was taken on too.
                core.target.value?.key?.let { a -> core.store.updateDevice(a) { it.copy(hearingCorrection = true, hearing = result) } }
                testing = false
            }
            return@SubPage
        }
        val own = target?.let { state.devices[it.key]?.hearing }?.takeIf { it.isValid }
        val hp = own ?: state.hearing
        if (hp.isValid) {
            Card {
                Title(S(R.string.your_result))
                Sub(DateFormat.getDateInstance().format(Date(hp.takenAt)).let { d -> if (own != null) S(R.string.taken_with_headset, d) else S(R.string.taken_1, d) })
                Spacer(Modifier.height(10.dp))
                ThresholdGraph(hp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(S(R.string.left_2), color = LocalPalette.current.primary, fontSize = 12.sp)
                    Text(S(R.string.right_2), color = LocalPalette.current.accent, fontSize = 12.sp)
                }
                Sub(S(R.string.lower_on_the_graph_means_a), Modifier.padding(top = 6.dp), maxLines = 4)
            }
            target?.let { h ->
                val on = state.devices[h.key]?.hearingCorrection == true
                Card(padding = 0.dp) {
                    ListRow(S(R.string.apply_to, state.devices[h.key]?.let { Labels.of(it, h.name) } ?: Labels.of(h.name)), S(R.string.each_headset_can_turn_it_on)) {
                        Toggle(on, { v -> core.store.updateDevice(h.key) { it.copy(hearingCorrection = v) } })
                    }
                }
            }
        }
        Card {
            Title(if (hp.isValid) S(R.string.take_the_test_again) else S(R.string.tune_the_sound_to_your_ears))
            Spacer(Modifier.height(4.dp))
            Sub(
                S(R.string.about_three_minutes_sit_somewhere_quiet) + " " +
                    S(R.string.for_each_tone_raise_the_slider),
                maxLines = 6,
            )
            Spacer(Modifier.height(4.dp))
            ListRow(S(R.string.beeping_tone), S(R.string.short_beeps_are_easier_to_tell), padding = 0.dp) {
                Toggle(state.pulsedTone, { v -> core.store.update { it.copy(pulsedTone = v) } })
            }
            val volume by core.volume.level.collectAsState()
            LoudWarning(volume, Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            PrimaryButton(S(R.string.start), Modifier.fillMaxWidth()) { testing = true }
        }
    }
}

@Composable
internal fun MicTestCard(connected: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val p = LocalPalette.current
    val test = remember { dev.mainstein.audwyn.audio.MicTest(context) }
    val step by test.step.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { job?.cancel(); test.clear() } }
    fun start() { job?.cancel(); job = scope.launch { test.run() } }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start()
    }
    Card {
        Title(S(R.string.microphone_test))
        Spacer(Modifier.height(4.dp))
        when (val s = step) {
            MicTest.Step.Idle -> Sub(S(R.string.records_five_seconds_through_the_headset), maxLines = 4)
            MicTest.Step.Connecting -> Sub(S(R.string.switching_to_the_headset_microphone))
            is MicTest.Step.Recording -> {
                Sub(S(R.string.speak_now_s, s.left))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.line)) {
                    Box(Modifier.fillMaxWidth(s.level.coerceIn(0.02f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.primary))
                }
            }
            MicTest.Step.Playing -> Sub(S(R.string.playing_back))
            is MicTest.Step.Done -> Sub(if (s.peakDb < -40) S(R.string.very_quiet_check_that_the_headset) else S(R.string.done_loudest_point_dbfs, s.peakDb), maxLines = 2)
            is MicTest.Step.Failed -> Sub(s.why, maxLines = 3)
        }
        Spacer(Modifier.height(12.dp))
        val busy = step is MicTest.Step.Connecting || step is MicTest.Step.Recording || step is MicTest.Step.Playing
        if (busy) SecondaryButton(S(R.string.stop), Modifier.fillMaxWidth()) { job?.cancel() }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step is MicTest.Step.Done && test.canReplay) SecondaryButton(S(R.string.play_again), Modifier.weight(1f)) {
                job?.cancel(); job = scope.launch { test.replay() }
            }
            PrimaryButton(if (step is MicTest.Step.Done) S(R.string.test_again) else S(R.string.start), Modifier.weight(1f), enabled = connected) {
                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) start()
                else ask.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

/** Only advice, the test can still start: loud media volume is hard on the ears and leaves little room for quiet tones. */
@Composable
private fun LoudWarning(volume: Float, modifier: Modifier = Modifier) {
    if ((volume * 100).roundToInt() < LOUD_PERCENT) return
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Icon(R.drawable.ic_info, p.danger, 18.dp)
        Text(S(R.string.volume_is_high, 50), Modifier.padding(start = 8.dp), color = p.danger, fontSize = 12.sp)
    }
}

@Composable
private fun Test(core: Core, pulsed: Boolean, onCancel: () -> Unit, onDone: (HearingProfile) -> Unit) {
    val p = LocalPalette.current
    val freqs = ToneSynth.TEST_FREQS
    val synth = remember { ToneSynth() }
    var level by remember { mutableFloatStateOf(MIN_DB) }
    // The answers are the only progress there is: the step and the result follow from them, so a quick double tap
    // can't run past the end, and turning the phone keeps the test where it was.
    var heard by rememberSaveable { mutableStateOf(floatArrayOf()) }
    val takenAt = rememberSaveable { System.currentTimeMillis() }
    val total = freqs.size * 2
    val step = heard.size.coerceAtMost(total - 1)
    val result = remember(heard) {
        if (heard.size < total) null else {
            // Relative to the best 1 kHz threshold of either ear.
            val l = heard.take(freqs.size); val r = heard.drop(freqs.size)
            val k = freqs.indexOf(1000f)
            val ref = minOf(l[k], r[k])
            // Normal ears are less sensitive in the bass and more around 3 kHz (ISO 226): count only loss beyond that.
            fun loss(ear: List<Float>) = ear.mapIndexed { i, v -> (v - ref - ToneSynth.normalThreshold(freqs[i])).coerceAtLeast(0f) }
            HearingProfile(freqs, loss(l), loss(r), takenAt)
        }
    }
    val left = step < freqs.size
    val freq = freqs[step % freqs.size]

    // The tone, and the pause of the user's EQ, last only while there is something to answer: not behind the result.
    val asking = result == null
    DisposableEffect(asking) {
        if (asking) { core.hearingTest.value = true; synth.pulsed = pulsed; synth.start() }
        onDispose { if (asking) { synth.stop(); core.hearingTest.value = false } }
    }
    LaunchedEffect(step, asking) {
        if (asking) { synth.leftEar = left; synth.freq = freq.toDouble(); level = MIN_DB; synth.levelDb = MIN_DB.toDouble() }
    }

    result?.let { hp ->
        // Before saving: the thresholds, and what the EQ will play with the correction on top of the current curve.
        val base = remember { core.profile()?.second?.let { core.effectiveCurve(it) } ?: dev.mainstein.audwyn.audio.EqCurve.FLAT }
        Card {
            Title(S(R.string.your_result))
            Spacer(Modifier.height(8.dp))
            ThresholdGraph(hp)
            Spacer(Modifier.height(12.dp))
            Sub(S(R.string.your_eq_with_the_correction))
            Spacer(Modifier.height(4.dp))
            GainsGraph(
                dev.mainstein.audwyn.audio.Bands.gains(base, hp.correction(hp.left)),
                dev.mainstein.audwyn.audio.Bands.gains(base, hp.correction(hp.right)),
                dev.mainstein.audwyn.audio.Bands.gains(base),
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(S(R.string.left_2), color = p.primary, fontSize = 12.sp)
                Text(S(R.string.right_2), color = p.accent, fontSize = 12.sp)
                Text(S(R.string.now), color = p.muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(S(R.string.discard), Modifier.weight(1f), onClick = onCancel)
                PrimaryButton(S(R.string.save_and_apply), Modifier.weight(2f)) { onDone(hp) }
            }
        }
        return
    }

    // Every tone is compared at one media volume: changing it mid-test shifts the later answers.
    val volume by core.volume.level.collectAsState()
    // Until the first answer the volume can still be set freely: that is when the warning asks for it.
    var startVolume by rememberSaveable { mutableFloatStateOf(volume) }
    LaunchedEffect(volume, heard.isEmpty()) { if (heard.isEmpty()) startVolume = volume }
    val pct = { v: Float -> (v * 100).roundToInt() }
    val moved = heard.isNotEmpty() && kotlin.math.abs(pct(volume) - pct(startVolume)) >= 3
    Card(padding = 0.dp) {
        ListRow(
            S(R.string.media_volume_n, pct(volume)),
            if (moved) S(R.string.volume_changed_set_back, pct(startVolume)) else S(R.string.keep_the_volume_during_the_test),
        ) { if (moved) Icon(R.drawable.ic_info, p.danger, 20.dp) }
        if (heard.isEmpty()) LoudWarning(volume, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    }
    Card {
        Sub(S(R.string.ear_tone_of, if (left) S(R.string.left) else S(R.string.right), step + 1, total))
        Text(hz(freq), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = p.text)
        Spacer(Modifier.height(16.dp))
        Sub(S(R.string.raise_until_you_can_just_hear))
        Slider(
            (level - MIN_DB) / (MAX_DB - MIN_DB),
            { v -> level = MIN_DB + v * (MAX_DB - MIN_DB); synth.levelDb = level.toDouble() },
            Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(S(R.string.cancel), Modifier.weight(1f), onClick = onCancel)
            // Back undoes the last answer, for a tap that came too early.
            SecondaryButton(S(R.string.back), Modifier.weight(1f), enabled = step > 0) { heard = heard.copyOf((heard.size - 1).coerceAtLeast(0)); level = MIN_DB; synth.levelDb = MIN_DB.toDouble() }
            PrimaryButton(S(R.string.i_hear_it), Modifier.weight(1.4f), enabled = level > MIN_DB) {
                // Checked again here: a second tap can land before the screen redraws.
                if (level > MIN_DB && heard.size < total) {
                    heard += level
                    level = MIN_DB
                    synth.levelDb = MIN_DB.toDouble()
                }
            }
        }
    }
}

@Composable
internal fun ThresholdGraph(hp: HearingProfile, modifier: Modifier = Modifier.fillMaxWidth().height(120.dp), dots: Boolean = true) {
    val p = LocalPalette.current
    Canvas(modifier) {
        val lo = ln(hp.freqs.first().toDouble()); val hi = ln(hp.freqs.last().toDouble())
        val max = maxOf(30f, (hp.left + hp.right).max())
        fun pt(i: Int, v: Float) = Offset(((ln(hp.freqs[i].toDouble()) - lo) / (hi - lo) * size.width).toFloat(), v / max * (size.height - 8f) + 4f)
        drawLine(p.line, Offset(0f, 4f), Offset(size.width, 4f), 1.dp.toPx())
        listOf(hp.left to p.primary, hp.right to p.accent).forEach { (ear, color) ->
            val path = Path()
            ear.forEachIndexed { i, v -> val o = pt(i, v); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, color, style = Stroke(3.dp.toPx()))
            if (dots) ear.forEachIndexed { i, v -> drawCircle(color, 4.dp.toPx(), pt(i, v)) }
        }
    }
}

/** The 40 bands the EQ plays for each ear, over the curve without the correction. */
@Composable
private fun GainsGraph(left: FloatArray, right: FloatArray, base: FloatArray) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val r = maxOf(6f, (left + right + base).maxOf { kotlin.math.abs(it) })
        fun pt(i: Int, v: Float, n: Int) = Offset(i / (n - 1f) * size.width, size.height / 2 - v / r * (size.height / 2 - 4f))
        drawLine(p.line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
        listOf(base to p.muted, left to p.primary, right to p.accent).forEach { (g, color) ->
            val path = Path()
            g.forEachIndexed { i, v -> val o = pt(i, v, g.size); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, color, style = Stroke(if (color == p.muted) 1.5.dp.toPx() else 2.5.dp.toPx()))
        }
    }
}

private enum class Check(@androidx.annotation.StringRes val label: Int) { LEFT(R.string.left), RIGHT(R.string.right), BOTH(R.string.both), PHASE(R.string.out_of_phase), SWEEP(R.string.sweep) }

/**
 * Channel, polarity and frequency checks with test tones: is left really left, are both sides in phase (out of phase
 * sounds hollow, "inside the head" goes away), and where a sharp peak sits, so it can be cut in the EQ.
 */
@Composable
internal fun SoundCheckCard(core: Core) {
    val p = LocalPalette.current
    var check by remember { mutableStateOf<Check?>(null) }
    var sweep by remember { mutableFloatStateOf(0.5f) }
    var added by remember { mutableStateOf<String?>(null) }
    val target by core.target.collectAsState()
    val undoBar = LocalUndo.current
    fun freqOf(f: Float) = (20.0 * 1000.0.pow(f.toDouble())).toFloat()
    val synth = remember { ToneSynth() }
    fun tune(c: Check) {
        synth.both = c != Check.LEFT && c != Check.RIGHT
        synth.leftEar = c != Check.RIGHT
        synth.inverted = c == Check.PHASE
        synth.freq = when (c) { Check.SWEEP -> freqOf(sweep).toDouble(); Check.BOTH, Check.PHASE -> 250.0; else -> 1000.0 }
        synth.levelDb = -24.0
    }
    DisposableEffect(check != null) {
        // Tuned before it starts, or a restart would begin on the ear chosen last time.
        check?.let { tune(it); core.soundCheck.value = true; synth.start() }
        onDispose { synth.stop(); core.soundCheck.value = false }
    }
    LaunchedEffect(check, sweep) { check?.let(::tune) }
    Card {
        Title(S(R.string.sound_check))
        Spacer(Modifier.height(4.dp))
        Sub(S(R.string.turn_the_volume_down_first_left), maxLines = 5)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Check.entries.forEach { c -> Chip(S(c.label), check == c) { check = if (check == c) null else c; added = null } }
        }
        if (check == Check.SWEEP) {
            val f = freqOf(sweep)
            Spacer(Modifier.height(8.dp))
            Text(hz(f), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.text)
            Slider(
                sweep, { sweep = it; added = null }, Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
            )
            val t = target
            if (t != null) SecondaryButton(S(R.string.cut_db_here)) {
                val prof = core.store.state.value.devices[t.key] ?: dev.mainstein.audwyn.data.DeviceProfile(name = t.name)
                val base = core.curveOf(prof.preset, prof)
                if (base.filters.size < dev.mainstein.audwyn.audio.EqCurve.MAX_FILTERS) {
                    val cut = dev.mainstein.audwyn.audio.EqFilter(dev.mainstein.audwyn.audio.FilterType.PEAK, f, -3f, 4f).sanitized()
                    val before = prof
                    undoBar.show(S(R.string.added_a_db_cut_at, hz(f))) { core.store.updateDevice(t.key) { it.copy(custom = before.custom, preset = before.preset, eqEnabled = before.eqEnabled) } }
                    core.store.updateDevice(t.key) {
                        it.copy(custom = base.copy(filters = base.filters + cut).sanitized(), preset = dev.mainstein.audwyn.data.PresetRef(dev.mainstein.audwyn.data.PresetKind.CUSTOM), eqEnabled = true)
                    }
                    added = S(R.string.added_a_db_cut_at_to, hz(f), Labels.of(prof, t.name))
                } else added = S(R.string.the_custom_eq_already_has_the)
            }
            added?.let { Sub(it, Modifier.padding(top = 6.dp), maxLines = 2) }
        }
        if (check != null) {
            Spacer(Modifier.height(8.dp))
            SecondaryButton(S(R.string.stop), Modifier.fillMaxWidth()) { check = null }
        }
    }
}

