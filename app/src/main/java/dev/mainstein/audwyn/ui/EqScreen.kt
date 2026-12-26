package dev.mainstein.audwyn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqEdit
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.GraphicEq
import dev.mainstein.audwyn.audio.Tilt
import dev.mainstein.audwyn.audio.Tone
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.AutoEqEntry
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import java.util.Locale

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
    // The headset whose model is being looked for: another one can connect meanwhile.
    var searching by remember { mutableStateOf<String?>(null) }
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
    // The filter handles belong to the advanced view.
    androidx.compose.runtime.LaunchedEffect(state.basic, view) { if (state.basic) view?.advanced = false }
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
                Sub(S(R.string.connect_a_headset_or_plug_in))
                if (state.devices.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Sub(S(R.string.or_edit_a_saved_one_now))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.devices.forEach { (k, d) -> Chip(Labels.of(d, S(R.string.headset)), false) { picked = k } }
                    }
                }
            }
            return@Screen
        }
        val address = editing
        val offline = target == null
        val hName = Labels.of(profile, target?.name ?: S(R.string.headset))
        // Shared texts carry the headset's own name, never the user's private one.
        val shareName = Labels.of(profile.name.ifEmpty { target?.name ?: S(R.string.headset) })
        fun update(t: (DeviceProfile) -> DeviceProfile) = core.store.updateDevice(address, t)
        val model = profile.model?.let { db?.find(it, profile.measurement) }
        val shown = core.curveOf(profile.preset, profile)
        var selected by remember(address) { mutableIntStateOf(-1) }
        val history = remember(address) { mutableStateListOf<Pair<EqCurve, PresetRef>>() }
        var lastPush by remember(address) { mutableStateOf(0L) }
        // Every edit becomes the custom curve. A drag or a held stepper is one undo step; a larger change is always one of its own.
        fun edit(c: EqCurve) {
            val now = dev.mainstein.audwyn.bt.monotonicMs()
            // From the store: two edits can come before the page is drawn again, as when Clear first takes over a typed number.
            val old = core.store.state.value.devices[address] ?: profile
            if (now - lastPush > 700 || !EqEdit.slight(core.curveOf(old.preset, old), c)) {
                history.add(old.custom to old.preset)
                if (history.size > HISTORY) history.removeAt(0)
            }
            lastPush = now
            update { it.copy(custom = c.sanitized(), preset = PresetRef(PresetKind.CUSTOM)) }
        }
        // A whole curve picked from a list or a file plays at once, like any other preset.
        fun take(c: EqCurve) { edit(c); update { it.copy(eqEnabled = true) } }

        Header(if (offline) S(R.string.equalizer_not_connected) else S(R.string.tile_eq), hName) {
            InfoButton(S(R.string.tile_eq), S(R.string.eq_explained))
            Toggle(profile.eqEnabled, { on -> update { it.copy(eqEnabled = on) } }, label = S(R.string.tile_eq))
        }
        if (offline) Row(verticalAlignment = Alignment.CenterVertically) {
            Sub(S(R.string.changes_apply_when_it_connects), Modifier.weight(1f).padding(start = 4.dp))
            SmallAction(S(R.string.close), true) { picked = null }
        } else ActiveLine(core, profile.eqEnabled)

        Card(onClick = { searching = address }) {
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
            if (!state.basic && variants.size > 1) {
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

        fun back(to: Pair<EqCurve, PresetRef>) { lastPush = 0L; selected = -1; update { it.copy(custom = to.first, preset = to.second) } }
        val undo = { history.removeLastOrNull()?.let(::back); Unit }
        // For the message after a large step: takes back that step and what came after it, and nothing once it was undone.
        fun undoStep(): () -> Unit {
            val step = history.lastOrNull() ?: return undo
            return {
                val at = history.indexOfLast { it === step }
                if (at >= 0) { while (history.size > at) history.removeAt(history.lastIndex); back(step) }
            }
        }

        val graphShown = if (view.comparing) EqCurve.FLAT else shown
        // With the headroom for the real boost, hearing correction included: exactly what the engine sets.
        val preamp = remember(profile, volume, state.hearing, state.saved, db, view.comparing) { if (view.comparing) 0f else core.output(profile).preamp }
        Card(Modifier.onGloballyPositioned { graphEnd = (it.positionInParent().y + it.size.height).toInt() }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Title(presetLabel(profile.preset, profile), Modifier.weight(1f))
                // The preamp that actually plays: it follows strength, tone, loudness and A/B.
                Sub(S(R.string.preamp_db, fmt(preamp)), maxLines = 1)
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
                applied = if (view.advanced) remember(played) { dev.mainstein.audwyn.audio.Bands.let { it.gains(it.response(played, dev.mainstein.audwyn.audio.FilterChannel.LEFT)) } } else null,
                appliedRight = if (view.advanced && played.split) remember(played) { dev.mainstein.audwyn.audio.Bands.let { it.gains(it.response(played, dev.mainstein.audwyn.audio.FilterChannel.RIGHT)) } } else null,
                glideKey = glide,
                onSelect = { selected = it },
                onEdit = ::edit,
            )
            FrequencyAxis(Modifier.padding(top = 4.dp))
            if (graphShown.split || (!view.advanced && played.split)) Text(S(R.string.graph_ears), Modifier.padding(top = 6.dp), fontSize = 11.sp, color = LocalPalette.current.accent)
            if (view.advanced) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(S(R.string.curve), fontSize = 11.sp, color = LocalPalette.current.primary)
                Text(S(R.string.what_the_band_processor_plays), fontSize = 11.sp, color = LocalPalette.current.muted)
                if (profile.preset.kind == PresetKind.CUSTOM && model != null && !graphShown.split) Text(S(R.string.model), fontSize = 11.sp, color = LocalPalette.current.accent)
            }
            Spacer(Modifier.height(10.dp))
            PresetChips(profile, compact = true, saved = remember(state.saved) { state.saved.keys.toList() }) { ref -> view.lastPreset = ref; update { it.copy(preset = ref, eqEnabled = true) } }
            if (!state.basic && profile.preset.kind != PresetKind.FLAT) {
                val pct = Math.round(profile.strength * 100)
                LabeledSlider(S(R.string.strength), "$pct%", profile.strength) { f ->
                    val v = (Math.round(f * 20) / 20f).coerceIn(0f, 1f)
                    if (v != profile.strength) update { it.copy(strength = v) }
                }
            }
            Spacer(Modifier.height(10.dp))
            CompareRow(core, profile.eqEnabled && !offline) { view.comparing = it }
        }

        if (state.basic) {
            // Sound that comes from a hidden setting must not be a riddle.
            // Strength does nothing to a flat curve, and night mode always uses the limiter.
            val hidden = profile.tilt != 0f || profile.balance != 0f || profile.loudness ||
                (profile.preset.kind != PresetKind.FLAT && profile.strength < 1f) || (!profile.limiter && !profile.nightMode) ||
                (state.perAppEq && profile.appPresets.isNotEmpty()) || shown.split
            if (hidden) Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Sub(S(R.string.view_hidden_active), Modifier.weight(1f).padding(end = 8.dp))
                Chip(S(R.string.view_show), false) { core.store.update { it.copy(basic = false) } }
            }
            ToneCard(profile, basic = true) { change -> update(change) }
            DynamicsCard(profile, basic = true) { change -> update(change) }
            TemplatesCard(model) { c -> take(c) }
            SavedCard(core, address, profile, shown) { ref -> view.lastPreset = ref; update { it.copy(preset = ref, eqEnabled = true) } }
            return@Screen
        }

        // Below the graph, one section at a time keeps the screen short.
        var section by rememberSaveable(address) { mutableIntStateOf(0) }
        Segmented(listOf(Segment(S(R.string.adjust), null, 0), Segment(S(R.string.tone), null, 1), Segment(S(R.string.presets_tab), null, 2), Segment(S(R.string.apps), null, 3)), section) { section = it as Int }

        androidx.compose.animation.AnimatedContent(section, transitionSpec = { sideMotion(targetState > initialState, 5, 180) }, label = "section") { s -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { when (s) {
            0 -> {
                Wrap(Modifier.fillMaxWidth().padding(horizontal = 4.dp), gap = 0.dp, apart = true) {
                    Sub(if (view.advanced) S(R.string.parametric_filters) else S(R.string.n_10_bands), Modifier.padding(end = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip(S(R.string.simple), !view.advanced) { view.advanced = false; selected = -1 }
                        Chip(S(R.string.advanced), view.advanced) { view.advanced = true; selected = -1 }
                    }
                }
                androidx.compose.animation.AnimatedContent(view.advanced, transitionSpec = { swapMotion() }, label = "editor") { full -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { if (!full) {
                    BandsCard(shown, exact = GraphicEq.exact(shown) != null, canUndo = history.isNotEmpty(), onUndo = undo, undoStep = ::undoStep) { gains ->
                        edit(GraphicEq.curve(gains, shown.preamp.coerceAtMost(0f)))
                    }
                } else {
                    Card {
                        Wrap(Modifier.fillMaxWidth(), gap = 0.dp, apart = true) {
                            Sub(S(R.string.graph_scale), Modifier.padding(end = 8.dp))
                            Wrap(gap = 6.dp) { RANGES.forEach { r -> Chip("±${r.toInt()} dB", view.range == r) { view.range = r } } }
                        }
                        Sub(S(R.string.drag_a_point_on_the_graph), Modifier.padding(top = 8.dp))
                    }
                    FilterList(
                        curve = shown,
                        range = view.range,
                        selected = selected,
                        onSelect = { selected = it },
                        canUndo = history.isNotEmpty(),
                        onUndo = undo,
                        undoStep = ::undoStep,
                        onEdit = ::edit,
                    )
                } } }
            }
            1 -> {
                ToneCard(profile) { change -> update(change) }
                DynamicsCard(profile) { change -> update(change) }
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
                if (!address.startsWith("wired:")) ConnectNoiseCard(core, address, profile) { m -> update { it.copy(connectNoise = m) } }
            }
            3 -> PerAppSection(core)
            else -> {
                TemplatesCard(model) { c -> take(c) }
                SavedCard(core, address, profile, shown) { ref -> view.lastPreset = ref; update { it.copy(preset = ref, eqEnabled = true) } }
                CopyCard(core, address, profile)
                ShareCard(shareName, core.effectiveCurve(profile), profileText = {
                    EqText.profileText(shareName, model?.name, presetLabel(profile.preset, profile), profile.bass, profile.treble, profile.balance, core.effectiveCurve(profile))
                }) { imported -> take(imported) }
            }
        } } }
    }
    searching?.let { address ->
        val name = state.devices[address]?.name?.ifEmpty { null } ?: target?.takeIf { it.key == address }?.name.orEmpty()
        ModelSearch(core, name, onDismiss = { searching = null }) { entry ->
            searching = null
            core.store.updateDevice(address) { p -> p.withModel(entry, p.model?.let { db?.find(it)?.curve }) }
        }
    }
}

