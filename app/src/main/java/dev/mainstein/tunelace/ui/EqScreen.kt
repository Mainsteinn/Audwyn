package dev.mainstein.tunelace.ui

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
import dev.mainstein.tunelace.Core
import dev.mainstein.tunelace.R
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqText
import dev.mainstein.tunelace.audio.Tone
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.data.AutoEqEntry
import dev.mainstein.tunelace.data.DeviceProfile
import dev.mainstein.tunelace.data.PresetKind
import dev.mainstein.tunelace.data.PresetRef
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow

private const val RANGE = 12f

@Composable
fun EqScreen(core: Core) {
    val headset by core.monitor.headset.collectAsState()
    val state by core.store.state.collectAsState()
    val db by core.db.collectAsState()
    var searching by remember { mutableStateOf(false) }
    val h = headset
    Screen {
        if (h == null) {
            Header("Equalizer", "No headset")
            Card { Sub("Connect a headset to edit its EQ. Every headset keeps its own settings.", maxLines = 3) }
            return@Screen
        }
        val address = h.address
        val profile = state.devices[address] ?: DeviceProfile(name = h.name)
        fun update(t: (DeviceProfile) -> DeviceProfile) = core.store.updateDevice(address, t)
        val model = profile.model?.let { db?.find(it) }
        val shown = core.curveOf(profile.preset, profile)

        Header("Equalizer", h.name) { Toggle(profile.eqEnabled, { on -> update { it.copy(eqEnabled = on) } }) }

        Card(onClick = { searching = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Sub("Headphone model")
                    Text(model?.name ?: "Not matched — choose yours", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = LocalPalette.current.text)
                    if (model != null) Sub("AutoEq · measured by ${model.source}")
                }
                Icon(R.drawable.ic_search, LocalPalette.current.muted)
            }
        }

        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Title(presetLabel(profile.preset, profile), Modifier.weight(1f))
                Sub("Preamp ${fmt(shown.preamp)} dB")
            }
            Spacer(Modifier.height(8.dp))
            EditableGraph(
                curve = shown,
                compare = model?.curve?.takeIf { profile.preset.kind == PresetKind.CUSTOM },
                onEdit = { edited -> update { it.copy(custom = edited, preset = PresetRef(PresetKind.CUSTOM)) } },
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("20", "100", "1k", "10k", "20k").forEach { Sub(it) }
            }
            Spacer(Modifier.height(10.dp))
            PresetChips(profile) { ref -> update { it.copy(preset = ref, eqEnabled = true) } }
            Sub("Drag a point to shape your own curve.", Modifier.padding(top = 8.dp))
        }

        if (state.hearing.isValid) {
            Card(padding = 0.dp) {
                ListRow("Personal hearing correction", "From your hearing test, applied per ear") {
                    Toggle(profile.hearingCorrection, { on -> update { it.copy(hearingCorrection = on) } })
                }
            }
        }

        ToneCard(profile) { bass, treble -> update { it.copy(bass = bass, treble = treble) } }

        FilterList(shown) { edited -> update { it.copy(custom = edited, preset = PresetRef(PresetKind.CUSTOM)) } }

        ShareCard(h.name, core.effectiveCurve(profile)) { imported -> update { it.copy(custom = imported, preset = PresetRef(PresetKind.CUSTOM), eqEnabled = true) } }

        if (model != null && profile.preset.kind == PresetKind.CUSTOM) {
            SecondaryButton("Reset custom curve to ${model.name}", Modifier.fillMaxWidth()) { update { it.copy(custom = model.curve) } }
        }
    }
    if (searching) {
        ModelSearch(core, onDismiss = { searching = false }) { entry ->
            searching = false
            val address = core.monitor.headset.value?.address ?: return@ModelSearch
            core.store.updateDevice(address) { it.copy(model = entry.name, preset = PresetRef(PresetKind.AUTOEQ, entry.name), custom = entry.curve, eqEnabled = true) }
        }
    }
}

