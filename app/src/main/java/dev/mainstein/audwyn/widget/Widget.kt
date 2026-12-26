package dev.mainstein.audwyn.widget

import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.ui.MainActivity

// Day and night pairs: the launcher switches them with the system theme.
private val Navy = androidx.glance.color.ColorProvider(day = Color(0xFF1F3A5F), night = Color(0xFFDCE7F5))
private val Surface = androidx.glance.color.ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF141C27))
private val OnNavy = androidx.glance.color.ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF141C27))
private val Muted = androidx.glance.color.ColorProvider(day = Color(0xFF6B7686), night = Color(0xFF9AA6B5))
private val Soft = androidx.glance.color.ColorProvider(day = Color(0xFFDCE7F5), night = Color(0xFF26354A))

/** The widget's colours: the navy theme, or the wallpaper colours when the app uses Material You. */
private class Pal(val accent: ColorProvider, val surface: ColorProvider, val onAccent: ColorProvider, val muted: ColorProvider, val soft: ColorProvider)
private val NavyPal = Pal(Navy, Surface, OnNavy, Muted, Soft)

/** The app's OLED theme is always black, so the widget is too, day and night. */
private fun oledPal(context: Context, dynamic: Boolean): Pal {
    val p = dev.mainstein.audwyn.ui.paletteFor(context, dynamic, dark = true, oled = true)
    fun fixed(c: Color) = androidx.glance.color.ColorProvider(day = c, night = c)
    return Pal(fixed(p.primary), fixed(p.bg), fixed(p.onPrimary), fixed(p.muted), fixed(p.soft))
}

/** The headset's name, or that of the wired headphones the EQ button is for. */
internal fun shownName(h: Headset?, target: dev.mainstein.audwyn.audio.Target?, devices: Map<String, dev.mainstein.audwyn.data.DeviceProfile>): String? =
    h?.let { dev.mainstein.audwyn.ui.Labels.of(devices, it.address, it.name) } ?: target?.let { dev.mainstein.audwyn.ui.Labels.of(devices, it.key, it.name) }

