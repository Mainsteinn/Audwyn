package dev.mainstein.audwyn.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.border
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.R
import kotlin.math.pow
import dev.mainstein.audwyn.audio.MicTest
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import kotlinx.coroutines.cancelAndJoin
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
    androidx.activity.compose.BackHandler(testing && LocalPageActive.current) { testing = false }
    SubPage(S(R.string.hearing_test), onBack = { if (testing) testing = false else onBack() }, R.drawable.ic_ear, ToolColors.blue, S(R.string.left_and_right_ear)) {
        androidx.compose.animation.AnimatedContent(testing, transitionSpec = { sideMotion(targetState, 5, 220) }, label = "test") { asked -> Page { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (asked) {
            Test(core, state.pulsedTone, onCancel = { testing = false }) { result, takenOn ->
                core.store.update { it.copy(hearing = result) }
                // Each headset sounds different at the same level: keep the result with the headset it was taken on too,
                // even if that one is gone by now.
                takenOn?.let { a -> core.store.updateDevice(a) { it.copy(hearingCorrection = true, hearing = result) } }
                testing = false
            }
            return@Column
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
                    Legend(LocalPalette.current.primary, S(R.string.left))
                    Legend(LocalPalette.current.accent, S(R.string.right))
                }
                Sub(S(R.string.lower_on_the_graph_means_a), Modifier.padding(top = 6.dp))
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
        } } }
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
    // The run before gives the call route back when it ends: it has to be through with that before the next one asks for it.
    fun start() { val old = job; job = scope.launch { old?.cancelAndJoin(); test.run() } }
    // Not without the headset either: the phone's own microphone and speaker would take over.
    val active = LocalPageActive.current && connected
    LaunchedEffect(active) { if (!active) job?.cancel() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { job?.cancel() }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start()
    }
    // The last second of levels, newest at the end.
    var levels by remember { mutableStateOf(List(VU_BARS) { 0f }) }
    LaunchedEffect(test) {
        test.step.collect { s ->
            if (s is MicTest.Step.Connecting) levels = List(VU_BARS) { 0f }
            if (s is MicTest.Step.Recording) levels = levels.drop(1) + s.level
        }
    }
    Card {
        MicMeter(step, levels)
        Spacer(Modifier.height(12.dp))
        val busy = step is MicTest.Step.Connecting || step is MicTest.Step.Recording || step is MicTest.Step.Playing
        androidx.compose.animation.AnimatedContent(busy, transitionSpec = { swapMotion() }, label = "buttons") { running -> if (running) SecondaryButton(S(R.string.stop), Modifier.fillMaxWidth()) { job?.cancel() }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step is MicTest.Step.Done && test.canReplay) SecondaryButton(S(R.string.play_again), Modifier.weight(1f)) {
                val old = job; job = scope.launch { old?.cancelAndJoin(); test.replay() }
            }
            PrimaryButton(if (step is MicTest.Step.Done) S(R.string.test_again) else S(R.string.start), Modifier.weight(1f), enabled = connected) {
                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) start()
                else ask.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        } }
    }
    NoteCard(R.drawable.ic_shield, ToolColors.indigo, null, S(R.string.mic_private))
}

private const val VU_BARS = 20
private const val QUIET_DBFS = -40

