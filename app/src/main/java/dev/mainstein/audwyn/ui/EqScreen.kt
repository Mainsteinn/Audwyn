package dev.mainstein.audwyn.ui

import dev.mainstein.audwyn.S
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.data.AppState
import androidx.compose.runtime.DisposableEffect
import dev.mainstein.audwyn.R
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.Tone
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.data.AutoEqEntry
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.audio.EqEdit
import dev.mainstein.audwyn.audio.GraphicEq
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.CornerRadius
import dev.mainstein.audwyn.data.AutoEqEntry as Entry
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow

private val RANGES = listOf(6f, 12f, 24f)
private const val HISTORY = 30

/** How the graph of one headset is shown; shared by the main graph and its pinned copy. */
private class GraphView(comparing: MutableState<Boolean>, advanced: MutableState<Boolean>, range: MutableFloatState) {
    var comparing by comparing
    var advanced by advanced
    var range by range
    /** The preset last picked, not state: it only tells the graph when to glide. */
    var lastPreset: PresetRef? = null
    val shownRange get() = if (advanced) range else GraphicEq.RANGE
}

@Composable
private fun rememberGraphView(address: String, profile: DeviceProfile): GraphView {
    val comparing = remember { mutableStateOf(false) }
    val advanced = rememberSaveable(address) { mutableStateOf(profile.preset.kind == PresetKind.CUSTOM && GraphicEq.exact(profile.custom) == null) }
    val range = rememberSaveable { mutableFloatStateOf(12f) }
    return remember(address, advanced) { GraphView(comparing, advanced, range) }
}