class AudwynWidget : GlanceAppWidget() {
    // One row when the widget is resized low; the full card otherwise.
    override val sizeMode = androidx.glance.appwidget.SizeMode.Responsive(setOf(androidx.compose.ui.unit.DpSize(180.dp, 48.dp), androidx.compose.ui.unit.DpSize(180.dp, 120.dp), androidx.compose.ui.unit.DpSize(180.dp, 210.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val core = Core.get(context)
        provideContent {
            val h by core.monitor.headset.collectAsState()
            val state by core.store.state.collectAsState()
            val target by core.target.collectAsState()
            val eq = target?.let { state.devices[it.key]?.eqEnabled ?: true }
            val profile = target?.let { state.devices[it.key] ?: dev.mainstein.audwyn.data.DeviceProfile(name = it.name) }
            // Texts aren't state: another language writes all of them again.
            val language by dev.mainstein.audwyn.Strings.language.collectAsState()
            androidx.compose.runtime.key(language) { androidx.glance.GlanceTheme {
                val c = androidx.glance.GlanceTheme.colors
                val pal = if (state.theme == dev.mainstein.audwyn.ui.AppTheme.OLED) {
                    oledPal(context, state.dynamicColor)
                } else if (state.dynamicColor && android.os.Build.VERSION.SDK_INT >= 31) {
                    Pal(c.primary, c.widgetBackground, c.onPrimary, c.onSurfaceVariant, c.secondaryContainer)
                } else NavyPal
                val height = androidx.glance.LocalSize.current.height
                val name = shownName(h, target, state.devices)
                if (height < 100.dp) Compact(h, name, pal) else Content(h, name, pal, eq, if (height >= 200.dp) profile else null, state.saved.keys.take(2))
            } }
        }
    }

    @Composable
    private fun Content(h: Headset?, name: String?, pal: Pal, eq: Boolean?, profile: dev.mainstein.audwyn.data.DeviceProfile?, saved: List<String>) {
        Column(
            GlanceModifier.fillMaxSize().background(pal.surface).cornerRadius(24.dp).padding(14.dp)
                .clickable(actionStartActivity<MainActivity>()),
        ) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name ?: S(R.string.no_headset_2), GlanceModifier.defaultWeight(), style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, color = pal.accent), maxLines = 1)
                // EQ on/off for whatever is playing now (Bluetooth or wired).
                if (eq != null) Box(
                    GlanceModifier.cornerRadius(12.dp).background(if (eq) pal.accent else pal.soft).padding(horizontal = 10.dp, vertical = 5.dp)
                        .clickable(actionRunCallback<ToggleEq>()),
                ) {
                    Text(if (eq) S(R.string.eq_on) else S(R.string.eq_off), style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (eq) pal.onAccent else pal.accent))
                }
            }
            Spacer(GlanceModifier.height(8.dp))
            val b = h?.brand
            Row(GlanceModifier.fillMaxWidth()) {
                if (b?.left != null || b?.right != null) {
                    Level("L", b.left, b.leftCharging, pal); Level("R", b.right, b.rightCharging, pal); Level(S(R.string.case_label), b.case, b.caseCharging, pal)
                } else Level(S(R.string.battery), b?.single ?: h?.battery, b?.leftCharging == true, pal)
            }
            if (b != null && b.noiseModes.isNotEmpty()) {
                Spacer(GlanceModifier.height(10.dp))
                Row(GlanceModifier.fillMaxWidth()) {
                    b.noiseModes.forEach { m ->
                        val on = b.noise == m
                        Box(
                            GlanceModifier.defaultWeight().height(34.dp).padding(horizontal = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                GlanceModifier.fillMaxSize().cornerRadius(12.dp).background(if (on) pal.accent else pal.soft).let {
                                    // Headsets that only report their mode, or aren't reached now, get a display, not buttons that do nothing.
                                    if (h.switchable != null) it.clickable(actionRunCallback<SetNoise>(actionParametersOf(ModeKey to m.name))) else it
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                val color = if (on) pal.onAccent else pal.accent
                                // Four words don't fit side by side, their pictures do.
                                if (b.noiseModes.size > 3) androidx.glance.Image(
                                    androidx.glance.ImageProvider(dev.mainstein.audwyn.ui.noiseIcon(m)), dev.mainstein.audwyn.ui.noiseLabel(m),
                                    GlanceModifier.size(20.dp), colorFilter = androidx.glance.ColorFilter.tint(color),
                                ) else Text(
                                    dev.mainstein.audwyn.ui.noiseLabel(m),
                                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = color), maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            // The tall widget: quick presets for what plays now.
            if (profile != null) {
                Spacer(GlanceModifier.height(12.dp))
                Text(S(R.string.preset), style = TextStyle(fontSize = 11.sp, color = pal.muted))
                Spacer(GlanceModifier.height(4.dp))
                val refs = buildList {
                    profile.model?.let { add(PresetRef(PresetKind.AUTOEQ, it)) }
                    add(PresetRef(PresetKind.FLAT))
                    saved.forEach { add(PresetRef(PresetKind.SAVED, it)) }
                    if (profile.preset.kind == PresetKind.CUSTOM || size < 3) add(PresetRef(PresetKind.CUSTOM))
                }.take(4)
                Row(GlanceModifier.fillMaxWidth()) {
                    refs.forEach { r ->
                        val on = profile.eqEnabled && profile.preset == r
                        Box(GlanceModifier.defaultWeight().height(34.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                            Box(
                                GlanceModifier.fillMaxSize().cornerRadius(12.dp).background(if (on) pal.accent else pal.soft)
                                    .clickable(actionRunCallback<SetPreset>(actionParametersOf(KindKey to r.kind.name, NameKey to r.name))),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(dev.mainstein.audwyn.ui.presetLabel(r, profile), style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (on) pal.onAccent else pal.accent), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun androidx.glance.layout.RowScope.Level(label: String, value: Int?, charging: Boolean, pal: Pal) {
        Column(GlanceModifier.defaultWeight()) {
            Text((value?.let { "$it%" } ?: "–") + if (charging) " ⚡" else "", style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp, color = pal.accent))
            Text(label, style = TextStyle(fontSize = 11.sp, color = pal.muted))
        }
        Spacer(GlanceModifier.width(4.dp))
    }

    /** A single row: name, battery and the noise mode, for a one-cell-high widget. */
    @Composable
    private fun Compact(h: Headset?, name: String?, pal: Pal) {
        val b = h?.brand
        val level = listOfNotNull(b?.left, b?.right).minOrNull() ?: b?.single ?: h?.battery
        Row(
            GlanceModifier.fillMaxSize().background(pal.surface).cornerRadius(20.dp).padding(horizontal = 14.dp)
                .clickable(actionStartActivity<MainActivity>()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name ?: S(R.string.no_headset_2), GlanceModifier.defaultWeight(), style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 14.sp, color = pal.accent), maxLines = 1)
            if (h != null) Text(
                listOfNotNull(level?.let { "$it%" }, b?.noise?.let { dev.mainstein.audwyn.ui.noiseLabel(it) }).joinToString(" · "),
                style = TextStyle(fontSize = 13.sp, color = pal.muted),
            )
        }
    }

    companion object {
        val ModeKey = ActionParameters.Key<String>("mode")
        val KindKey = ActionParameters.Key<String>("kind")
        val NameKey = ActionParameters.Key<String>("name")
        suspend fun update(context: Context) = AudwynWidget().updateAll(context)
    }
}

class SetNoise : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val mode = NoiseMode.entries.firstOrNull { it.name == parameters[AudwynWidget.ModeKey] } ?: return
        Core.get(context).monitor.setNoise(mode)
    }
}

class SetPreset : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val kind = PresetKind.entries.firstOrNull { it.name == parameters[AudwynWidget.KindKey] } ?: return
        val name = parameters[AudwynWidget.NameKey].orEmpty().take(200)
        val core = Core.get(context)
        val t = core.target.value ?: return
        // Only presets that still exist: a saved one deleted since the widget was drawn is ignored.
        if (kind == PresetKind.SAVED && name !in core.store.state.value.saved) return
        core.store.updateDevice(t.key) { it.copy(preset = PresetRef(kind, name), eqEnabled = true) }
        AudwynWidget.update(context)
    }
}

class ToggleEq : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val core = Core.get(context)
        val t = core.target.value ?: return
        core.store.updateDevice(t.key) { it.copy(eqEnabled = !it.eqEnabled) }
        AudwynWidget.update(context)
    }
}

class AudwynWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AudwynWidget()
}
