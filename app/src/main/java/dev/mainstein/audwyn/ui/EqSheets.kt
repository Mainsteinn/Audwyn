package dev.mainstein.audwyn.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.GraphicEq
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.AutoEqEntry
import dev.mainstein.audwyn.data.AutoEqEntry as Entry
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Takes over the sound of another saved headset. */
@Composable
internal fun CopyCard(core: Core, address: String, profile: DeviceProfile) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    val others = state.devices.filterKeys { it != address }
    if (others.isEmpty()) return
    val undoBar = LocalUndo.current
    Card(padding = 0.dp) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
            Title(S(R.string.copy_from_another))
            Sub(S(R.string.copy_from_another_text))
        }
        others.entries.forEachIndexed { i, (_, other) ->
            if (i > 0) androidx.compose.material3.HorizontalDivider(color = p.line)
            val name = Labels.of(other, S(R.string.headset))
            // A correction measured for another model would only sound wrong here, see withSoundOf.
            val keeps = other.preset.kind == PresetKind.AUTOEQ && other.model != profile.model
            ListRow(name, presetLabel(other.preset, other) + if (keeps) " · " + S(R.string.copy_keeps_model) else "", onClick = {
                val before = core.store.state.value.devices[address]
                core.store.updateDevice(address) { it.withSoundOf(other) }
                undoBar.show(S(R.string.copied_from, name)) { if (before != null) core.store.updateDevice(address) { it.withSoundOf(before) } }
            }) { Icon(R.drawable.ic_chevron, p.muted, 18.dp) }
        }
    }
}

@Composable
internal fun ShareCard(name: String, curve: EqCurve, profileText: () -> String, onImport: (EqCurve) -> Unit) {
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
        Sub(S(R.string.parametric_eq_text_works_with_equalizer))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(S(R.string.parametric)) { share(S(R.string.eq_parametric, name), EqText.toParametric(curve)) }
            SecondaryButton(S(R.string.graphiceq)) { share(S(R.string.eq_graphiceq, name), EqText.toGraphic(curve)) }
            SecondaryButton(S(R.string.profile)) { share(S(R.string.sound_profile, name), profileText()) }
        }
        Spacer(Modifier.height(8.dp))
        Wrap {
            PrimaryButton(S(R.string.import_file)) { runCatching { open.launch(arrayOf("text/*", "application/json", "application/octet-stream")) } }
            SecondaryButton(S(R.string.paste)) {
                val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                import(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.take(EqText.MAX_CHARS + 1))
            }
        }
        Expand(message != null) { Sub(lastOf(message, ""), Modifier.padding(top = 8.dp)) }
    }
}

/** How it is worn, or null when that isn't known. */
internal fun formLabel(f: dev.mainstein.audwyn.data.Form): Int? = when (f) {
    dev.mainstein.audwyn.data.Form.IN_EAR -> R.string.in_ear
    dev.mainstein.audwyn.data.Form.EARBUD -> R.string.earbud
    dev.mainstein.audwyn.data.Form.OVER_EAR -> R.string.over_ear
    dev.mainstein.audwyn.data.Form.OTHER -> null
}

/** What a search found, with the brand it was for: the results stay up a moment while the next name is typed. */
private class ModelHits(val exact: List<AutoEqEntry>, val ofBrand: List<AutoEqEntry>, val brand: String)

@Composable
internal fun ModelSearch(core: Core, name: String, onDismiss: () -> Unit, onPick: (AutoEqEntry) -> Unit) {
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
                val hint = S(R.string.find_your_headphones)
                BasicTextField(
                    query, { query = it.take(80) }, Modifier.weight(1f).semantics { contentDescription = hint }, singleLine = true,
                    textStyle = TextStyle(color = p.text, fontSize = 15.sp), cursorBrush = SolidColor(p.primary),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(S(R.string.all), form == null) { form = null }
                listOf(dev.mainstein.audwyn.data.Form.IN_EAR, dev.mainstein.audwyn.data.Form.EARBUD, dev.mainstein.audwyn.data.Form.OVER_EAR)
                    .forEach { f -> Chip(S(formLabel(f)!!), form == f) { form = f } }
            }
            val shownList = results.ifEmpty { fallback }
            if (results.isEmpty() && fallback.isNotEmpty()) Sub(S(R.string.no_exact_match_models_from, found?.brand.orEmpty()), Modifier.padding(start = 8.dp, top = 8.dp))
            if (shownList.size >= 60) Sub(S(R.string.showing_the_first_type_more_of), Modifier.padding(start = 8.dp, top = 6.dp))
            Spacer(Modifier.height(4.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(shownList, key = { it.name }) { e ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(e) }.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(e.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text)
                        Sub(listOfNotNull(e.source, formLabel(e.form)?.let { S(it) }).joinToString(" · "), maxLines = 1)
                    }
                }
            }
            if (found != null && shownList.isEmpty()) Sub(S(R.string.no_match_try_the_brand_or), Modifier.padding(8.dp))
        }
    }
}

/** Ready-made starting points, each with a preview of its shape. Picking one replaces the custom curve (Undo restores it). */
@Composable
internal fun TemplatesCard(model: Entry?, onPick: (EqCurve) -> Unit) {
    val p = LocalPalette.current
    val items = remember(model) { buildList {
        model?.let { add(S(R.string.recommended) to it.curve) }
        GraphicEq.TEMPLATES.forEach { (name, g) -> add(Labels.of(name) to GraphicEq.curve(g, -(g.maxOrNull() ?: 0f).coerceAtLeast(0f))) }
    } }
    Card(padding = 0.dp) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
            Title(S(R.string.templates))
            Sub(S(R.string.start_from_one_then_adjust_the))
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

/** The user's own named curves: save the current sound, pick one back, delete it. Shared by every headset. */
@Composable
internal fun SavedCard(core: Core, address: String, profile: DeviceProfile, current: EqCurve, onPick: (PresetRef) -> Unit) {
    val p = LocalPalette.current
    val state by core.store.state.collectAsState()
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val chosen = profile.preset.takeIf { it.kind == PresetKind.SAVED }?.name
    val undoBar = LocalUndo.current
    Card {
        Wrap(Modifier.fillMaxWidth(), gap = 0.dp, apart = true) {
            Title(S(R.string.my_presets), Modifier.padding(end = 8.dp))
            Row {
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
        }
        if (state.saved.isEmpty()) Sub(S(R.string.save_the_sound_you_hear_now))
        else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.saved.keys.forEach { n -> Chip(n, chosen == n) { onPick(PresetRef(PresetKind.SAVED, n)) } }
        }
        Expand(naming) {
            if (state.saved.size >= AppState.MAX_SAVED) Sub(S(R.string.presets_is_the_limit_type_an, AppState.MAX_SAVED), Modifier.padding(top = 8.dp))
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