@Composable
fun EqScreen(core: Core) {
    val target by core.target.collectAsState()
    val state by core.store.state.collectAsState()
    val db by core.db.collectAsState()
    var searching by remember { mutableStateOf(false) }
    // With nothing connected, a saved headset can still be edited; it plays that way next time it connects.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = target?.key ?: picked?.takeIf { it in state.devices }
    // Once the main graph scrolls away, a small copy stays pinned at the top while sliders and filters are edited.
    val scroll = rememberScrollState()
    var graphEnd by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val volume by core.volume.level.collectAsState()
    // Worked out here, above the page, so the main graph and the pinned copy always draw the same thing.
    val profile = editing?.let { state.devices[it] ?: DeviceProfile(name = target?.name.orEmpty()) }
    val view = if (editing != null && profile != null) rememberGraphView(editing, profile) else null
    // What plays: the preset plus bass, treble and dynamic loudness at the current volume.
    val played = remember(profile, volume, state.hearing, state.saved, db, view?.comparing) {
        if (profile == null || view?.comparing == true) EqCurve.FLAT else core.playedCurve(profile, volume)
    }
    // Only a new preset, measurement or A/B switch glides the graph; slider moves follow the finger.
    // The first edit turns a preset into Custom; that switch keeps the key, so the drag isn't slowed either.
    // Picking the Custom chip sets the key itself, so that switch glides like any other preset.
    if (view != null && profile != null && (profile.preset.kind != PresetKind.CUSTOM || view.lastPreset == null)) view.lastPreset = profile.preset
    val glide = Triple(view?.lastPreset, profile?.measurement, view?.comparing)
    val pinned by remember { derivedStateOf { scroll.value > graphEnd } }
    Screen(scroll, overlay = {
        androidx.compose.animation.AnimatedVisibility(
            pinned && view != null,
            Modifier.align(Alignment.TopCenter),
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it },
        ) {
            val p = LocalPalette.current
            Box(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp)
                    .shadow(8.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.14f))
                    .clip(RoundedCornerShape(18.dp)).background(p.surface).border(1.dp, p.line, RoundedCornerShape(18.dp)).padding(10.dp),
            ) { if (view != null) CurveGraph(played, Modifier.fillMaxWidth().height(56.dp), range = view.shownRange, glideKey = glide) }
        }
    }) {
        if (editing == null || profile == null || view == null) {
            Header(S(R.string.tile_eq), S(R.string.no_headset_2))
            Card {
                Sub(S(R.string.connect_a_headset_or_plug_in), maxLines = 3)
                if (state.devices.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Sub(S(R.string.or_edit_a_saved_one_now))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.devices.forEach { (k, d) -> Chip(Labels.of(d.name).ifEmpty { S(R.string.headset) }, false) { picked = k } }
                    }
                }
            }
            return@Screen
        }
        val address = editing
        val offline = target == null
        val hName = Labels.of(profile.name.ifEmpty { target?.name ?: S(R.string.headset) })
        fun update(t: (DeviceProfile) -> DeviceProfile) = core.store.updateDevice(address, t)
        val model = profile.model?.let { db?.find(it, profile.measurement) }
        val shown = core.curveOf(profile.preset, profile)
        var selected by remember(address) { mutableIntStateOf(-1) }
        val history = remember(address) { mutableStateListOf<Pair<EqCurve, PresetRef>>() }
        var lastPush by remember(address) { mutableStateOf(0L) }
        // Every edit becomes the custom curve. Edits close together (a drag, a held stepper) share one undo step.
        fun edit(c: EqCurve) {
            val now = System.currentTimeMillis()
            if (now - lastPush > 700) { history.add(profile.custom to profile.preset); if (history.size > HISTORY) history.removeAt(0) }
            lastPush = now
            update { it.copy(custom = c.sanitized(), preset = PresetRef(PresetKind.CUSTOM)) }
        }

        Header(if (offline) S(R.string.equalizer_not_connected) else S(R.string.tile_eq), hName) {
            InfoButton(S(R.string.tile_eq), S(R.string.eq_explained))
            Toggle(profile.eqEnabled, { on -> update { it.copy(eqEnabled = on) } })
        }
        if (offline) Row(verticalAlignment = Alignment.CenterVertically) {
            Sub(S(R.string.changes_apply_when_it_connects), Modifier.weight(1f).padding(start = 4.dp))
            SmallAction(S(R.string.close), true) { picked = null }
        } else ActiveLine(core, profile.eqEnabled)

        Card(onClick = { searching = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Sub(S(R.string.headphone_model))
                    Text(model?.name ?: S(R.string.not_matched_choose_yours), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = LocalPalette.current.text)
                    if (model != null) Sub(S(R.string.autoeq_measured_by, profile.measurement ?: model.source))
                }
                Icon(R.drawable.ic_search, LocalPalette.current.muted)
            }
            // The same model measured elsewhere often sounds a little different; one tap compares them.
            // The first look reads the other measurements from the app's files, so it happens off the main thread.
            val name = model?.name
            val variants by androidx.compose.runtime.produceState(emptyList<AutoEqEntry>(), name, db) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { name?.let { db?.variants(it) }.orEmpty() }
            }
            if (variants.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    variants.forEachIndexed { i, v ->
                        val source = if (i == 0) null else v.source
                        Chip(if (i == 0) S(R.string.n_1_recommended, v.source) else v.source, profile.measurement == source) {
                            update { it.copy(measurement = source, preset = PresetRef(PresetKind.AUTOEQ, v.name), eqEnabled = true) }
                        }
                    }
                }
            }
        }

        val undo = {
            history.removeLastOrNull()?.let { (custom, preset) -> lastPush = 0L; selected = -1; update { it.copy(custom = custom, preset = preset) } }
            Unit
        }

        val graphShown = if (view.comparing) EqCurve.FLAT else shown
        // With the headroom for the real boost, hearing correction included: exactly what the engine sets.
        val preamp = remember(profile, volume, state.hearing, state.saved, db, view.comparing) { if (view.comparing) 0f else core.output(profile).preamp }
        Card(Modifier.onGloballyPositioned { graphEnd = (it.positionInParent().y + it.size.height).toInt() }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Title(presetLabel(profile.preset, profile), Modifier.weight(1f))
                // The preamp that actually plays: it follows strength, tone, loudness and A/B.
                Sub(S(R.string.preamp_db, fmt(preamp)))
            }
            Spacer(Modifier.height(8.dp))
            EditableGraph(
                // Simple mode shows what you hear; Advanced shows the filters you edit, with their handles.
                curve = if (view.advanced) graphShown else played,
                compare = model?.curve?.takeIf { profile.preset.kind == PresetKind.CUSTOM },
                range = view.shownRange,
                selected = if (view.advanced) selected else -1,
                editable = view.advanced,
                // The dots are what the 40-band processor plays, so strength, bass, treble and loudness move them too.
                applied = if (view.advanced) remember(played) { dev.mainstein.audwyn.audio.Bands.gains(played) } else null,
                glideKey = glide,
                onSelect = { selected = it },
                onEdit = ::edit,
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("20", "100", "1k", "10k", "20k").forEach { Sub(it) }
            }
            if (view.advanced) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(S(R.string.curve), fontSize = 11.sp, color = LocalPalette.current.primary)
                Text(S(R.string.what_the_band_processor_plays), fontSize = 11.sp, color = LocalPalette.current.muted)
                if (profile.preset.kind == PresetKind.CUSTOM && model != null) Text(S(R.string.model), fontSize = 11.sp, color = LocalPalette.current.accent)
            }
            Spacer(Modifier.height(10.dp))
            PresetChips(profile, compact = true, saved = remember(state.saved) { state.saved.keys.toList() }) { ref -> view.lastPreset = ref; update { it.copy(preset = ref, eqEnabled = true) } }
            if (profile.preset.kind != PresetKind.FLAT) {
                val pct = Math.round(profile.strength * 100)
                LabeledSlider(S(R.string.strength), "$pct%", profile.strength) { f ->
                    val v = (Math.round(f * 20) / 20f).coerceIn(0f, 1f)
                    if (v != profile.strength) update { it.copy(strength = v) }
                }
            }
            Spacer(Modifier.height(10.dp))
            CompareRow(core, profile.eqEnabled && !offline) { view.comparing = it }
        }

        // Below the graph, one section at a time keeps the screen short.
        var section by rememberSaveable(address) { mutableIntStateOf(0) }
        Segmented(listOf(Segment(S(R.string.adjust), null, 0), Segment(S(R.string.tone), null, 1), Segment(S(R.string.presets_tab), null, 2), Segment(S(R.string.apps), null, 3)), section) { section = it as Int }

        when (section) {
            0 -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Sub(if (view.advanced) S(R.string.parametric_filters) else S(R.string.n_10_bands), Modifier.weight(1f))
                    Chip(S(R.string.simple), !view.advanced) { view.advanced = false; selected = -1 }
                    Spacer(Modifier.width(6.dp))
                    Chip(S(R.string.advanced), view.advanced) { view.advanced = true; selected = -1 }
                }
                if (!view.advanced) {
                    BandsCard(shown, exact = GraphicEq.exact(shown) != null, canUndo = history.isNotEmpty(), onUndo = undo) { gains ->
                        edit(GraphicEq.curve(gains, shown.preamp.coerceAtMost(0f)))
                    }
                } else {
                    Card {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Sub(S(R.string.graph_scale), Modifier.weight(1f))
                            RANGES.forEach { r -> Chip("±${r.toInt()} dB", view.range == r) { view.range = r } }
                        }
                        Sub(S(R.string.drag_a_point_on_the_graph), Modifier.padding(top = 8.dp), maxLines = 2)
                    }
                    FilterList(
                        curve = shown,
                        range = view.range,
                        selected = selected,
                        onSelect = { selected = it },
                        canUndo = history.isNotEmpty(),
                        onUndo = undo,
                        onEdit = ::edit,
                    )
                }
            }
            1 -> {
                ToneCard(profile, onLoudness = { on -> update { it.copy(loudness = on) } }, onBalance = { b -> update { it.copy(balance = b) } }) { bass, treble -> update { it.copy(bass = bass, treble = treble) } }
                if ((profile.hearing ?: state.hearing).isValid) {
                    Card(padding = 0.dp) {
                        ListRow(S(R.string.personal_hearing_correction), if (profile.hearing != null) S(R.string.from_this_headset_s_hearing_test) else S(R.string.from_your_hearing_test_applied_per)) {
                            Toggle(profile.hearingCorrection, { on -> update { it.copy(hearingCorrection = on) } })
                        }
                    }
                }
                MonoAudioRow()
                Card(padding = 0.dp) {
                    ListRow(S(R.string.volume_when_it_connects), S(R.string.sets_the_media_volume_as_soon)) {}
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf<Int?>(null, 20, 30, 40, 50, 60).forEach { v ->
                            Chip(v?.let { "$it%" } ?: S(R.string.leave), profile.connectVolume == v) { update { it.copy(connectVolume = v) } }
                        }
                    }
                }
            }
            3 -> PerAppSection(core)
            else -> {
                TemplatesCard(model) { c -> edit(c) }
                SavedCard(core, address, profile, shown) { ref -> view.lastPreset = ref; update { it.copy(preset = ref, eqEnabled = true) } }
                ShareCard(hName, core.effectiveCurve(profile), profileText = {
                    EqText.profileText(hName, model?.name, presetLabel(profile.preset, profile), profile.bass, profile.treble, profile.balance, core.effectiveCurve(profile))
                }) { imported -> update { it.copy(custom = imported, preset = PresetRef(PresetKind.CUSTOM), eqEnabled = true) } }
            }
        }
    }
    if (searching) {
        // The name of the headset being edited, connected or not.
        val editingName = (target?.key ?: picked)?.let { k -> state.devices[k]?.name?.ifEmpty { null } } ?: target?.name.orEmpty()
        ModelSearch(core, editingName, onDismiss = { searching = false }) { entry ->
            searching = false
            val address = core.target.value?.key ?: picked ?: return@ModelSearch
            core.store.updateDevice(address) { it.copy(model = entry.name, measurement = null, preset = PresetRef(PresetKind.AUTOEQ, entry.name), custom = entry.curve, eqEnabled = true) }
        }
    }
}

