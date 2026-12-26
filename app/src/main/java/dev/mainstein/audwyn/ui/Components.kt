package dev.mainstein.audwyn.ui

import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.R
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.FilterChannel
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 16.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(20.dp)
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val ripple = androidx.compose.foundation.LocalIndication.current
    Column(
        (if (onClick != null) modifier.pressScale(press) else modifier).fillMaxWidth().clip(shape).background(p.surface).border(1.dp, p.line, shape)
            .let { if (onClick != null) it.clickable(press, ripple, onClick = onClick) else it }
            .padding(padding),
        content = content,
    )
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = LocalPalette.current.text)

/** Small grey text. Explanations show every line, however large the font or long the language; names set a limit. */
@Composable
fun Sub(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, fontSize = 12.sp, color = LocalPalette.current.muted, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** What fits stands side by side and the rest goes below, so a large font never squeezes a button or a title away. */
@Composable
fun Wrap(modifier: Modifier = Modifier, gap: Dp = 8.dp, apart: Boolean = false, content: @Composable () -> Unit) =
    androidx.compose.foundation.layout.FlowRow(
        modifier, horizontalArrangement = if (apart) Arrangement.SpaceBetween else Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap), itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }

/** A single word in a narrow place: it gets smaller before it is cut. */
private val shrink = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 12.sp, stepSize = 0.5.sp)

@Composable
fun Tag(text: String) {
    val p = LocalPalette.current
    Text(
        text, Modifier.clip(RoundedCornerShape(8.dp)).background(p.soft).padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = p.primary, maxLines = 1,
    )
}

@Composable
fun Chip(text: String, selected: Boolean, icon: Int? = null, several: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    val motion = androidx.compose.animation.core.tween<Color>(160)
    val bg by animateColorAsState(if (selected) p.soft else p.surface, motion, label = "chip")
    val edge by animateColorAsState(if (selected) p.soft else p.line, motion, label = "chipEdge")
    val fg by animateColorAsState(if (selected) p.primary else p.text, motion, label = "chipText")
    Row(
        Modifier.clip(shape).background(bg).border(1.dp, edge, shape)
            .then(if (several) Modifier.toggleable(selected, role = Role.Checkbox) { onClick() } else Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.animation.AnimatedVisibility(
            icon != null,
            enter = androidx.compose.animation.expandHorizontally(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)),
            exit = androidx.compose.animation.shrinkHorizontally(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
        ) { Row { Icon(lastOf(icon, icon ?: 0), fg, 14.dp); Spacer(Modifier.width(5.dp)) } }
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

/** A roomy choice for grids: a duration, a test. [selected] is null where a tap acts at once instead of choosing. */
@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, selected: Boolean? = null, height: Dp = 46.dp, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val bg by animateColorAsState(if (selected == true) p.primary else p.soft, androidx.compose.animation.core.tween(160), label = "pill")
    val fg by animateColorAsState(if (selected == true) p.onPrimary else p.primary, androidx.compose.animation.core.tween(160), label = "pillText")
    val ripple = androidx.compose.foundation.LocalIndication.current
    Box(
        modifier.pressScale(press).heightIn(min = height).clip(shape).background(bg)
            .let { if (selected == null) it.clickable(press, ripple, role = Role.Button, onClick = onClick) else it.selectable(selected, press, ripple, role = Role.RadioButton, onClick = onClick) }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

/** Numbers with their names, in soft tiles inside a card: side by side, or a list where a large font leaves no room. */
@Composable
fun StatPills(vararg stats: Pair<String, String>) = androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    val p = LocalPalette.current
    val tile = Modifier.clip(RoundedCornerShape(14.dp)).background(p.bg).semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 10.dp)
    val number: @Composable (String) -> Unit = { Text(it, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = p.text, style = tabular()) }
    if (maxWidth < 270.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.forEach { (label, value) -> Row(Modifier.fillMaxWidth().then(tile), verticalAlignment = Alignment.CenterVertically) { Sub(label, Modifier.weight(1f).padding(end = 8.dp)); number(value) } }
    } else Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.forEach { (label, value) -> Column(Modifier.weight(1f).fillMaxHeight().then(tile)) { number(value); Sub(label) } }
    }
}

/** Labels under a graph or slider, each centred on its place from 0 to 1 and kept inside the edges. */
@Composable
fun Axis(vararg marks: Pair<Float, String>, modifier: Modifier = Modifier) =
    androidx.compose.ui.layout.Layout({ marks.forEach { Sub(it.second) } }, modifier.fillMaxWidth()) { items, limits ->
        val shown = items.map { it.measure(androidx.compose.ui.unit.Constraints()) }
        val w = limits.maxWidth
        layout(w, shown.maxOfOrNull { it.height } ?: 0) {
            val at = shown.mapIndexed { i, m -> (marks[i].first * w - m.width / 2f).toInt().coerceIn(0, (w - m.width).coerceAtLeast(0)) }
            // A label that would run into the last one moves over a little; with large system fonts it gives way, there or to the one before.
            val gap = 4.dp.roundToPx()
            val nudge = 8.dp.roundToPx()
            var end = 0
            shown.forEachIndexed { i, m ->
                val x = if (i == shown.lastIndex) at[i] else minOf(at[i], at.last() - gap - m.width)
                if (i == shown.lastIndex || (x >= end && at[i] - x <= nudge)) { m.place(x, 0); end = x + m.width + gap }
            }
        }
    }

/** 20 Hz to 20 kHz, as the graphs and the sweep run. */
@Composable
fun FrequencyAxis(modifier: Modifier = Modifier) = Axis(0f to "20", 0.233f to "100", 0.566f to "1k", 0.9f to "10k", 1f to "20k", modifier = modifier)

/** A coloured dot and what it stands for. */
@Composable
fun Legend(color: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color))
    Spacer(Modifier.width(6.dp))
    Text(text, fontSize = 12.sp, color = LocalPalette.current.muted)
}

