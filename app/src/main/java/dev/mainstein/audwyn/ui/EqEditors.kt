package dev.mainstein.audwyn.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqEdit
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterChannel
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.audio.GraphicEq
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Response graph with a handle per filter. Tap a handle to select it; drag to move its frequency (x) and gain (y). */
@Composable
internal fun EditableGraph(curve: EqCurve, compare: EqCurve?, range: Float, selected: Int, editable: Boolean, applied: FloatArray? = null, appliedRight: FloatArray? = null, glideKey: Any? = null, onSelect: (Int) -> Unit, onEdit: (EqCurve) -> Unit) {
    val p = LocalPalette.current
    val current by rememberUpdatedState(curve)
    val rangeNow by rememberUpdatedState(range)
    val select by rememberUpdatedState(onSelect)
    // The gesture handlers live across recompositions: they must call the latest edit, not the first one.
    val edit by rememberUpdatedState(onEdit)
    var active by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxWidth().height(200.dp)) {
        CurveGraph(curve, Modifier.matchParentSize(), compare = compare, range = range, grid = true, applied = applied, appliedRight = appliedRight, glideKey = glideKey)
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

/**
 * The curve as it stands between two frames, and the number being typed into it. That number is taken over before anything
 * else changes the curve: one that waited for its field to lose the focus would bring back filters deleted meanwhile.
 */
private class Draft(var curve: EqCurve) {
    private var typed: (() -> Unit)? = null
    private var round = 0

    /** What to do with the number in the field, or null when it is the one the curve has. */
    fun hold(take: (() -> Unit)?) { typed = take }
    fun settle() { val take = typed; typed = null; take?.invoke() }

    /** Told what is on show. A curve from elsewhere, such as another preset, drops what was typed for the one before; the count then moves on. */
    fun follow(shown: EqCurve): Int {
        if (shown != curve) { curve = shown; typed = null; round++ }
        return round
    }
}

@Composable
internal fun FilterList(
    curve: EqCurve, range: Float, selected: Int, onSelect: (Int) -> Unit,
    canUndo: Boolean, onUndo: () -> Unit, undoStep: () -> () -> Unit = { onUndo }, onEdit: (EqCurve) -> Unit,
) {
    val p = LocalPalette.current
    val draft = remember { Draft(curve) }
    val round = draft.follow(curve)
    val send by rememberUpdatedState(onEdit)
    fun change(to: (EqCurve) -> EqCurve) {
        draft.settle()
        val next = to(draft.curve)
        if (next == draft.curve) return
        draft.curve = next
        send(next)
    }
    val select = { i: Int -> draft.settle(); onSelect(i) }
    val undo = { draft.settle(); onUndo() }
    Card(padding = 0.dp) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Title(S(R.string.custom_eq_filters, curve.filters.size), Modifier.weight(1f))
            if (curve.filters.size < EqCurve.MAX_FILTERS) {
                Box(Modifier.clip(RoundedCornerShape(10.dp)).background(p.soft).clickable {
                    val f = EqFilter(FilterType.PEAK, 1000f, 0f, 1f)
                    select(curve.filters.size)
                    change { it.copy(filters = it.filters + f) }
                }.padding(6.dp)) { Icon(R.drawable.ic_add, p.primary, 18.dp, S(R.string.add_filter)) }
            }
        }
        Wrap(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), gap = 2.dp) {
            TextAction(S(R.string.undo), canUndo, undo)
            TextAction(S(R.string.sort_by_frequency), curve.filters.size > 1) { select(-1); change(EqEdit::sortByFreq) }
            val undoBar = LocalUndo.current
            TextAction(S(R.string.clear), curve.filters.isNotEmpty() || curve.preamp != 0f) { select(-1); change { EqCurve.FLAT }; val back = undoStep(); undoBar.show(S(R.string.cleared_all_filters)) { draft.settle(); back() } }
        }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
            FineControl(
                label = S(R.string.preamp), text = "%.1f".format(Locale.ROOT, curve.preamp), unit = "dB",
                fraction = (curve.preamp + EqFilter.MAX_GAIN) / EqFilter.MAX_GAIN, signed = true,
                onStep = { d -> change { it.copy(preamp = EqEdit.stepPreamp(it.preamp, d)) } },
                onTyped = { v -> change { it.copy(preamp = EqEdit.round1(v).coerceIn(-EqFilter.MAX_GAIN, 0f)) } },
                onSlide = { v -> change { it.copy(preamp = EqEdit.round1(v * EqFilter.MAX_GAIN - EqFilter.MAX_GAIN)) } },
                draft = draft, round = round,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sub(S(R.string.audwyn_adds_more_headroom_on_its), Modifier.weight(1f))
                TextAction(S(R.string.auto), true) { change { it.copy(preamp = EqEdit.autoPreamp(it)) } }
            }
        }
        curve.filters.forEachIndexed { i, f ->
            fun set(to: (EqFilter) -> EqFilter) = change { c -> c.copy(filters = c.filters.mapIndexed { j, old -> if (j == i) to(old).sanitized() else old }) }
            val open = selected == i
            val rowBg by androidx.compose.animation.animateColorAsState(if (open) p.bg else p.surface, androidx.compose.animation.core.tween(160), label = "filter")
            Column(Modifier.fillMaxWidth().background(rowBg)) {
                Row(
                    Modifier.fillMaxWidth().clickable { select(if (open) -1 else i) }.padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Tag(when (f.type) { FilterType.PEAK -> "PK"; FilterType.LOW_SHELF -> "LS"; FilterType.HIGH_SHELF -> "HS" })
                    if (f.channel != FilterChannel.BOTH) { Spacer(Modifier.width(6.dp)); EarTag(f.channel) }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${hz(f.freq)}  ·  ${fmt(f.gain)} dB  ·  Q ${"%.2f".format(Locale.ROOT, f.q)}" + if (f.on) "" else "  ·  " + S(R.string.filter_off),
                        Modifier.weight(1f), fontSize = 13.sp, color = if (f.on) p.text else p.muted,
                    )
                    Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        select(-1); change { c -> c.copy(filters = c.filters.filterIndexed { j, _ -> j != i }) }
                    }.padding(4.dp)) { Icon(R.drawable.ic_trash, p.muted, 18.dp, S(R.string.remove_filter)) }
                }
                Expand(open) {
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip(S(R.string.peak), f.type == FilterType.PEAK) { set { it.copy(type = FilterType.PEAK) } }
                            Chip(S(R.string.low_shelf), f.type == FilterType.LOW_SHELF) { set { it.copy(type = FilterType.LOW_SHELF) } }
                            Chip(S(R.string.high_shelf), f.type == FilterType.HIGH_SHELF) { set { it.copy(type = FilterType.HIGH_SHELF) } }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Sub(S(R.string.filter_ear), Modifier.weight(1f))
                            Chip("L+R", f.channel == FilterChannel.BOTH) { set { it.copy(channel = FilterChannel.BOTH) } }
                            Chip("L", f.channel == FilterChannel.LEFT) { set { it.copy(channel = FilterChannel.LEFT) } }
                            Chip("R", f.channel == FilterChannel.RIGHT) { set { it.copy(channel = FilterChannel.RIGHT) } }
                        }
                        FineControl(
                            label = S(R.string.frequency), text = f.freq.roundToInt().toString(), unit = "Hz",
                            fraction = (log10(f.freq / 20.0) / 3.0).toFloat(), allowKilo = true,
                            onStep = { d -> set { it.copy(freq = EqEdit.stepFreq(it.freq, d)) } },
                            onTyped = { v -> set { it.copy(freq = v.roundToInt().toFloat()) } },
                            onSlide = { v -> set { it.copy(freq = (20.0 * 1000.0.pow(v.toDouble())).roundToInt().toFloat()) } },
                            draft = draft, round = round,
                        )
                        FineControl(
                            label = S(R.string.gain), text = "%.1f".format(Locale.ROOT, f.gain), unit = "dB",
                            fraction = (f.gain + range) / (2 * range), signed = true,
                            onStep = { d -> set { it.copy(gain = EqEdit.stepGain(it.gain, d)) } },
                            onTyped = { v -> set { it.copy(gain = EqEdit.round1(v)) } },
                            onSlide = { v -> set { it.copy(gain = EqEdit.round1(v * 2 * range - range)) } },
                            draft = draft, round = round,
                        )
                        FineControl(
                            label = "Q", text = "%.2f".format(Locale.ROOT, f.q), unit = "",
                            fraction = (log10(f.q / EqFilter.MIN_Q.toDouble()) / log10(EqFilter.MAX_Q / EqFilter.MIN_Q.toDouble())).toFloat(),
                            onStep = { d -> set { it.copy(q = EqEdit.stepQ(it.q, d)) } },
                            onTyped = { v -> set { it.copy(q = v) } },
                            onSlide = { v -> set { it.copy(q = ((EqFilter.MIN_Q * (EqFilter.MAX_Q / EqFilter.MIN_Q).toDouble().pow(v.toDouble())) * 100).roundToInt() / 100f) } },
                            draft = draft, round = round,
                        )
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Sub(if (f.type == FilterType.PEAK) S(R.string.about_octaves_wide, "%.2f".format(Locale.ROOT, EqEdit.octaves(f.q))) else S(R.string.shelf_slope_from_q), Modifier.weight(1f))
                            Sub(S(R.string.on), Modifier.padding(end = 8.dp))
                            Toggle(f.on, { on -> set { it.copy(on = on) } }, label = "${hz(f.freq)}, ${S(R.string.on)}")
                        }
                    }
                }
            }
        }
    }
}