/** Response graph with a handle per filter. Tap a handle to select it; drag to move its frequency (x) and gain (y). */
@Composable
private fun EditableGraph(curve: EqCurve, compare: EqCurve?, range: Float, selected: Int, editable: Boolean, applied: FloatArray? = null, glideKey: Any? = null, onSelect: (Int) -> Unit, onEdit: (EqCurve) -> Unit) {
    val p = LocalPalette.current
    val current by rememberUpdatedState(curve)
    val rangeNow by rememberUpdatedState(range)
    val select by rememberUpdatedState(onSelect)
    // The gesture handlers live across recompositions: they must call the latest edit, not the first one.
    val edit by rememberUpdatedState(onEdit)
    var active by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxWidth().height(200.dp)) {
        CurveGraph(curve, Modifier.matchParentSize(), compare = compare, range = range, grid = true, applied = applied, glideKey = glideKey)
        // dB scale along the left edge (the curve spans 90% of the half height).
        Column(Modifier.matchParentSize().padding(vertical = 4.dp), verticalArrangement = Arrangement.SpaceBetween) {
            listOf("+${range.toInt()}", "0", "-${range.toInt()}").forEach { Text(it, fontSize = 9.sp, color = p.muted.copy(alpha = 0.8f)) }
        }
        // While a point is dragged the finger hides it: show its values in the corner.
        curve.filters.getOrNull(active)?.let { f ->
            Text(
                "${hz(f.freq)} · ${fmt(f.gain)} dB · Q ${"%.2f".format(Locale.ROOT, f.q)}",
                Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(10.dp)).background(p.primary).padding(horizontal = 10.dp, vertical = 5.dp),
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.onPrimary,
            )
        }
        if (!editable) return@Box
        Canvas(
            Modifier.matchParentSize()
                .pointerInput(Unit) {
                    fun fx(f: Float) = (log10(f / 20.0) / 3.0 * size.width).toFloat()
                    fun gy(g: Float) = size.height / 2 - g.coerceIn(-rangeNow, rangeNow) / rangeNow * (size.height / 2) * 0.9f
                    detectTapGestures { o ->
                        val hit = current.filters.indices.minByOrNull { i -> val f = current.filters[i]; hypot(fx(f.freq) - o.x, gy(f.gain) - o.y) }
                            ?.takeIf { i -> val f = current.filters[i]; hypot(fx(f.freq) - o.x, gy(f.gain) - o.y) < 32.dp.toPx() } ?: -1
                        select(hit)
                    }
                }
                .pointerInput(Unit) {
                    fun fx(f: Float) = (log10(f / 20.0) / 3.0 * size.width).toFloat()
                    fun gy(g: Float) = size.height / 2 - g.coerceIn(-rangeNow, rangeNow) / rangeNow * (size.height / 2) * 0.9f
                    detectDragGestures(
                        onDragStart = { o ->
                            active = current.filters.indices.minByOrNull { i -> val f = current.filters[i]; hypot(fx(f.freq) - o.x, gy(f.gain) - o.y) }
                                ?.takeIf { i -> val f = current.filters[i]; hypot(fx(f.freq) - o.x, gy(f.gain) - o.y) < 48.dp.toPx() } ?: -1
                            if (active >= 0) select(active)
                        },
                        onDragEnd = { active = -1 },
                        onDragCancel = { active = -1 },
                    ) { change, _ ->
                        val i = active
                        if (i < 0 || i >= current.filters.size) return@detectDragGestures
                        change.consume()
                        val r = rangeNow
                        val x = change.position.x.coerceIn(0f, size.width.toFloat())
                        val y = change.position.y.coerceIn(0f, size.height.toFloat())
                        val freq = (20.0 * 1000.0.pow(x / size.width.toDouble())).toFloat()
                        val gain = ((size.height / 2 - y) / (size.height / 2 * 0.9f) * r).coerceIn(-r, r)
                        val f = current.filters[i]
                        val g = if (f.type == FilterType.PEAK || abs(gain) > 0.05f) gain else f.gain
                        edit(current.copy(filters = current.filters.toMutableList().also { it[i] = f.copy(freq = freq.roundToInt().toFloat(), gain = EqEdit.round1(g)).sanitized() }))
                    }
                },
        ) {
            fun fx(f: Float) = (log10(f / 20.0) / 3.0 * size.width).toFloat()
            fun gy(g: Float) = size.height / 2 - g.coerceIn(-range, range) / range * (size.height / 2) * 0.9f
            // The selected filter's own contribution, so its shape is visible inside the sum.
            curve.filters.getOrNull(selected)?.takeIf { it.on }?.let { f ->
                val path = Path()
                for (k in 0..96) {
                    val hz = 20.0 * 1000.0.pow(k / 96.0)
                    val x = k / 96f * size.width
                    val y = gy(f.responseDb(hz).toFloat())
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, p.primary.copy(alpha = 0.45f), style = Stroke(1.5.dp.toPx()))
            }
            curve.filters.forEachIndexed { i, f ->
                val c = Offset(fx(f.freq), gy(f.gain))
                val big = i == active || i == selected
                drawCircle(p.surface, (if (big) 11 else 8).dp.toPx(), c)
                drawCircle(if (f.on) p.primary else p.muted, (if (big) 8 else 6).dp.toPx(), c)
                if (i == selected) drawCircle(p.primary, 14.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

@Composable
private fun FilterList(
    curve: EqCurve, range: Float, selected: Int, onSelect: (Int) -> Unit,
    canUndo: Boolean, onUndo: () -> Unit, onEdit: (EqCurve) -> Unit,
) {
    val p = LocalPalette.current
    Card(padding = 0.dp) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Title(S(R.string.custom_eq_filters, curve.filters.size), Modifier.weight(1f))
            if (curve.filters.size < EqCurve.MAX_FILTERS) {
                Box(Modifier.clip(RoundedCornerShape(10.dp)).background(p.soft).clickable {
                    val f = EqFilter(FilterType.PEAK, 1000f, 0f, 1f)
                    onEdit(curve.copy(filters = curve.filters + f))
                    onSelect(curve.filters.size)
                }.padding(6.dp)) { Icon(R.drawable.ic_add, p.primary, 18.dp, S(R.string.add_filter)) }
            }
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextAction(S(R.string.undo), canUndo, onUndo)
            TextAction(S(R.string.sort_by_frequency), curve.filters.size > 1) { onSelect(-1); onEdit(EqEdit.sortByFreq(curve)) }
            val undoBar = LocalUndo.current
            TextAction(S(R.string.clear), curve.filters.isNotEmpty() || curve.preamp != 0f) { onSelect(-1); onEdit(EqCurve.FLAT); undoBar.show(S(R.string.cleared_all_filters), onUndo) }
        }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
            FineControl(
                label = S(R.string.preamp), text = "%.1f".format(Locale.ROOT, curve.preamp), unit = "dB",
                fraction = (curve.preamp + EqFilter.MAX_GAIN) / EqFilter.MAX_GAIN, signed = true,
                onStep = { d -> onEdit(curve.copy(preamp = EqEdit.stepPreamp(curve.preamp, d))) },
                onTyped = { v -> onEdit(curve.copy(preamp = EqEdit.round1(v).coerceIn(-EqFilter.MAX_GAIN, 0f))) },
                onSlide = { v -> onEdit(curve.copy(preamp = EqEdit.round1(v * EqFilter.MAX_GAIN - EqFilter.MAX_GAIN))) },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sub(S(R.string.audwyn_adds_more_headroom_on_its), Modifier.weight(1f), maxLines = 2)
                TextAction(S(R.string.auto), true) { onEdit(curve.copy(preamp = EqEdit.autoPreamp(curve))) }
            }
        }
        curve.filters.forEachIndexed { i, f ->
            fun set(nf: EqFilter) = onEdit(curve.copy(filters = curve.filters.toMutableList().also { it[i] = nf.sanitized() }))
            val open = selected == i
            Column(Modifier.fillMaxWidth().background(if (open) p.bg else p.surface)) {
                Row(
                    Modifier.fillMaxWidth().clickable { onSelect(if (open) -1 else i) }.padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Tag(when (f.type) { FilterType.PEAK -> "PK"; FilterType.LOW_SHELF -> "LS"; FilterType.HIGH_SHELF -> "HS" })
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${hz(f.freq)}  ·  ${fmt(f.gain)} dB  ·  Q ${"%.2f".format(Locale.ROOT, f.q)}" + if (f.on) "" else "  ·  " + S(R.string.filter_off),
                        Modifier.weight(1f), fontSize = 13.sp, color = if (f.on) p.text else p.muted,
                    )
                    Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        onSelect(-1); onEdit(curve.copy(filters = curve.filters.filterIndexed { j, _ -> j != i }))
                    }.padding(4.dp)) { Icon(R.drawable.ic_trash, p.muted, 18.dp, S(R.string.remove_filter)) }
                }
                if (open) {
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip(S(R.string.peak), f.type == FilterType.PEAK) { set(f.copy(type = FilterType.PEAK)) }
                            Chip(S(R.string.low_shelf), f.type == FilterType.LOW_SHELF) { set(f.copy(type = FilterType.LOW_SHELF)) }
                            Chip(S(R.string.high_shelf), f.type == FilterType.HIGH_SHELF) { set(f.copy(type = FilterType.HIGH_SHELF)) }
                        }
                        FineControl(
                            label = S(R.string.frequency), text = f.freq.roundToInt().toString(), unit = "Hz",
                            fraction = (log10(f.freq / 20.0) / 3.0).toFloat(), allowKilo = true,
                            onStep = { d -> set(f.copy(freq = EqEdit.stepFreq(f.freq, d))) },
                            onTyped = { v -> set(f.copy(freq = v.roundToInt().toFloat())) },
                            onSlide = { v -> set(f.copy(freq = (20.0 * 1000.0.pow(v.toDouble())).roundToInt().toFloat())) },
                        )
                        FineControl(
                            label = S(R.string.gain), text = "%.1f".format(Locale.ROOT, f.gain), unit = "dB",
                            fraction = (f.gain + range) / (2 * range), signed = true,
                            onStep = { d -> set(f.copy(gain = EqEdit.stepGain(f.gain, d))) },
                            onTyped = { v -> set(f.copy(gain = EqEdit.round1(v))) },
                            onSlide = { v -> set(f.copy(gain = EqEdit.round1(v * 2 * range - range))) },
                        )
                        FineControl(
                            label = "Q", text = "%.2f".format(Locale.ROOT, f.q), unit = "",
                            fraction = (log10(f.q / EqFilter.MIN_Q.toDouble()) / log10(EqFilter.MAX_Q / EqFilter.MIN_Q.toDouble())).toFloat(),
                            onStep = { d -> set(f.copy(q = EqEdit.stepQ(f.q, d))) },
                            onTyped = { v -> set(f.copy(q = v)) },
                            onSlide = { v -> set(f.copy(q = ((EqFilter.MIN_Q * (EqFilter.MAX_Q / EqFilter.MIN_Q).toDouble().pow(v.toDouble())) * 100).roundToInt() / 100f)) },
                        )
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Sub(if (f.type == FilterType.PEAK) S(R.string.about_octaves_wide, "%.2f".format(Locale.ROOT, EqEdit.octaves(f.q))) else S(R.string.shelf_slope_from_q), Modifier.weight(1f))
                            Sub(S(R.string.on), Modifier.padding(end = 8.dp))
                            Toggle(f.on, { on -> set(f.copy(on = on)) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Text(
        text,
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) p.primary else p.line, maxLines = 1,
    )
}

/** A value with a slider for coarse moves, −/+ for the smallest step (hold to repeat) and a field to type it exactly. */
@Composable
private fun FineControl(
    label: String, text: String, unit: String, fraction: Float,
    onStep: (Int) -> Unit, onTyped: (Float) -> Unit, onSlide: (Float) -> Unit,
    allowKilo: Boolean = false, signed: Boolean = false,
) {
    val p = LocalPalette.current
    Column(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Sub(label, Modifier.weight(1f))
            StepButton("−", S(R.string.decrease_1, label)) { onStep(-1) }
            NumberField(text, unit, label, allowKilo, signed, onTyped)
            StepButton("+", S(R.string.increase_1, label)) { onStep(1) }
        }
        Slider(
            fraction.coerceIn(0f, 1f), onSlide, Modifier.fillMaxWidth().height(30.dp),
            colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
        )
    }
}