/** The microphone, its live level and what happens right now. */
@Composable
internal fun MicMeter(step: MicTest.Step, levels: List<Float>) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val p = LocalPalette.current
    val tint = ToolColors.indigo
    val recording = step as? MicTest.Step.Recording
    val playing = step == MicTest.Step.Playing
    // Ears hear level roughly by its root: quiet speech should move the meter too.
    fun shown(level: Float) = kotlin.math.sqrt(level.coerceIn(0f, 1f))
    val level = androidx.compose.animation.core.animateFloatAsState(recording?.let { shown(it.level) } ?: 0f, androidx.compose.animation.core.tween(90), label = "level")
    val beat = if (playing) pulse(0.3f, 700) else null
    Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(132.dp)) {
            val reach = beat?.value ?: level.value
            drawCircle(tint.copy(alpha = 0.10f), size.minDimension / 2 * (0.66f + 0.34f * reach))
            drawCircle(tint.copy(alpha = 0.10f), size.minDimension / 2 * 0.62f)
        }
        IconBadge(R.drawable.ic_mic, tint, 60.dp)
    }
    Spacer(Modifier.height(10.dp))
    val bars = levels.map { androidx.compose.animation.core.animateFloatAsState(shown(it), androidx.compose.animation.core.tween(90), label = "bar") }
    val color by androidx.compose.animation.animateColorAsState(if (recording != null || playing) p.primary else p.track, androidx.compose.animation.core.tween(180), label = "bars")
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val slot = size.width / bars.size
        val w = slot * 0.5f
        bars.forEachIndexed { i, v ->
            val h = maxOf(w, v.value.coerceIn(0f, 1f) * size.height)
            drawRoundRect(color, Offset(i * slot + (slot - w) / 2, (size.height - h) / 2), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2))
        }
    }
    Spacer(Modifier.height(12.dp))
    val done = step as? MicTest.Step.Done
    Expand(done != null) {
        val peak = lastOf(done, MicTest.Step.Done(0)).peakDb
        val quiet = peak < QUIET_DBFS
        val c = if (quiet) p.danger else p.primary
        Row(Modifier.clip(RoundedCornerShape(10.dp)).background(c.copy(alpha = 0.13f)).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (quiet) R.drawable.ic_info else R.drawable.ic_check, c, 14.dp)
            Text("$peak dBFS", Modifier.padding(start = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c, style = tabular())
        }
        Spacer(Modifier.height(8.dp))
    }
    Text(
        when (step) {
            MicTest.Step.Idle -> S(R.string.records_five_seconds_through_the_headset)
            MicTest.Step.Connecting -> S(R.string.switching_to_the_headset_microphone)
            is MicTest.Step.Recording -> S(R.string.speak_now_s, step.left)
            MicTest.Step.Playing -> S(R.string.playing_back)
            is MicTest.Step.Done -> if (step.peakDb < QUIET_DBFS) S(R.string.very_quiet_check_that_the_headset) else S(R.string.done_loudest_point_dbfs, step.peakDb)
            is MicTest.Step.Failed -> step.why
        },
        fontSize = 13.sp, color = if (step is MicTest.Step.Failed) p.danger else p.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = tabular(),
    )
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
private fun Test(core: Core, pulsed: Boolean, onCancel: () -> Unit, onDone: (HearingProfile, String?) -> Unit) {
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

    // The tone, and the pause of the user's EQ, last only while there is something to answer: not behind the result,
    // and not for the moment in which the page still slides away.
    // Without the headset it began with, the tone would come out of the phone and the answers would mean nothing.
    val target by core.target.collectAsState()
    val takenOn = rememberSaveable { core.target.value?.key.orEmpty() }
    val away = takenOn.isNotEmpty() && target?.key != takenOn
    val asking = result == null && LocalPageActive.current && !away
    WhileOnScreen(asking, { core.hearingTest.value = true; synth.pulsed = pulsed; synth.start() }) { synth.stop(); core.hearingTest.value = false }
    LaunchedEffect(step, asking) {
        if (asking) { synth.leftEar = left; synth.freq = freq.toDouble(); level = MIN_DB; synth.levelDb = MIN_DB.toDouble() }
    }

    androidx.compose.animation.AnimatedContent(result, transitionSpec = { sideMotion(true, 5, 220) }, contentKey = { it != null }, label = "result") { hp -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (hp != null) {
        TestResult(core, hp, onCancel) { onDone(it, takenOn.ifEmpty { target?.key }) }
        return@Column
    }
    // Every tone is compared at one media volume: changing it mid-test shifts the later answers.
    val volume by core.volume.level.collectAsState()
    // Until the first answer the volume can still be set freely: that is when the warning asks for it.
    var startVolume by rememberSaveable { mutableFloatStateOf(volume) }
    LaunchedEffect(volume, heard.isEmpty(), away) { if (heard.isEmpty() && !away) startVolume = volume }
    val pct = { v: Float -> (v * 100).roundToInt() }
    val moved = !away && heard.isNotEmpty() && kotlin.math.abs(pct(volume) - pct(startVolume)) >= 3
    Card(padding = 0.dp) {
        ListRow(
            S(R.string.media_volume_n, pct(volume)),
            if (away) S(R.string.test_waits_for_headset) else if (moved) S(R.string.volume_changed_set_back, pct(startVolume)) else S(R.string.keep_the_volume_during_the_test),
        ) { if (moved || away) Icon(R.drawable.ic_info, p.danger, 20.dp) }
        if (heard.isEmpty()) LoudWarning(volume, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    }
    Card {
        TestProgress(heard.size.toFloat() / total, left)
        Spacer(Modifier.height(14.dp))
        Sub(S(R.string.ear_tone_of, if (left) S(R.string.left) else S(R.string.right), step + 1, total))
        androidx.compose.animation.AnimatedContent(step, transitionSpec = { sideMotion(targetState > initialState, 5, 180) }, label = "tone") { s ->
            Text(hz(freqs[s % freqs.size]), Modifier.fillMaxWidth(), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = p.text, style = tabular())
        }
        Spacer(Modifier.height(16.dp))
        val raise = S(R.string.raise_until_you_can_just_hear)
        Sub(raise)
        Slider(
            (level - MIN_DB) / (MAX_DB - MIN_DB),
            { v -> level = MIN_DB + v * (MAX_DB - MIN_DB); synth.levelDb = level.toDouble() },
            Modifier.fillMaxWidth().semantics { contentDescription = raise },
            colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(S(R.string.cancel), Modifier.weight(1f), onClick = onCancel)
            // Back undoes the last answer, for a tap that came too early.
            SecondaryButton(S(R.string.back), Modifier.weight(1f), enabled = step > 0) { heard = heard.copyOf((heard.size - 1).coerceAtLeast(0)); level = MIN_DB; synth.levelDb = MIN_DB.toDouble() }
            PrimaryButton(S(R.string.i_hear_it), Modifier.weight(1.4f), enabled = level > MIN_DB && !away) {
                // Checked again here: a second tap can land before the screen redraws.
                if (level > MIN_DB && heard.size < total) {
                    heard += level
                    level = MIN_DB
                    synth.levelDb = MIN_DB.toDouble()
                }
            }
        }
    }
    } }
}