/** Marks a filter for one ear: filled for the left, outlined for the right, like the two lines in the graph. */
@Composable
private fun EarTag(ear: FilterChannel) {
    val p = LocalPalette.current
    val left = ear == FilterChannel.LEFT
    val shape = RoundedCornerShape(8.dp)
    val name = S(if (left) R.string.left else R.string.right)
    Text(
        if (left) "L" else "R",
        Modifier.semantics { contentDescription = name }.clip(shape).background(if (left) p.accent else p.surface).border(1.dp, p.accent, shape).padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (left) p.surface else p.accent, maxLines = 1,
    )
}

@Composable
internal fun TextAction(text: String, enabled: Boolean, onClick: () -> Unit) {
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
    draft: Draft, round: Int, allowKilo: Boolean = false, signed: Boolean = false,
) {
    val p = LocalPalette.current
    Column(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Sub(label, Modifier.weight(1f), maxLines = 1)
            StepButton("−", S(R.string.decrease_1, label)) { onStep(-1) }
            NumberField(text, unit, label, allowKilo, signed, draft, round, onTyped)
            StepButton("+", S(R.string.increase_1, label)) { onStep(1) }
        }
        Slider(
            fraction.coerceIn(0f, 1f), onSlide, Modifier.fillMaxWidth().height(30.dp).semantics { contentDescription = label; stateDescription = "$text $unit".trim() },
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
private fun NumberField(text: String, unit: String, label: String, allowKilo: Boolean, signed: Boolean, draft: Draft, round: Int, onTyped: (Float) -> Unit) {
    val p = LocalPalette.current
    var value by remember(text, round) { mutableStateOf(text) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.padding(horizontal = 6.dp).width(96.dp).clip(shape).border(1.dp, if (focused) p.primary else p.line, shape)
            .background(p.surface).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value,
            {
                if (it.length <= 10) {
                    value = it
                    // Only what was typed: leaving a field untouched must not round the value, nor put the old one back after Done.
                    draft.hold(if (it == text) null else { { value = text; EqEdit.parse(it, allowKilo)?.let(onTyped) } })
                }
            },
            Modifier.weight(1f).onFocusChanged { if (focused && !it.isFocused) draft.settle(); focused = it.isFocused }.semantics { contentDescription = label },
            singleLine = true,
            textStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text, textAlign = TextAlign.End),
            // The decimal keypad has no minus sign on many keyboards, so signed values use the full keyboard.
            keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { draft.settle(); focus.clearFocus() }),
            cursorBrush = SolidColor(p.primary),
        )
        if (unit.isNotEmpty()) Text(" $unit", fontSize = 12.sp, color = p.muted)
    }
}