@Composable
private fun StepButton(sign: String, description: String, onStep: () -> Unit) {
    val p = LocalPalette.current
    val step by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(p.soft)
            .semantics { contentDescription = description; role = Role.Button; onClick { step(); true } }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    step()
                    val repeat = scope.launch { delay(450); while (isActive) { step(); delay(70) } }
                    tryAwaitRelease()
                    repeat.cancel()
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(sign, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.primary) }
}

@Composable
private fun NumberField(text: String, unit: String, label: String, allowKilo: Boolean, signed: Boolean, onTyped: (Float) -> Unit) {
    val p = LocalPalette.current
    var draft by remember(text) { mutableStateOf(text) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun commit() {
        EqEdit.parse(draft, allowKilo)?.let(onTyped)
        draft = text
    }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.padding(horizontal = 6.dp).width(96.dp).clip(shape).border(1.dp, if (focused) p.primary else p.line, shape)
            .background(p.surface).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            draft, { if (it.length <= 10) draft = it },
            Modifier.weight(1f).onFocusChanged { if (focused && !it.isFocused) commit(); focused = it.isFocused }.semantics { contentDescription = label },
            singleLine = true,
            textStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text, textAlign = TextAlign.End),
            // The decimal keypad has no minus sign on many keyboards, so signed values use the full keyboard.
            keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commit(); focus.clearFocus() }),
            cursorBrush = SolidColor(p.primary),
        )
        if (unit.isNotEmpty()) Text(" $unit", fontSize = 12.sp, color = p.muted)
    }
}