/** Response graph with a handle per filter. Dragging moves its frequency (x) and gain (y). */
@Composable
private fun EditableGraph(curve: EqCurve, compare: EqCurve?, onEdit: (EqCurve) -> Unit) {
    val p = LocalPalette.current
    val current by rememberUpdatedState(curve)
    var active by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxWidth().height(180.dp)) {
        CurveGraph(curve, Modifier.matchParentSize(), compare = compare, range = RANGE, grid = true)
        Canvas(
            Modifier.matchParentSize().pointerInput(Unit) {
                fun fx(f: Float) = (log10(f / 20.0) / 3.0 * size.width).toFloat()
                fun gy(g: Float) = size.height / 2 - g.coerceIn(-RANGE, RANGE) / RANGE * (size.height / 2) * 0.9f
                detectDragGestures(
                    onDragStart = { o ->
                        active = current.filters.indices.minByOrNull { i -> val f = current.filters[i]; hypot(fx(f.freq) - o.x, gy(f.gain) - o.y) }
                            ?.takeIf { i -> val f = current.filters[i]; hypot(fx(f.freq) - o.x, gy(f.gain) - o.y) < 48.dp.toPx() } ?: -1
                    },
                    onDragEnd = { active = -1 },
                    onDragCancel = { active = -1 },
                ) { change, _ ->
                    val i = active
                    if (i < 0 || i >= current.filters.size) return@detectDragGestures
                    change.consume()
                    val x = change.position.x.coerceIn(0f, size.width.toFloat())
                    val y = change.position.y.coerceIn(0f, size.height.toFloat())
                    val freq = (20.0 * 1000.0.pow(x / size.width.toDouble())).toFloat()
                    val gain = ((size.height / 2 - y) / (size.height / 2 * 0.9f) * RANGE).coerceIn(-RANGE, RANGE)
                    val f = current.filters[i]
                    val g = if (f.type == FilterType.PEAK || abs(gain) > 0.05f) gain else f.gain
                    onEdit(current.copy(filters = current.filters.toMutableList().also { it[i] = f.copy(freq = freq, gain = (g * 10).toInt() / 10f).sanitized() }))
                }
            },
        ) {
            fun fx(f: Float) = (log10(f / 20.0) / 3.0 * size.width).toFloat()
            fun gy(g: Float) = size.height / 2 - g.coerceIn(-RANGE, RANGE) / RANGE * (size.height / 2) * 0.9f
            curve.filters.forEachIndexed { i, f ->
                val c = Offset(fx(f.freq), gy(f.gain))
                drawCircle(p.surface, (if (i == active) 11 else 8).dp.toPx(), c)
                drawCircle(p.primary, (if (i == active) 8 else 6).dp.toPx(), c)
            }
        }
    }
}

@Composable
private fun FilterList(curve: EqCurve, onEdit: (EqCurve) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableIntStateOf(-1) }
    Card(padding = 0.dp) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Title("Filters (${curve.filters.size})", Modifier.weight(1f))
            if (curve.filters.size < EqCurve.MAX_FILTERS) {
                Box(Modifier.clip(RoundedCornerShape(10.dp)).background(p.soft).clickable {
                    onEdit(curve.copy(filters = curve.filters + EqFilter(FilterType.PEAK, 1000f, 0f, 1f)))
                    open = curve.filters.size
                }.padding(6.dp)) { Icon(R.drawable.ic_add, p.primary, 18.dp, "Add filter") }
            }
        }
        curve.filters.forEachIndexed { i, f ->
            fun set(nf: EqFilter) = onEdit(curve.copy(filters = curve.filters.toMutableList().also { it[i] = nf.sanitized() }))
            Column(Modifier.fillMaxWidth().background(if (open == i) p.bg else p.surface)) {
                Row(Modifier.fillMaxWidth().clickable { open = if (open == i) -1 else i }.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tag(when (f.type) { FilterType.PEAK -> "PK"; FilterType.LOW_SHELF -> "LS"; FilterType.HIGH_SHELF -> "HS" })
                    Spacer(Modifier.width(10.dp))
                    Text("${hz(f.freq)}  ·  ${fmt(f.gain)} dB  ·  Q ${"%.2f".format(Locale.ROOT, f.q)}", Modifier.weight(1f), fontSize = 13.sp, color = p.text)
                    Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        onEdit(curve.copy(filters = curve.filters.filterIndexed { j, _ -> j != i })); open = -1
                    }.padding(4.dp)) { Icon(R.drawable.ic_trash, p.muted, 18.dp, "Remove filter") }
                }
                if (open == i) {
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Peak", f.type == FilterType.PEAK) { set(f.copy(type = FilterType.PEAK)) }
                            Chip("Low shelf", f.type == FilterType.LOW_SHELF) { set(f.copy(type = FilterType.LOW_SHELF)) }
                            Chip("High shelf", f.type == FilterType.HIGH_SHELF) { set(f.copy(type = FilterType.HIGH_SHELF)) }
                        }
                        LabeledSlider("Frequency", hz(f.freq), (log10(f.freq / 20.0) / 3.0).toFloat()) { set(f.copy(freq = (20.0 * 1000.0.pow(it.toDouble())).toFloat())) }
                        LabeledSlider("Gain", "${fmt(f.gain)} dB", (f.gain + 12f) / 24f) { set(f.copy(gain = ((it * 24f - 12f) * 10).toInt() / 10f)) }
                        LabeledSlider("Q", "%.2f".format(Locale.ROOT, f.q), (log10(f.q / 0.1) / log10(120.0)).toFloat()) { set(f.copy(q = (0.1 * 120.0.pow(it.toDouble())).toFloat())) }
                    }
                }
            }
        }
    }
}