private val TONES = listOf("Neutral" to (0f to 0f), "Warm" to (3f to -2f), "Bright" to (0f to 3f), "Less bass" to (-4f to 0f), "More bass" to (4f to 0f))

@Composable
private fun ToneCard(profile: DeviceProfile, basic: Boolean = false, update: ((DeviceProfile) -> DeviceProfile) -> Unit) {
    Card {
        Title(S(if (basic) R.string.bass_and_treble else R.string.bass_treble_and_balance))
        Sub(S(R.string.added_on_top_of_the_preset))
        Spacer(Modifier.height(6.dp))
        fun frac(v: Float) = (v + Tone.RANGE) / (2 * Tone.RANGE)
        fun value(f: Float) = (Math.round((f * 2 * Tone.RANGE - Tone.RANGE) * 2) / 2f).coerceIn(-Tone.RANGE, Tone.RANGE)
        LabeledSlider(S(R.string.bass), "${fmt(profile.bass)} dB", frac(profile.bass)) { f -> update { it.copy(bass = value(f)) } }
        LabeledSlider(S(R.string.treble), "${fmt(profile.treble)} dB", frac(profile.treble)) { f -> update { it.copy(treble = value(f)) } }
        if (!basic) {
        TickAtZero(profile.tilt)
        LabeledSlider(
            S(R.string.tilt), "${fmt(profile.tilt)} dB/oct", (profile.tilt + Tilt.RANGE) / (2 * Tilt.RANGE),
        ) { f -> update { it.copy(tilt = (Math.round((f * 2 * Tilt.RANGE - Tilt.RANGE) * 10) / 10f).coerceIn(-Tilt.RANGE, Tilt.RANGE)) } }
        val bal = AppState.BALANCE
        TickAtZero(profile.balance)
        LabeledSlider(
            S(R.string.balance),
            when { profile.balance > 0f -> S(R.string.right_1, fmt(profile.balance)); profile.balance < 0f -> S(R.string.left_1, fmt(-profile.balance)); else -> S(R.string.centre) },
            (profile.balance + bal) / (2 * bal),
        ) { f -> update { it.copy(balance = (Math.round((f * 2 * bal - bal) * 2) / 2f).coerceIn(-bal, bal)) } }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TONES.forEach { (name, v) -> Chip(Labels.of(name), profile.bass == v.first && profile.treble == v.second) { update { it.copy(bass = v.first, treble = v.second) } } }
        }
        if (basic) return@Card
        Spacer(Modifier.height(4.dp))
        ListRow(S(R.string.dynamic_loudness), S(R.string.more_bass_as_you_turn_the), padding = 0.dp) {
            Toggle(profile.loudness, { on -> update { it.copy(loudness = on) } })
        }
    }
}