/** The result before it is saved: the thresholds, and what the EQ will play with the correction on top of the current curve. */
@Composable
private fun TestResult(core: Core, hp: HearingProfile, onCancel: () -> Unit, onDone: (HearingProfile) -> Unit) {
    val p = LocalPalette.current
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
            Legend(p.primary, S(R.string.left))
            Legend(p.accent, S(R.string.right))
            Legend(p.muted, S(R.string.stat_now))
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(S(R.string.discard), Modifier.weight(1f), onClick = onCancel)
            PrimaryButton(S(R.string.save_and_apply), Modifier.weight(2f)) { onDone(hp) }
        }
    }
}

/** How far the test is, and which ear is asked. */
@Composable
private fun TestProgress(done: Float, left: Boolean) {
    val p = LocalPalette.current
    val part = androidx.compose.animation.core.animateFloatAsState(done, androidx.compose.animation.core.spring(0.85f, 450f), label = "test")
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(p.line, cornerRadius = r)
        if (part.value > 0.001f) drawRoundRect(p.primary, size = size.copy(width = (size.width * part.value).coerceIn(size.height, size.width)), cornerRadius = r)
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true to R.string.left, false to R.string.right).forEach { (side, name) ->
            val on = side == left
            val motion = androidx.compose.animation.core.tween<androidx.compose.ui.graphics.Color>(180)
            val bg by androidx.compose.animation.animateColorAsState(if (on) p.primary else p.bg, motion, label = "ear")
            val fg by androidx.compose.animation.animateColorAsState(if (on) p.onPrimary else p.muted, motion, label = "earText")
            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(bg).padding(vertical = 9.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(R.drawable.ic_ear, fg, 16.dp)
                Text(S(name), Modifier.padding(start = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = fg)
            }
        }
    }
}