private val TONES = listOf("Neutral" to (0f to 0f), "Warm" to (3f to -2f), "Bright" to (0f to 3f), "Less bass" to (-4f to 0f), "More bass" to (4f to 0f))

@Composable
private fun ToneCard(profile: DeviceProfile, onChange: (Float, Float) -> Unit) {
    Card {
        Title("Bass and treble")
        Sub("Added on top of the preset above.")
        Spacer(Modifier.height(6.dp))
        fun frac(v: Float) = (v + Tone.RANGE) / (2 * Tone.RANGE)
        fun value(f: Float) = (Math.round((f * 2 * Tone.RANGE - Tone.RANGE) * 2) / 2f).coerceIn(-Tone.RANGE, Tone.RANGE)
        LabeledSlider("Bass", "${fmt(profile.bass)} dB", frac(profile.bass)) { onChange(value(it), profile.treble) }
        LabeledSlider("Treble", "${fmt(profile.treble)} dB", frac(profile.treble)) { onChange(profile.bass, value(it)) }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TONES.forEach { (name, v) -> Chip(name, profile.bass == v.first && profile.treble == v.second) { onChange(v.first, v.second) } }
        }
    }
}

@Composable
private fun ShareCard(name: String, curve: EqCurve, onImport: (EqCurve) -> Unit) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    fun import(text: String?) {
        val c = text?.let { EqText.parse(it) }
        message = if (c == null) "No parametric EQ found. Use an Equalizer APO / AutoEq ParametricEQ text." else "Imported ${c.filters.size} filters as your custom curve."
        if (c != null) onImport(c)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(EqText.MAX_CHARS + 1)
                var n = 0
                while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                if (n > EqText.MAX_CHARS) null else buf.decodeToString(0, n)
            }
        }.getOrNull()
        import(text)
    }
    fun share(subject: String, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        runCatching { context.startActivity(Intent.createChooser(send, "Export EQ")) }
    }
    Card {
        Title("Import and export")
        Sub("Parametric EQ text works with Equalizer APO, Wavelet, Poweramp and others. GraphicEQ suits Wavelet's graphic import.", maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Parametric") { share("$name EQ (parametric)", EqText.toParametric(curve)) }
            SecondaryButton("GraphicEQ") { share("$name EQ (GraphicEQ)", EqText.toGraphic(curve)) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Import file") { runCatching { open.launch(arrayOf("text/*", "application/octet-stream")) } }
            SecondaryButton("Paste") {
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

@Composable
private fun ModelSearch(core: Core, onDismiss: () -> Unit, onPick: (AutoEqEntry) -> Unit) {
    val p = LocalPalette.current
    val db by core.db.collectAsState()
    var query by remember { mutableStateOf(core.monitor.headset.value?.name.orEmpty()) }
    val results = remember(query, db) { db?.search(query).orEmpty() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(p.surface).padding(16.dp)) {
            Title("Find your headphones")
            Sub("${db?.entries?.size ?: 0} models measured by the AutoEq project")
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
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(results, key = { it.name }) { e ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(e) }.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(e.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text)
                        Sub("${e.source} · ${e.form.name.lowercase().replace('_', '-')}")
                    }
                }
            }
            if (results.isEmpty()) Sub("No match. Try the brand or a shorter name.", Modifier.padding(8.dp))
        }
    }
}

fun fmt(v: Float): String = (if (v > 0) "+" else "") + "%.1f".format(Locale.ROOT, v)
fun hz(f: Float): String = if (f >= 1000) "%.1f kHz".format(Locale.ROOT, f / 1000f).replace(".0 kHz", " kHz") else "${f.toInt()} Hz"