/** Night mode and the limiter: what happens to loud and quiet parts after the EQ. */
@Composable
private fun DynamicsCard(profile: DeviceProfile, basic: Boolean = false, update: ((DeviceProfile) -> DeviceProfile) -> Unit) {
    Card(padding = 0.dp) {
        ListRow(S(R.string.night_mode), S(R.string.night_mode_text)) {
            Toggle(profile.nightMode, { on -> update { it.copy(nightMode = on) } })
        }
        androidx.compose.material3.HorizontalDivider(color = LocalPalette.current.line)
        ListRow(S(R.string.night_auto), S(R.string.night_auto_text, clock(profile.nightStart), clock(profile.nightEnd))) {
            Toggle(profile.nightAtNight, { on -> update { it.copy(nightAtNight = on) } })
        }
        Expand(profile.nightAtNight) { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HourBox(S(R.string.night_start), profile.nightStart, taken = profile.nightEnd, Modifier.weight(1f)) { h -> update { it.copy(nightStart = h) } }
            HourBox(S(R.string.night_end), profile.nightEnd, taken = profile.nightStart, Modifier.weight(1f)) { h -> update { it.copy(nightEnd = h) } }
        } }
        if (basic) return@Card
        androidx.compose.material3.HorizontalDivider(color = LocalPalette.current.line)
        // Night mode raises quiet parts, so it never runs without the limiter.
        ListRow(S(R.string.limiter), S(if (profile.nightMode) R.string.limiter_night else R.string.limiter_text)) {
            Toggle(profile.limiter || profile.nightMode, { on -> if (!profile.nightMode) update { it.copy(limiter = on) } })
        }
        Expand(profile.limiter || profile.nightMode) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LIMITS.forEach { v -> Chip("${fmt(v)} dB", profile.limiterThreshold == v) { update { it.copy(limiterThreshold = v) } } }
            }
        }
    }
}