/** Hearing thresholds of both ears. With [dots] also the scales; without, only the lines, for the small preview. */
@Composable
internal fun ThresholdGraph(hp: HearingProfile, modifier: Modifier = Modifier.fillMaxWidth().height(140.dp), dots: Boolean = true) = Column {
    val p = LocalPalette.current
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val small = androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = p.muted)
    // The test's own range; a result from elsewhere may start or end at another tone.
    val scale = dots && hp.freqs.first() == 250f && hp.freqs.last() == 8000f
    Canvas(modifier) {
        val lo = ln(hp.freqs.first().toDouble()); val hi = ln(hp.freqs.last().toDouble())
        val max = maxOf(30f, (hp.left + hp.right).max())
        fun y(v: Float) = v / max * (size.height - 8f) + 4f
        fun pt(i: Int, v: Float) = Offset(((ln(hp.freqs[i].toDouble()) - lo) / (hi - lo) * size.width).toFloat(), y(v))
        drawLine(p.line, Offset(0f, 4f), Offset(size.width, 4f), 1.dp.toPx())
        if (dots) {
            val step = if (max > 60f) 20 else 10
            for (db in step..max.toInt() step step) {
                drawLine(p.line.copy(alpha = p.line.alpha * 0.7f), Offset(0f, y(db.toFloat())), Offset(size.width, y(db.toFloat())), 1.dp.toPx())
                val label = measure.measure("$db dB", small)
                drawText(label, topLeft = Offset(0f, y(db.toFloat()) - label.size.height))
            }
        }
        listOf(hp.left to p.primary, hp.right to p.accent).forEach { (ear, color) ->
            val path = Path()
            ear.forEachIndexed { i, v -> val o = pt(i, v); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, color, style = Stroke(3.dp.toPx()))
            if (dots) ear.forEachIndexed { i, v -> drawCircle(color, 4.dp.toPx(), pt(i, v)) }
        }
    }
    // One octave apart each, so equal steps on the graph.
    if (scale) Axis(0f to "250", 0.2f to "500", 0.4f to "1k", 0.6f to "2k", 0.8f to "4k", 1f to "8k", modifier = Modifier.padding(top = 6.dp))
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

internal enum class Check(@androidx.annotation.StringRes val label: Int) { LEFT(R.string.left), RIGHT(R.string.right), BOTH(R.string.both), PHASE(R.string.out_of_phase), SWEEP(R.string.sweep) }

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
    // Silent as soon as the page starts to leave.
    val audible = check != null && LocalPageActive.current
    // Tuned before it starts, or a restart would begin on the ear chosen last time.
    WhileOnScreen(audible, { check?.let { tune(it); core.soundCheck.value = true; synth.start() } }) { synth.stop(); core.soundCheck.value = false }
    // It doesn't come back by itself, neither with the app nor on what is connected next.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { check = null }
    LaunchedEffect(target?.key) { check = null }
    LaunchedEffect(check, sweep) { check?.let(::tune) }
    val playing = check
    Card {
        SoundStage(playing, sweep, hz(freqOf(sweep)))
        Spacer(Modifier.height(14.dp))
        // The ears in their real places, both of them in between; then the two tests that need a word of explanation.
        listOf(listOf(Check.LEFT, Check.BOTH, Check.RIGHT), listOf(Check.PHASE, Check.SWEEP)).forEachIndexed { i, row ->
            if (i > 0) Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { c -> CheckTile(c, check == c, Modifier.weight(1f)) { check = if (check == c) null else c; added = null } }
            }
        }
        Expand(playing == Check.SWEEP) {
            Spacer(Modifier.height(10.dp))
            Slider(
                sweep, { sweep = it; added = null },
                Modifier.fillMaxWidth().semantics { contentDescription = S(Check.SWEEP.label); stateDescription = hz(freqOf(sweep)) },
                colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
            )
            FrequencyAxis()
        }
        Expand(playing != null) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val t = target
                if (lastOf(playing, Check.LEFT) == Check.SWEEP && t != null) PrimaryButton(S(R.string.cut_db_here), Modifier.weight(1.6f)) {
                    val f = freqOf(sweep)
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
                SecondaryButton(S(R.string.stop), Modifier.weight(1f)) { check = null }
            }
        }
        Expand(added != null) { Sub(lastOf(added, ""), Modifier.padding(top = 8.dp)) }
    }
    NoteCard(R.drawable.ic_info, ToolColors.sky, null, S(R.string.turn_the_volume_down_first_left))
}