private val TONES = listOf("Neutral" to (0f to 0f), "Warm" to (3f to -2f), "Bright" to (0f to 3f), "Less bass" to (-4f to 0f), "More bass" to (4f to 0f))

@Composable
private fun ToneCard(profile: DeviceProfile, onLoudness: (Boolean) -> Unit, onBalance: (Float) -> Unit, onChange: (Float, Float) -> Unit) {
    Card {
        Title(S(R.string.bass_treble_and_balance))
        Sub(S(R.string.added_on_top_of_the_preset))
        Spacer(Modifier.height(6.dp))
        fun frac(v: Float) = (v + Tone.RANGE) / (2 * Tone.RANGE)
        fun value(f: Float) = (Math.round((f * 2 * Tone.RANGE - Tone.RANGE) * 2) / 2f).coerceIn(-Tone.RANGE, Tone.RANGE)
        LabeledSlider(S(R.string.bass), "${fmt(profile.bass)} dB", frac(profile.bass)) { onChange(value(it), profile.treble) }
        LabeledSlider(S(R.string.treble), "${fmt(profile.treble)} dB", frac(profile.treble)) { onChange(profile.bass, value(it)) }
        val bal = AppState.BALANCE
        TickAtZero(profile.balance)
        LabeledSlider(
            S(R.string.balance),
            when { profile.balance > 0f -> S(R.string.right_1, fmt(profile.balance)); profile.balance < 0f -> S(R.string.left_1, fmt(-profile.balance)); else -> S(R.string.centre) },
            (profile.balance + bal) / (2 * bal),
        ) { f -> onBalance((Math.round((f * 2 * bal - bal) * 2) / 2f).coerceIn(-bal, bal)) }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TONES.forEach { (name, v) -> Chip(Labels.of(name), profile.bass == v.first && profile.treble == v.second) { onChange(v.first, v.second) } }
        }
        Spacer(Modifier.height(4.dp))
        ListRow(S(R.string.dynamic_loudness), S(R.string.more_bass_as_you_turn_the), padding = 0.dp) {
            Toggle(profile.loudness, onLoudness)
        }
    }
}