private fun clock(hour: Int) = "%02d:00".format(Locale.ROOT, hour)

/** One end of the night; a tap opens the 24 hours to pick from. [taken] is the other end, which can't be the same. */
@Composable
private fun HourBox(label: String, hour: Int, taken: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    val p = LocalPalette.current
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(p.soft).clickable(role = Role.Button) { open = true }.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Sub(label, maxLines = 1)
        Text(clock(hour), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
    }
    if (open) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (0..23).chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { h ->
                            val on = h == hour
                            Text(
                                clock(h),
                                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) p.primary else p.soft)
                                    .selectable(on, enabled = h != taken, role = Role.RadioButton) { open = false; onPick(h) }.padding(vertical = 11.dp),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = if (on) p.onPrimary else if (h == taken) p.track else p.text,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ open = false }) { Text(S(R.string.cancel)) } },
    )
}

private val LIMITS = listOf(-0.5f, -1f, -2f, -3f, -6f)

/** The modes a setting may offer: those the headset has once it has said so, the usual ones until then. One that is [chosen] can always be seen. */
internal fun noiseChoices(headset: Headset?, address: String, chosen: NoiseMode?): List<NoiseMode> {
    val b = headset?.takeIf { it.address == address }?.brand ?: return NoiseMode.entries.filter { it == chosen || it in NoiseMode.USUAL }
    return NoiseMode.entries.filter { it == chosen || (b.noiseSettable && it in b.noiseModes) }
}

