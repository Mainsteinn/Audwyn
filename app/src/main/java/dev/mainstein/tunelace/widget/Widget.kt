package dev.mainstein.tunelace.widget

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
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.mainstein.tunelace.Core
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.ui.MainActivity

private val Navy = Color(0xFF1F3A5F)
private val Surface = Color(0xFFFFFFFF)
private val Muted = Color(0xFF6B7686)
private val Soft = Color(0xFFDCE7F5)

class TunelaceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val core = Core.get(context)
        provideContent {
            val h by core.monitor.headset.collectAsState()
            Content(h)
        }
    }

    @Composable
    private fun Content(h: Headset?) {
        Column(
            GlanceModifier.fillMaxSize().background(Surface).cornerRadius(24.dp).padding(14.dp)
                .clickable(actionStartActivity<MainActivity>()),
        ) {
            Text(h?.name ?: "No headset", style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ColorProvider(Navy)), maxLines = 1)
            Spacer(GlanceModifier.height(8.dp))
            val b = h?.brand
            Row(GlanceModifier.fillMaxWidth()) {
                if (b?.left != null || b?.right != null) {
                    Level("L", b.left); Level("R", b.right); Level("Case", b.case)
                } else Level("Battery", b?.single ?: h?.battery)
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
                                GlanceModifier.fillMaxSize().cornerRadius(12.dp).background(if (on) Navy else Soft).let {
                                    // Headsets that only report their mode get a display, not buttons that do nothing.
                                    if (b.noiseSettable) it.clickable(actionRunCallback<SetNoise>(actionParametersOf(ModeKey to m.name))) else it
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    when (m) { NoiseMode.OFF -> "Off"; NoiseMode.TRANSPARENCY -> "Transparency"; NoiseMode.ANC -> "ANC" },
                                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = ColorProvider(if (on) Surface else Navy)),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun androidx.glance.layout.RowScope.Level(label: String, value: Int?) {
        Column(GlanceModifier.defaultWeight()) {
            Text(value?.let { "$it%" } ?: "–", style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp, color = ColorProvider(Navy)))
            Text(label, style = TextStyle(fontSize = 11.sp, color = ColorProvider(Muted)))
        }
        Spacer(GlanceModifier.width(4.dp))
    }

    companion object {
        val ModeKey = ActionParameters.Key<String>("mode")
        suspend fun update(context: Context) = TunelaceWidget().updateAll(context)
    }
}

class SetNoise : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val mode = NoiseMode.entries.firstOrNull { it.name == parameters[TunelaceWidget.ModeKey] } ?: return
        Core.get(context).monitor.setNoise(mode)
    }
}

class TunelaceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TunelaceWidget()
}