@Composable
private fun ShareCard(name: String, curve: EqCurve, profileText: () -> String, onImport: (EqCurve) -> Unit) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    fun import(text: String?) {
        val c = text?.let { EqText.parse(it) }
        message = if (c == null) S(R.string.no_eq_found_use_an_equalizer) else S(R.string.imported_filters_as_your_custom_curve, c.filters.size)
        if (c != null) onImport(c)
    }
    val scope = rememberCoroutineScope()
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Cloud providers can be slow: read off the main thread.
        scope.launch { val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(EqText.MAX_CHARS + 1)
                var n = 0
                while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                if (n > EqText.MAX_CHARS) null else buf.decodeToString(0, n)
            }
        }.getOrNull() }
        import(text) }
    }
    fun share(subject: String, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        runCatching { context.startActivity(Intent.createChooser(send, S(R.string.export_eq))) }
    }
    Card {
        Title(S(R.string.import_and_export))
        Sub(S(R.string.parametric_eq_text_works_with_equalizer), maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(S(R.string.parametric)) { share(S(R.string.eq_parametric, name), EqText.toParametric(curve)) }
            SecondaryButton(S(R.string.graphiceq)) { share(S(R.string.eq_graphiceq, name), EqText.toGraphic(curve)) }
            SecondaryButton(S(R.string.profile)) { share(S(R.string.sound_profile, name), profileText()) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(S(R.string.import_file)) { runCatching { open.launch(arrayOf("text/*", "application/octet-stream")) } }
            SecondaryButton(S(R.string.paste)) {
                val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                import(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.take(EqText.MAX_CHARS + 1))
            }
        }
        message?.let { Sub(it, Modifier.padding(top = 8.dp), maxLines = 2) }
    }
}

@Composable
fun LabeledSlider(label: String, value: String, fraction: Float, onChange: (Float) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Sub(label, Modifier.width(76.dp))
        Slider(
            fraction.coerceIn(0f, 1f), onChange, Modifier.weight(1f).height(32.dp),
            colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
        )
        Text(value, Modifier.width(72.dp).padding(start = 8.dp), fontSize = 12.sp, color = p.text)
    }
}

/** What a search found, with the brand it was for: the results stay up a moment while the next name is typed. */
private class ModelHits(val exact: List<AutoEqEntry>, val ofBrand: List<AutoEqEntry>, val brand: String)

@Composable
private fun ModelSearch(core: Core, name: String, onDismiss: () -> Unit, onPick: (AutoEqEntry) -> Unit) {
    val p = LocalPalette.current
    val db by core.db.collectAsState()
    var query by remember { mutableStateOf(dev.mainstein.audwyn.data.cleanName(name)) }
    var form by remember { mutableStateOf<dev.mainstein.audwyn.data.Form?>(null) }
    // Six thousand names per letter typed: searched off the main thread, once the typing pauses.
    var found by remember { mutableStateOf<ModelHits?>(null) }
    // Nothing for the full name: offer the brand's models (its first word) instead of an empty list.
    LaunchedEffect(query, db, form) {
        val brand = query.trim().substringBefore(' ')
        val d = db ?: return@LaunchedEffect
        if (found != null) delay(100)
        found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val hits = d.search(query, form = form)
            ModelHits(hits, if (hits.isEmpty() && brand.length >= 2 && brand != query.trim()) d.search(brand, form = form) else emptyList(), brand)
        }
    }
    val results = found?.exact.orEmpty()
    val fallback = found?.ofBrand.orEmpty()
    Sheet(onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            Title(S(R.string.find_your_headphones))
            Sub(S(R.string.models_measured_by_the_autoeq_project, db?.entries?.size ?: 0))
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.bg).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(R.drawable.ic_search, p.muted, 18.dp)
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    query, { query = it.take(80) }, Modifier.weight(1f), singleLine = true,
                    textStyle = TextStyle(color = p.text, fontSize = 15.sp), cursorBrush = SolidColor(p.primary),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(S(R.string.all), form == null) { form = null }
                listOf(dev.mainstein.audwyn.data.Form.IN_EAR to S(R.string.in_ear), dev.mainstein.audwyn.data.Form.EARBUD to S(R.string.earbud), dev.mainstein.audwyn.data.Form.OVER_EAR to S(R.string.over_ear))
                    .forEach { (f, label) -> Chip(label, form == f) { form = f } }
            }
            val shownList = results.ifEmpty { fallback }
            if (results.isEmpty() && fallback.isNotEmpty()) Sub(S(R.string.no_exact_match_models_from, found?.brand.orEmpty()), Modifier.padding(start = 8.dp, top = 8.dp))
            if (shownList.size >= 60) Sub(S(R.string.showing_the_first_type_more_of), Modifier.padding(start = 8.dp, top = 6.dp), maxLines = 2)
            Spacer(Modifier.height(4.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(shownList, key = { it.name }) { e ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(e) }.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(e.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text)
                        Sub("${e.source} · ${e.form.name.lowercase().replace('_', '-')}")
                    }
                }
            }
            if (found != null && shownList.isEmpty()) Sub(S(R.string.no_match_try_the_brand_or), Modifier.padding(8.dp))
        }
    }
}

