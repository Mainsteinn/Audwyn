package dev.mainstein.tunelace.ui

import androidx.compose.ui.semantics.semantics

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.tunelace.audio.EqCurve
import kotlin.math.log10
import kotlin.math.pow

@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 16.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(p.surface).border(1.dp, p.line, shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(padding),
        content = content,
    )
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = LocalPalette.current.text)

@Composable
fun Sub(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) =
    Text(text, modifier, fontSize = 12.sp, color = LocalPalette.current.muted, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Tag(text: String) {
    val p = LocalPalette.current
    Text(
        text, Modifier.clip(RoundedCornerShape(8.dp)).background(p.soft).padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = p.primary, maxLines = 1,
    )
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    Text(
        text,
        Modifier.clip(shape).background(if (selected) p.soft else p.surface)
            .border(1.dp, if (selected) p.soft else p.line, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (selected) p.primary else p.text, maxLines = 1,
    )
}

@Composable
fun Icon(@DrawableRes id: Int, tint: Color = LocalPalette.current.text, size: Dp = 20.dp, contentDescription: String? = null) =
    Icon(painterResource(id), contentDescription, Modifier.size(size), tint = tint)

class Segment(val label: String, @DrawableRes val icon: Int?, val key: Any)

/** Segmented control. With icons it renders the tall variant used for noise control. */
@Composable
fun Segmented(items: List<Segment>, selected: Any?, enabled: Boolean = true, onSelect: (Any) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.bg).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { s ->
            val on = s.key == selected
            val bg by animateColorAsState(if (on) p.primary else Color.Transparent, label = "seg")
            val fg = if (on) p.onPrimary else if (enabled) p.muted else p.track
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(bg)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(s.key) }
                    .padding(vertical = if (s.icon != null) 10.dp else 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (s.icon != null) { Icon(s.icon, fg, 20.dp); Spacer(Modifier.height(4.dp)) }
                Text(s.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
            }
        }
    }
}

@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val p = LocalPalette.current
    Switch(
        checked, onChange, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = p.primary, checkedThumbColor = p.onPrimary,
            uncheckedTrackColor = p.track, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
        ),
    )
}

@Composable
fun ListRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, padding: androidx.compose.ui.unit.Dp = 16.dp, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(
        // One TalkBack item: the label is read together with the switch or value beside it.
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .semantics(mergeDescendants = true) {}.padding(horizontal = padding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = LocalPalette.current.text)
            if (subtitle != null) Sub(subtitle, maxLines = 4)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
fun Ring(value: Int?, color: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.size(64.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(64.dp)) {
            val w = 6.dp.toPx()
            val inset = w / 2
            val sz = Size(size.width - w, size.height - w)
            drawArc(p.line, 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(w))
            if (value != null) drawArc(color, -90f, 360f * value.coerceIn(0, 100) / 100f, false, Offset(inset, inset), sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

/** Frequency response graph. [compare] draws a second, dashed curve (the AutoEq target, or the original). */
@Composable
fun CurveGraph(curve: EqCurve, modifier: Modifier = Modifier, compare: EqCurve? = null, range: Float = 12f, grid: Boolean = false, applied: FloatArray? = null) {
    val p = LocalPalette.current
    Canvas(modifier) {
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
        fun path(c: EqCurve): Path = Path().apply {
            val n = 96
            for (i in 0..n) {
                val f = 20.0 * 1000.0.pow(i / n.toDouble())
                val px = x(f); val py = y(c.responseDb(f))
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
        }
        if (compare != null) drawPath(path(compare), p.accent, style = Stroke(2.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f))))
        val main = path(curve)
        // Shade between the curve and 0 dB, so a flat curve draws only its line.
        val fill = Path().apply { addPath(main); lineTo(w, h / 2); lineTo(0f, h / 2); close() }
        drawPath(fill, p.accent.copy(alpha = 0.13f))
        drawPath(main, p.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        // What the 40-band processor really plays, as dots: very narrow filters can fall between its bands.
        applied?.forEachIndexed { i, db ->
            val c = dev.mainstein.tunelace.audio.Bands.centers.getOrNull(i) ?: return@forEachIndexed
            drawCircle(p.text.copy(alpha = 0.55f), 2.2.dp.toPx(), Offset(x(c), y(db.toDouble())))
        }
    }
}