/** A short explanation under a tool: its icon, a title and a few lines. */
@Composable
fun NoteCard(icon: Int, tint: Color, title: String?, text: String) = Card {
    Row(verticalAlignment = if (title == null) Alignment.CenterVertically else Alignment.Top) {
        IconBadge(icon, tint, 34.dp)
        Column(Modifier.padding(start = 12.dp)) {
            if (title != null) { Title(title); Spacer(Modifier.height(3.dp)) }
            Sub(text)
        }
    }
}

@Composable
fun Icon(@DrawableRes id: Int, tint: Color = LocalPalette.current.text, size: Dp = 20.dp, contentDescription: String? = null) =
    Icon(painterResource(id), contentDescription, Modifier.size(size), tint = tint)

class Segment(val label: String, @DrawableRes val icon: Int?, val key: Any)

/** Segmented control. With icons it renders the tall variant used for noise control. */
@Composable
fun Segmented(items: List<Segment>, selected: Any?, enabled: Boolean = true, onSelect: (Any) -> Unit) {
    val p = LocalPalette.current
    val index = items.indexOfFirst { it.key == selected }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.bg).padding(4.dp)) {
        val gap = 4.dp
        // Four pictures with a word each stand two by two where the words wouldn't fit side by side: a narrow phone or a large font.
        val narrow = (maxWidth - gap * (items.size - 1)) / items.size < 66.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        val across = if (items.size == 4 && items.all { it.icon != null } && narrow) 2 else items.size
        val rows = items.chunked(across)
        // One dark pill slides under the chosen item instead of each item fading on its own.
        if (index >= 0) Box(Modifier.matchParentSize()) {
            // Counted in items, not in dp: it appears where it belongs and turning the phone doesn't move it.
            val spring = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.85f, stiffness = 500f)
            val column = androidx.compose.animation.core.animateFloatAsState((index % across).toFloat(), spring, label = "seg")
            val row = androidx.compose.animation.core.animateFloatAsState((index / across).toFloat(), spring, label = "segRow")
            // Large system font sizes make the rows taller instead of clipping the labels; the pill follows their height.
            Box(Modifier.layout { pill, space ->
                val g = gap.toPx()
                val w = (space.maxWidth - g * (across - 1)) / across
                val h = (space.maxHeight - g * (rows.size - 1)) / rows.size
                val placed = pill.measure(androidx.compose.ui.unit.Constraints.fixed(w.roundToInt(), h.roundToInt()))
                layout(space.maxWidth, space.maxHeight) { placed.placeRelative(((w + g) * column.value).roundToInt(), ((h + g) * row.value).roundToInt()) }
            }.clip(RoundedCornerShape(10.dp)).background(p.primary))
        }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) { rows.forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            row.forEach { s ->
                val on = s.key == selected
                val fg by animateColorAsState(if (on) p.onPrimary else if (enabled) p.muted else p.track, androidx.compose.animation.core.tween(180), label = "segText")
                Column(
                    Modifier.weight(1f).heightIn(min = if (s.icon != null) 62.dp else 36.dp).clip(RoundedCornerShape(10.dp))
                        .selectable(on, enabled = enabled, role = Role.RadioButton) { onSelect(s.key) }.padding(vertical = if (s.icon != null) 5.dp else 0.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (s.icon != null) { Icon(s.icon, fg, 24.dp); Spacer(Modifier.height(4.dp)) }
                    Text(s.label, Modifier.padding(horizontal = 4.dp), autoSize = shrink, letterSpacing = 0.2.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } } }
    }
}