fun fmt(v: Float): String = (if (v > 0) "+" else "") + "%.1f".format(Locale.ROOT, v)
fun hz(f: Float): String = if (f >= 1000) "%.1f kHz".format(Locale.ROOT, f / 1000f).replace(".0 kHz", " kHz") else "${f.toInt()} Hz"

/** The simple editor: ten vertical sliders, one per octave. Drag to set, double tap to reset a band. */
@Composable
private fun BandsCard(curve: EqCurve, exact: Boolean, canUndo: Boolean, onUndo: () -> Unit, onChange: (FloatArray) -> Unit) {
    val p = LocalPalette.current
    val gains = remember(curve) { GraphicEq.gainsOf(curve) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(S(R.string.band_eq), Modifier.weight(1f))
            SmallAction(S(R.string.undo), canUndo, onUndo)
            val undoBar = LocalUndo.current
            SmallAction(S(R.string.reset), gains.any { it != 0f }) { onChange(FloatArray(GraphicEq.FREQS.size)); undoBar.show(S(R.string.reset_the_bands), onUndo) }
        }
        Sub(
            if (exact) S(R.string.drag_a_band_up_or_down)
            else S(R.string.showing_the_current_curve_as_bands),
            maxLines = 2,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            GraphicEq.FREQS.indices.forEach { i ->
                BandSlider(GraphicEq.LABELS[i], gains[i], Modifier.weight(1f)) { v ->
                    onChange(gains.copyOf().also { it[i] = v })
                }
            }
        }
    }
}

@Composable
private fun SmallAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Text(
        text,
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) p.primary else p.line,
    )
}

@Composable
private fun BandSlider(label: String, value: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    val p = LocalPalette.current
    val change by rememberUpdatedState(onChange)
    val r = GraphicEq.RANGE
    TickAtZero(value)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (value == 0f) "0" else fmt(value).removeSuffix(".0"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (value == 0f) p.muted else p.primary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Canvas(
            Modifier.width(30.dp).height(168.dp)
                .semantics {
                    contentDescription = S(R.string.hertz_band, label)
                    stateDescription = "${fmt(value)} dB"
                    progressBarRangeInfo = ProgressBarRangeInfo(value, -r..r, steps = 47)
                    setProgress { v -> change(GraphicEq.snap(v)); true }
                }
                .pointerInput(Unit) {
                    fun at(y: Float) = GraphicEq.snap(((size.height / 2f - y) / (size.height / 2f - 12.dp.toPx())) * r)
                    detectTapGestures(onDoubleTap = { change(0f) }, onTap = { o -> change(at(o.y)) })
                }
                .pointerInput(Unit) {
                    fun at(y: Float) = GraphicEq.snap(((size.height / 2f - y) / (size.height / 2f - 12.dp.toPx())) * r)
                    detectVerticalDragGestures { c, _ -> c.consume(); change(at(c.position.y)) }
                },
        ) {
            val cx = size.width / 2
            val pad = 12.dp.toPx()
            val mid = size.height / 2
            fun y(v: Float) = mid - v / r * (mid - pad)
            val track = 4.dp.toPx()
            drawRoundRect(p.line, Offset(cx - track / 2, pad), androidx.compose.ui.geometry.Size(track, size.height - 2 * pad), CornerRadius(track))
            drawLine(p.muted.copy(alpha = 0.5f), Offset(cx - 8.dp.toPx(), mid), Offset(cx + 8.dp.toPx(), mid), 1.dp.toPx())
            val vy = y(value)
            drawRoundRect(p.primary, Offset(cx - track / 2, minOf(vy, mid)), androidx.compose.ui.geometry.Size(track, abs(vy - mid)), CornerRadius(track))
            drawCircle(p.surface, 10.dp.toPx(), Offset(cx, vy))
            drawCircle(p.primary, 7.dp.toPx(), Offset(cx, vy))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 10.sp, color = p.muted, maxLines = 1)
    }
}

/** Ready-made starting points, each with a preview of its shape. Picking one replaces the custom curve (Undo restores it). */
@Composable
private fun TemplatesCard(model: Entry?, onPick: (EqCurve) -> Unit) {
    val p = LocalPalette.current
    val items = remember(model) { buildList {
        model?.let { add(S(R.string.recommended) to it.curve) }
        GraphicEq.TEMPLATES.forEach { (name, g) -> add(Labels.of(name) to GraphicEq.curve(g, -(g.maxOrNull() ?: 0f).coerceAtLeast(0f))) }
    } }
    Card(padding = 0.dp) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
            Title(S(R.string.templates))
            Sub(S(R.string.start_from_one_then_adjust_the), maxLines = 2)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { (name, c) ->
                Column(
                    Modifier.width(118.dp).clip(RoundedCornerShape(14.dp)).background(p.bg)
                        .clickable(role = Role.Button) { onPick(c) }.padding(10.dp),
                ) {
                    CurveGraph(c, Modifier.fillMaxWidth().height(40.dp), range = GraphicEq.RANGE)
                    Spacer(Modifier.height(6.dp))
                    Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1)
                }
            }
        }
    }
}