/** The simple editor: ten vertical sliders, one per octave. Drag to set, double tap to reset a band. */
@Composable
internal fun BandsCard(curve: EqCurve, exact: Boolean, canUndo: Boolean, onUndo: () -> Unit, undoStep: () -> () -> Unit = { onUndo }, onChange: (FloatArray) -> Unit) {
    val p = LocalPalette.current
    val gains = remember(curve) { GraphicEq.gainsOf(curve) }
    // Two bands moved at once with two fingers come before the page is drawn again: each builds on the other.
    fun set(i: Int, v: Float) { gains[i] = v; onChange(gains.copyOf()) }
    Card {
        Wrap(Modifier.fillMaxWidth(), gap = 0.dp, apart = true) {
            Title(S(R.string.band_eq), Modifier.padding(end = 8.dp))
            Row {
                SmallAction(S(R.string.undo), canUndo, onUndo)
                val undoBar = LocalUndo.current
                SmallAction(S(R.string.reset), gains.any { it != 0f }) { onChange(FloatArray(GraphicEq.FREQS.size)); undoBar.show(S(R.string.reset_the_bands), undoStep()) }
            }
        }
        Sub(
            if (exact) S(R.string.drag_a_band_up_or_down)
            else S(R.string.showing_the_current_curve_as_bands),
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            GraphicEq.FREQS.indices.forEach { i ->
                BandSlider(GraphicEq.LABELS[i], gains[i], Modifier.weight(1f)) { v -> set(i, v) }
            }
        }
    }
}

@Composable
internal fun SmallAction(text: String, enabled: Boolean, onClick: () -> Unit) {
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
        // Ten numbers share the width of the card: they grow with the system font only as far as there is room.
        val number = with(androidx.compose.ui.platform.LocalDensity.current) { minOf(10.sp.toPx(), 11.dp.toPx()).toSp() }
        Text(if (value == 0f) "0" else fmt(value).removeSuffix(".0"), fontSize = number, letterSpacing = 0.sp, softWrap = false, fontWeight = FontWeight.SemiBold, color = if (value == 0f) p.muted else p.primary, maxLines = 1)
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
        Text(label, fontSize = number, letterSpacing = 0.sp, softWrap = false, color = p.muted, maxLines = 1)
    }
}