/** The title of the row a switch is in. */
private val LocalRowTitle = androidx.compose.runtime.compositionLocalOf<String?> { null }

/** [label] is what the switch is for: a screen reader stops at the switch itself and would only say "on" there. */
@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, label: String? = LocalRowTitle.current) {
    val p = LocalPalette.current
    Switch(
        checked, onChange, if (label != null) Modifier.semantics { contentDescription = label } else Modifier, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = p.primary, checkedThumbColor = p.onPrimary,
            uncheckedTrackColor = p.track, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
        ),
    )
}

@Composable
fun ListRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, padding: androidx.compose.ui.unit.Dp = 16.dp, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(
        // One TalkBack item: the label is read together with the value beside it. A switch or button in the row is one of its own.
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .semantics(mergeDescendants = true) {}.padding(horizontal = padding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = LocalPalette.current.text)
            if (subtitle != null) Sub(subtitle)
        }
        Spacer(Modifier.width(8.dp))
        androidx.compose.runtime.CompositionLocalProvider(LocalRowTitle provides title) { trailing() }
    }
}

/** A row that unfolds what is below it. */
@Composable
fun FoldRow(title: String, open: Boolean, onChange: (Boolean) -> Unit) = ListRow(title, onClick = { onChange(!open) }) {
    val turn = androidx.compose.animation.core.animateFloatAsState(if (open) 270f else 90f, androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 500f), label = "fold")
    Box(Modifier.graphicsLayer { rotationZ = turn.value }.semantics { if (open) collapse { onChange(false); true } else expand { onChange(true); true } }) {
        Icon(R.drawable.ic_chevron, LocalPalette.current.muted, 18.dp)
    }
}