/** Hold to hear the music without any EQ, at the same volume steps, then let go to hear it back. */
@Composable
private fun CompareRow(core: Core, enabled: Boolean, onHeld: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { core.bypass = false } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.clip(RoundedCornerShape(12.dp)).background(if (held) p.primary else p.soft)
                .semantics { contentDescription = S(R.string.hold_to_hear_without_eq); role = Role.Button }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(onPress = {
                        held = true; core.bypass = true; onHeld(true)
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        try { tryAwaitRelease() } finally { held = false; core.bypass = false; onHeld(false) }
                    })
                }
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) { Text(if (held) S(R.string.eq_off) else S(R.string.hold_a_b), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (held) p.onPrimary else p.primary) }
        Sub(
            S(R.string.the_eq_turns_the_volume_down),
            Modifier.padding(start = 10.dp).weight(1f), maxLines = 3,
        )
    }
}

/** The user's own named curves: save the current sound, pick one back, delete it. Shared by every headset. */
@Composable
private fun SavedCard(core: Core, address: String, profile: DeviceProfile, current: EqCurve, onPick: (PresetRef) -> Unit) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val chosen = profile.preset.takeIf { it.kind == PresetKind.SAVED }?.name
    val undoBar = LocalUndo.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(S(R.string.my_presets), Modifier.weight(1f))
            if (chosen != null) SmallAction(S(R.string.delete), true) {
                val before = core.store.state.value
                undoBar.show(S(R.string.deleted_1, chosen)) {
                    // Puts back the preset and what pointed at it; anything changed since stays.
                    core.store.update { s ->
                        val gone = PresetRef(PresetKind.SAVED, chosen)
                        val curve = before.saved[chosen] ?: return@update s
                        s.copy(
                            saved = if (chosen in s.saved) s.saved else s.saved + (chosen to curve),
                            devices = s.devices.mapValues { (k, d) ->
                                val old = before.devices[k] ?: return@mapValues d
                                val back = old.preset == gone && d.preset == PresetRef(PresetKind.CUSTOM) && d.custom == curve
                                d.copy(
                                    preset = if (back) gone else d.preset,
                                    custom = if (back) old.custom else d.custom,
                                    appPresets = d.appPresets.mapValues { (app, r) -> if (old.appPresets[app] == gone && r == PresetRef(PresetKind.CUSTOM)) gone else r },
                                )
                            },
                        )
                    }
                }
                // Every headset or app still pointing at it keeps the sound, as its custom curve.
                core.store.update { s ->
                    val curve = s.saved[chosen] ?: current
                    val gone = PresetRef(PresetKind.SAVED, chosen)
                    s.copy(
                        saved = s.saved - chosen,
                        devices = s.devices.mapValues { (_, d) ->
                            d.copy(
                                preset = if (d.preset == gone) PresetRef(PresetKind.CUSTOM) else d.preset,
                                custom = if (d.preset == gone) curve else d.custom,
                                appPresets = d.appPresets.mapValues { (_, r) -> if (r == gone) PresetRef(PresetKind.CUSTOM) else r },
                            )
                        },
                    )
                }
            }
            // When the list is full, a new name can't be added but an existing one can still be replaced.
            SmallAction(if (naming) S(R.string.cancel) else S(R.string.save_current), true) { naming = !naming; name = chosen.orEmpty() }
        }
        if (state.saved.isEmpty()) Sub(S(R.string.save_the_sound_you_hear_now), maxLines = 3)
        else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.saved.keys.forEach { n -> Chip(n, chosen == n) { onPick(PresetRef(PresetKind.SAVED, n)) } }
        }
        if (naming) {
            if (state.saved.size >= AppState.MAX_SAVED) Sub(S(R.string.presets_is_the_limit_type_an, AppState.MAX_SAVED), Modifier.padding(top = 8.dp), maxLines = 2)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    name, { name = it.take(AppState.MAX_NAME) }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text(S(R.string.name)) },
                )
                val clean = name.trim()
                val full = state.saved.size >= AppState.MAX_SAVED && clean !in state.saved
                // Bass, treble and balance stay separate settings on top, so a saved curve never loses filters to them.
                PrimaryButton(if (clean in state.saved) S(R.string.replace) else S(R.string.save), enabled = clean.isNotEmpty() && !full) {
                    core.store.update { it.copy(saved = it.saved + (clean to current.sanitized())) }
                    core.store.updateDevice(address) { it.copy(preset = PresetRef(PresetKind.SAVED, clean)) }
                    naming = false
                }
            }
        }
    }
}

/** Answers "is the EQ working right now?": which players it is attached to. */
@Composable
private fun ActiveLine(core: Core, enabled: Boolean) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val attached by core.engine.attached.collectAsState()
    val names = remember(attached) {
        attached.map { pkg ->
            if (pkg == null) S(R.string.all_apps) else runCatching {
                context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }
    }
    val text = when {
        !enabled -> S(R.string.eq_is_off_for_this_headset)
        names.isEmpty() -> S(R.string.waiting_for_a_player_start_music)
        else -> names.take(3).joinToString(", ").let { shown -> S(R.string.active_in, if (names.size > 3) S(R.string.and_more, shown, names.size - 3) else shown) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(if (enabled && names.isNotEmpty()) p.accent else p.line))
        Sub(text, Modifier.padding(start = 8.dp), maxLines = 2)
    }
}