/** The noise mode to set once when a Bluetooth headset connects. */
@Composable
private fun ConnectNoiseCard(core: Core, address: String, profile: DeviceProfile, onPick: (NoiseMode?) -> Unit) {
    val headset by core.monitor.headset.collectAsState()
    val chosen = profile.connectNoise
    val modes = noiseChoices(headset, address, chosen)
    if (modes.isEmpty()) return
    Card(padding = 0.dp) {
        ListRow(S(R.string.noise_when_it_connects), S(R.string.noise_when_it_connects_text)) {}
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(S(R.string.leave), chosen == null) { onPick(null) }
            modes.forEach { m -> Chip(noiseLabel(m), chosen == m) { onPick(m) } }
        }
        Expand(chosen != null && sharesControls(core, headset, address, profile)) {
            Sub(S(R.string.needs_audwyn_open), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
        }
    }
}

/** Whether noise control only switches while Audwyn is open, because the controls are shared with the maker's app. */
@Composable
internal fun sharesControls(core: Core, headset: Headset?, address: String, profile: DeviceProfile): Boolean {
    val h = headset?.takeIf { it.address == address } ?: Headset(address, profile.name)
    return remember(h.model, h.services, profile.shareLink) { core.shares(h, profile) }
}

@Composable
fun LabeledSlider(label: String, value: String, fraction: Float, onChange: (Float) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Sub(label, Modifier.width(76.dp), maxLines = 1)
        Slider(
            fraction.coerceIn(0f, 1f), onChange, Modifier.weight(1f).height(32.dp).semantics { contentDescription = label; stateDescription = value },
            colors = SliderDefaults.colors(thumbColor = p.primary, activeTrackColor = p.primary, inactiveTrackColor = p.line),
        )
        Text(value, Modifier.width(84.dp).padding(start = 8.dp), fontSize = 12.sp, color = p.text)
    }
}

fun fmt(v: Float): String = (if (v > 0) "+" else "") + "%.1f".format(Locale.ROOT, v)
fun hz(f: Float): String = if (f >= 1000) "%.1f kHz".format(Locale.ROOT, f / 1000f).replace(".0 kHz", " kHz") else "${f.toInt()} Hz"

/** Hold to hear the music without any EQ, at the same volume steps, then let go to hear it back. */
@Composable
private fun CompareRow(core: Core, enabled: Boolean, onHeld: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { core.bypass = false } }
    val button = @Composable {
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
    }
    // Where the font leaves too little room beside the button, the hint gets the whole width below it.
    val hint = S(R.string.the_eq_turns_the_volume_down)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 280.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale) Column { button(); Sub(hint, Modifier.padding(top = 6.dp)) }
        else Row(verticalAlignment = Alignment.CenterVertically) { button(); Sub(hint, Modifier.padding(start = 10.dp).weight(1f)) }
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
    var help by rememberSaveable { mutableStateOf(false) }
    if (help) androidx.compose.material3.AlertDialog(
        onDismissRequest = { help = false },
        confirmButton = { androidx.compose.material3.TextButton({ help = false }) { Text(S(R.string.ok)) } },
        title = { Text(S(R.string.eq_help)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(R.string.eq_help_1, R.string.eq_help_2, R.string.eq_help_3, R.string.eq_help_4).forEachIndexed { i, r -> Text("${i + 1}. " + S(r)) }
            }
        },
    )
    val dot = @Composable { Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(if (enabled && names.isNotEmpty()) p.accent else p.line)) }
    val line = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = S(R.string.eq_help)) { help = true }.padding(horizontal = 4.dp, vertical = 8.dp)
    // Spelled out only while nothing plays through the EQ; otherwise the icon is enough.
    if (names.isEmpty()) Wrap(line, gap = 0.dp, apart = true) {
        Row(verticalAlignment = Alignment.CenterVertically) { dot(); Sub(text, Modifier.padding(horizontal = 8.dp)) }
        Row(verticalAlignment = Alignment.CenterVertically) { Sub(S(R.string.eq_help), Modifier.padding(end = 6.dp)); Icon(R.drawable.ic_info, p.muted, 18.dp) }
    } else Row(line, verticalAlignment = Alignment.CenterVertically) {
        dot()
        Sub(text, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2)
        Icon(R.drawable.ic_info, p.muted, 18.dp)
    }
}