@Composable
fun Ring(value: Int?, color: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val sweep = grow((value ?: 0).coerceIn(0, 100) / 100f)
    Box(modifier.size(64.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(64.dp)) {
            val w = 6.dp.toPx()
            val inset = w / 2
            val sz = Size(size.width - w, size.height - w)
            drawArc(p.line, 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(w))
            if (value != null) drawArc(color, -90f, 360f * sweep.value.coerceIn(0f, 1f), false, Offset(inset, inset), sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

/**
 * Frequency response graph. [compare] draws a second, dashed curve (the AutoEq target, or the original). When the ears
 * differ, the line is the left one and the dashed curve the right one instead.
 */
private const val GRAPH_POINTS = 96
private val DASHES = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
private fun graphPoints(c: EqCurve, ear: FilterChannel) = FloatArray(GRAPH_POINTS + 1) { i -> c.responseDb(20.0 * 1000.0.pow(i / GRAPH_POINTS.toDouble()), ear).toFloat() }

@Composable
fun CurveGraph(curve: EqCurve, modifier: Modifier = Modifier, compare: EqCurve? = null, range: Float = 12f, grid: Boolean = false, applied: FloatArray? = null, appliedRight: FloatArray? = null, glideKey: Any? = curve) {
    val p = LocalPalette.current
    // The curve glides only when [glideKey] changes (another preset or measurement); a slider or a dragged handle
    // moves it at once, so the graph never trails behind the finger.
    val target = remember(curve) { graphPoints(curve, FilterChannel.LEFT) }
    val dashed = remember(curve.split, if (curve.split) curve else compare) { (if (curve.split) curve else compare)?.let { graphPoints(it, FilterChannel.RIGHT) } }
    val line = remember { Path() }
    val compareLine = remember { Path() }
    val fill = remember { Path() }
    val shown = remember { mutableStateOf(target) }
    val from = remember { mutableStateOf(target) }
    val t = remember { androidx.compose.animation.core.Animatable(1f) }
    val lastKey = remember { arrayOf(glideKey) }
    LaunchedEffect(target) {
        val glide = lastKey[0] != glideKey
        lastKey[0] = glideKey
        if (!glide) { shown.value = target; from.value = target; t.snapTo(1f); return@LaunchedEffect }
        val k = t.value
        val start = FloatArray(target.size) { i -> from.value.getOrElse(i) { 0f } + (shown.value.getOrElse(i) { 0f } - from.value.getOrElse(i) { 0f }) * k }
        from.value = start; shown.value = target
        t.snapTo(0f)
        t.animateTo(1f, androidx.compose.animation.core.tween(260))
    }
    Canvas(modifier) {
        val k = t.value
        val a = from.value; val b = shown.value
        fun sample(i: Int) = (a.getOrElse(i) { 0f } + (b.getOrElse(i) { 0f } - a.getOrElse(i) { 0f }) * k).toDouble()
        val w = size.width
        val h = size.height
        fun x(f: Double) = (log10(f / 20.0) / 3.0 * w).toFloat()
        fun y(db: Double) = (h / 2 - db.coerceIn(-range.toDouble(), range.toDouble()) / range * (h / 2) * 0.9).toFloat()
        if (grid) {
            listOf(100.0, 1000.0, 10000.0).forEach { f -> drawLine(p.line, Offset(x(f), 0f), Offset(x(f), h), 1.dp.toPx()) }
            // Half the range, so the guides stay useful at ±6, ±12 and ±24 dB.
            listOf(-range / 2.0, range / 2.0).forEach { d -> drawLine(p.line, Offset(0f, y(d)), Offset(w, y(d)), 1.dp.toPx()) }
        }
        drawLine(p.line, Offset(0f, h / 2), Offset(w, h / 2), 1.dp.toPx())
        // The points are evenly spaced on the log axis, so their place needs no logarithm.
        fun trace(path: Path, db: (Int) -> Double) {
            path.rewind()
            for (i in 0..GRAPH_POINTS) {
                val px = i / GRAPH_POINTS.toFloat() * w; val py = y(db(i))
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }
        if (dashed != null) drawPath(compareLine.also { trace(it) { i -> dashed[i].toDouble() } }, p.accent, style = Stroke(2.dp.toPx(), pathEffect = DASHES))
        trace(line, ::sample)
        // Shade between the curve and 0 dB, so a flat curve draws only its line.
        fill.apply { rewind(); addPath(line); lineTo(w, h / 2); lineTo(0f, h / 2); close() }
        drawPath(fill, p.accent.copy(alpha = 0.13f))
        drawPath(line, p.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        // What the 40-band processor really plays, as dots: very narrow filters can fall between its bands.
        // While the curve glides they travel with it.
        fun away(c: Double): Double {
            val at = log10(c / 20.0) / 3.0 * GRAPH_POINTS
            val i = at.toInt().coerceIn(0, GRAPH_POINTS - 1)
            fun off(j: Int) = sample(j) - b.getOrElse(j) { 0f }
            return off(i) + (off(i + 1) - off(i)) * (at - i)
        }
        // The right ear's come first and only where they differ, so the left ear's stay on top.
        appliedRight?.forEachIndexed { i, db ->
            val c = dev.mainstein.audwyn.audio.Bands.centers.getOrNull(i) ?: return@forEachIndexed
            if (applied != null && i < applied.size && kotlin.math.abs(db - applied[i]) < 0.05f) return@forEachIndexed
            drawCircle(p.accent.copy(alpha = 0.65f), 2.2.dp.toPx(), Offset(x(c), y(db + away(c))))
        }
        applied?.forEachIndexed { i, db ->
            val c = dev.mainstein.audwyn.audio.Bands.centers.getOrNull(i) ?: return@forEachIndexed
            drawCircle(p.text.copy(alpha = 0.55f), 2.2.dp.toPx(), Offset(x(c), y(db + away(c))))
        }
    }
}

/** A rounded search box, as in the model search. */
@Composable
fun SearchField(value: String, hint: String, onChange: (String) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.bg).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(dev.mainstein.audwyn.R.drawable.ic_search, p.muted, 18.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, color = p.muted, fontSize = 15.sp)
            androidx.compose.foundation.text.BasicTextField(
                value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = hint }, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = p.text, fontSize = 15.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(p.primary),
            )
        }
    }
}

/** A bottom sheet in the app's colours: easier to reach with one hand than a centred dialog. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.surface,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).navigationBarsPadding().imePadding(), content = content)
    }
}

/** A light tick when [value] lands on zero (a band's centre, balance centre), so it can be found without looking. */
@Composable
fun TickAtZero(value: Float) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var last by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value == 0f && last != 0f) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        last = value
    }
}