/** One test as a tile with a small picture of what it plays. A second tap stops it. */
@Composable
private fun CheckTile(check: Check, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(18.dp)
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val lit = presence(on)
    val text by androidx.compose.animation.animateColorAsState(if (on) p.onPrimary else p.text, androidx.compose.animation.core.tween(180), label = "tile")
    val hint = when (check) { Check.PHASE -> S(R.string.phase_hint); Check.SWEEP -> S(R.string.sweep_hint); else -> null }
    Column(
        modifier.fillMaxHeight().pressScale(press).clip(shape)
            .drawBehind { drawRect(androidx.compose.ui.graphics.lerp(p.bg, p.primary, lit.value)) }
            .border(1.dp, if (on) p.primary else p.line, shape)
            .selectable(on, press, androidx.compose.foundation.LocalIndication.current, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(64.dp, 34.dp)) {
            val strong = androidx.compose.ui.graphics.lerp(p.primary, p.onPrimary, lit.value)
            val faint = androidx.compose.ui.graphics.lerp(p.track, p.onPrimary.copy(alpha = 0.4f), lit.value)
            if (check == Check.PHASE || check == Check.SWEEP) waveSign(check, strong, faint) else headSign(check != Check.RIGHT, check != Check.LEFT, strong, faint)
        }
        Spacer(Modifier.height(8.dp))
        Text(S(check.label), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = text, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (hint != null) Text(hint, Modifier.padding(top = 2.dp), fontSize = 11.sp, lineHeight = 14.sp, color = if (on) text.copy(alpha = 0.75f) else p.muted, maxLines = 3, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A head from the front with an earbud on each side; sound comes from the ones that play. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.headSign(left: Boolean, right: Boolean, strong: androidx.compose.ui.graphics.Color, faint: androidx.compose.ui.graphics.Color) {
    val line = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    val c = center
    drawOval(faint, Offset(c.x - 10.dp.toPx(), c.y - 13.dp.toPx()), androidx.compose.ui.geometry.Size(20.dp.toPx(), 26.dp.toPx()), style = line)
    listOf(-1f to left, 1f to right).forEach { (side, plays) ->
        val w = 5.dp.toPx(); val h = 12.dp.toPx()
        val x = c.x + side * 13.5.dp.toPx()
        drawRoundRect(if (plays) strong else faint, Offset(x - w / 2, c.y - h / 2), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2))
        if (plays) listOf(7f, 12f).forEachIndexed { i, r ->
            val reach = r.dp.toPx()
            drawArc(
                strong.copy(alpha = strong.alpha * (0.85f - i * 0.35f)), if (side < 0) 140f else -40f, 80f, false,
                Offset(x + side * 1.dp.toPx() - reach, c.y - reach), androidx.compose.ui.geometry.Size(2 * reach, 2 * reach), style = line,
            )
        }
    }
}

/** Two waves that cancel each other, or one that gets faster. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.waveSign(check: Check, strong: androidx.compose.ui.graphics.Color, faint: androidx.compose.ui.graphics.Color) {
    val line = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    fun wave(color: androidx.compose.ui.graphics.Color, y: (Float) -> Double) {
        val path = Path()
        for (i in 0..64) {
            val x = i / 64f
            val o = Offset(x * size.width, center.y - (y(x) * 11.dp.toPx()).toFloat())
            if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
        }
        drawPath(path, color, style = line)
    }
    if (check == Check.SWEEP) wave(strong) { x -> kotlin.math.sin(2 * Math.PI * (0.8 * x + 3.2 * x * x * x)) }
    else { wave(faint) { x -> -kotlin.math.sin(4 * Math.PI * x) }; wave(strong) { x -> kotlin.math.sin(4 * Math.PI * x) } }
}

/** What plays right now: which ear, in or out of step, or where the sweep is. */
@Composable
internal fun SoundStage(check: Check?, sweep: Float, tone: String) {
    val p = LocalPalette.current
    androidx.compose.animation.AnimatedContent(check == Check.SWEEP, transitionSpec = { swapMotion() }, label = "stage") { sweeping ->
        if (sweeping) Column(Modifier.fillMaxWidth().height(STAGE), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            Text(tone, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = p.text, style = tabular())
            SweepLine(sweep)
        } else {
            val shown = check?.takeIf { it != Check.SWEEP }
            val left = shown != null && shown != Check.RIGHT
            val right = shown != null && shown != Check.LEFT
            // Each ear swells and fades on its own, so one test turns into the next.
            val inLeft = presence(left)
            val inRight = presence(right)
            val time = if (inLeft.lingers() || inRight.lingers()) loop(1500) else null
            val against = presence(shown == Check.PHASE)
            Row(Modifier.fillMaxWidth().height(STAGE), verticalAlignment = Alignment.CenterVertically) {
                EarCapsule("L", left, inLeft, time) { 0f }
                Waves(inLeft, inRight, against, time, Modifier.weight(1f).height(56.dp).padding(horizontal = 6.dp))
                EarCapsule("R", right, inRight, time) { against.value / 2 }
            }
        }
    }
}

private val STAGE = 116.dp

/** One ear: lit while it plays, with a ring that leaves it. [offset] puts the ring half a step behind for the inverted side. */
@Composable
private fun EarCapsule(letter: String, on: Boolean, there: androidx.compose.runtime.State<Float>, time: androidx.compose.runtime.State<Float>?, offset: () -> Float) {
    val p = LocalPalette.current
    val motion = androidx.compose.animation.core.tween<androidx.compose.ui.graphics.Color>(180)
    val bg by androidx.compose.animation.animateColorAsState(if (on) p.primary else p.soft, motion, label = "capsule")
    val fg by androidx.compose.animation.animateColorAsState(if (on) p.onPrimary else p.muted, motion, label = "capsuleText")
    Box(Modifier.size(82.dp, 112.dp), contentAlignment = Alignment.Center) {
        if (time != null) Canvas(Modifier.size(82.dp, 112.dp)) {
            val q = (time.value + offset()) % 1f
            val gap = 10.dp.toPx() * (1f - q)
            drawRoundRect(
                p.accent.copy(alpha = ((1f - q) * 0.7f * there.value).coerceIn(0f, 1f)), Offset(gap, gap), androidx.compose.ui.geometry.Size(size.width - 2 * gap, size.height - 2 * gap),
                androidx.compose.ui.geometry.CornerRadius(36.dp.toPx() - gap), style = Stroke(2.dp.toPx()),
            )
        }
        Column(
            Modifier.size(62.dp, 92.dp).clip(RoundedCornerShape(26.dp)).background(bg),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icon(R.drawable.ic_speaker, fg, 22.dp)
            Spacer(Modifier.height(6.dp))
            Text(letter, color = fg, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

/**
 * Waves from the ears that play towards the middle: mirrored when in step, upside down on the right when out of phase.
 * [left] and [right] are how much each ear is there, [against] how far the right one is turned over.
 */
@Composable
private fun Waves(left: androidx.compose.runtime.State<Float>, right: androidx.compose.runtime.State<Float>, against: androidx.compose.runtime.State<Float>, time: androidx.compose.runtime.State<Float>?, modifier: Modifier) {
    val p = LocalPalette.current
    Canvas(modifier) {
        val mid = size.height / 2
        val l = left.value.coerceIn(0f, 1f); val r = right.value.coerceIn(0f, 1f); val turned = against.value.coerceIn(0f, 1f)
        val still = 1f - maxOf(l, r)
        if (still > 0f) drawLine(p.line.copy(alpha = p.line.alpha * still), Offset(0f, mid), Offset(size.width, mid), 2.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        val t = time?.value ?: return@Canvas
        // One ear alone reaches the other side; two of them meet in the middle.
        fun wave(there: Float, reach: Float, sign: Float, fromRight: Boolean, color: androidx.compose.ui.graphics.Color) {
            if (there <= 0f) return
            val path = Path()
            for (i in 0..WAVE_POINTS) {
                // The way from the ear, 0 to 1; the wave fades along it.
                val d = i / WAVE_POINTS.toFloat()
                val h = kotlin.math.sin(2 * Math.PI * (3f * reach * d - t)).toFloat() * kotlin.math.cos(Math.PI / 2 * d).toFloat()
                val x = (d * reach).let { if (fromRight) 1f - it else it } * size.width
                val y = mid - sign * there * h * mid * 0.85f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color.copy(alpha = color.alpha * there), style = Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        wave(l, 1f - r / 2, 1f, false, p.primary)
        wave(r, 1f - l / 2, 1f - 2 * turned, true, androidx.compose.ui.graphics.lerp(p.primary, p.accent, turned))
    }
}

private const val WAVE_POINTS = 60

/** A wave that gets faster to the right, with a mark where the sweep is. */
@Composable
private fun SweepLine(position: Float) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(44.dp)) {
        val mid = size.height / 2
        fun y(x: Float) = mid - kotlin.math.sin(2 * Math.PI * (1.5 * x + 9.0 * x * x * x)).toFloat() * mid * 0.75f
        val path = Path()
        for (i in 0..240) { val x = i / 240f; if (i == 0) path.moveTo(0f, y(x)) else path.lineTo(x * size.width, y(x)) }
        val at = position.coerceIn(0f, 1f) * size.width
        val stroke = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawPath(path, p.track, style = stroke)
        clipRect(right = at) { drawPath(path, p.primary, style = stroke) }
        drawLine(p.accent.copy(alpha = 0.6f), Offset(at, 0f), Offset(at, size.height), 1.5.dp.toPx())
        drawCircle(p.accent, 5.dp.toPx(), Offset(at, y(position.coerceIn(0f, 1f))))
    }
}