/** Copies [text]; below Android 13 the system shows no confirmation, so a short toast does. */
fun copyText(context: android.content.Context, label: String, text: String) {
    val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    if (android.os.Build.VERSION.SDK_INT < 33) {
        android.widget.Toast.makeText(context, S(R.string.copied), android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** A short message with an Undo action above the menu, for steps that are easy to regret. */
class UndoState {
    var current by androidx.compose.runtime.mutableStateOf<Pair<String, () -> Unit>?>(null)
        private set
    fun show(text: String, undo: () -> Unit) { current = text to undo }
    fun dismiss() { current = null }
}

private const val UNDO_MS = 5_000L

val LocalUndo = androidx.compose.runtime.staticCompositionLocalOf { UndoState() }

@Composable
fun UndoBar(state: UndoState, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val item = state.current
    // People who use a screen reader or a switch set in Android how much longer they need to get there.
    val reach = androidx.compose.ui.platform.LocalAccessibilityManager.current
    LaunchedEffect(item) { if (item != null) { kotlinx.coroutines.delay(reach?.calculateRecommendedTimeoutMillis(UNDO_MS, containsText = true, containsControls = true) ?: UNDO_MS); if (state.current === item) state.dismiss() } }
    androidx.compose.animation.AnimatedVisibility(
        item != null, modifier,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(0.85f, 450f)) { it / 2 },
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) + androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(180)) { it / 3 },
    ) {
        val shown = remember { mutableStateOf(item) }
        if (item != null) shown.value = item
        val (text, undo) = shown.value ?: return@AnimatedVisibility
        Row(
            Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(14.dp))
                .background(p.snack).padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, Modifier.weight(1f).padding(vertical = 10.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }, color = Color.White, fontSize = 13.sp, maxLines = 2)
            // Once: while the message fades out it can still be tapped.
            Text(
                S(R.string.undo), Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { if (state.current?.second === undo) { state.dismiss(); undo() } }.padding(horizontal = 12.dp, vertical = 10.dp),
                color = p.snackAction, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

