package dev.mainstein.audwyn.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.mainstein.audwyn.BuildConfig
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.data.WhatsNew
import kotlinx.coroutines.flow.distinctUntilChanged


/** Shows the disclaimer on first launch, then the feature tour or the list of changes after an update. */
@Composable
fun StartNotices(core: Core) {
    // Only what decides the notice, so moving a slider doesn't recompose this.
    val first = remember { core.store.state.value }
    val state by remember { core.store.state.distinctUntilChanged { a, b -> a.disclaimerAccepted == b.disclaimerAccepted && a.seenVersion == b.seenVersion && a.onboarded == b.onboarded && a.askView == b.askView } }
        .collectAsState(first)
    val current = BuildConfig.VERSION_CODE
    when (WhatsNew.pending(state, current)) {
        WhatsNew.Notice.DISCLAIMER -> DisclaimerDialog(dismissable = false) { core.store.update { WhatsNew.accept(it, current) } }
        WhatsNew.Notice.VIEW -> ViewDialog { basic -> core.store.update { it.copy(basic = basic, askView = false) } }
        WhatsNew.Notice.FEATURES -> {
            val releases = WhatsNew.since(state.seenVersion, current)
            FeatureDialog(releases.flatMap { it.features }, title = S(R.string.new_in, releases.first().name)) {
                core.store.update { it.copy(seenVersion = current) }
            }
        }
        WhatsNew.Notice.LOG -> ChangesDialog(WhatsNew.since(state.seenVersion, current), S(R.string.updated_to, BuildConfig.VERSION_NAME)) {
            core.store.update { it.copy(seenVersion = current) }
        }
        null -> Unit
    }
}

@Composable
private fun NoticeFrame(dismissable: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Dialog(onDismiss, DialogProperties(dismissOnBackPress = dismissable, dismissOnClickOutside = dismissable, usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(horizontal = 24.dp).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(p.surface).padding(22.dp)) { content() }
    }
}

@Composable
fun DisclaimerDialog(dismissable: Boolean = true, onAccept: () -> Unit) {
    val p = LocalPalette.current
    NoticeFrame(dismissable, onAccept) {
        Text(S(R.string.before_you_start), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            Text(S(R.string.disclaimer_text), fontSize = 14.sp, color = p.muted, lineHeight = 20.sp)
        }
        Spacer(Modifier.height(18.dp))
        PrimaryButton(if (dismissable) S(R.string.close) else S(R.string.i_understand), Modifier.fillMaxWidth(), onClick = onAccept)
    }
}

/** Asked once on a new install: how much of Audwyn to show. */
@Composable
fun ViewDialog(onChoose: (Boolean) -> Unit) {
    val p = LocalPalette.current
    var basic by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
    NoticeFrame(false, {}) {
        Text(S(R.string.view_question), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            listOf(Triple(true, R.string.view_basic, R.string.view_basic_text), Triple(false, R.string.advanced, R.string.view_advanced_text)).forEach { (value, title, text) ->
                val on = basic == value
                val shape = RoundedCornerShape(18.dp)
                val edge by androidx.compose.animation.animateColorAsState(if (on) p.primary else p.line, androidx.compose.animation.core.tween(180), label = "edge")
                val width by androidx.compose.animation.core.animateDpAsState(if (on) 2.dp else 1.dp, androidx.compose.animation.core.tween(180), label = "width")
                Column(
                    Modifier.padding(top = 10.dp).fillMaxWidth().clip(shape).border(width, edge, shape)
                        .selectable(on, role = androidx.compose.ui.semantics.Role.RadioButton) { basic = value }.padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Title(S(title))
                    Spacer(Modifier.height(3.dp))
                    Text(S(text), fontSize = 13.sp, color = p.muted, lineHeight = 18.sp)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        PrimaryButton(S(R.string.view_continue), Modifier.fillMaxWidth()) { onChoose(basic) }
        Spacer(Modifier.height(10.dp))
        Sub(S(R.string.view_later), maxLines = 2)
    }
}

@Composable
fun ChangesDialog(releases: List<WhatsNew.Release>, title: String = S(R.string.what_s_new), onClose: () -> Unit) {
    val p = LocalPalette.current
    NoticeFrame(true, onClose) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            releases.forEach { r ->
                Column {
                    Text(r.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.primary)
                    Spacer(Modifier.height(4.dp))
                    r.changes.forEach { c ->
                        Row(Modifier.padding(vertical = 2.dp)) {
                            Box(Modifier.padding(top = 7.dp).size(5.dp).clip(CircleShape).background(p.accent))
                            Spacer(Modifier.width(9.dp))
                            Text(S(c), fontSize = 14.sp, color = p.text, lineHeight = 19.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        PrimaryButton(S(R.string.got_it), Modifier.fillMaxWidth(), onClick = onClose)
    }
}

/** One feature per page, with Next and a page indicator. */
@Composable
fun FeatureDialog(features: List<WhatsNew.Feature>, title: String = S(R.string.audwyn_at_a_glance), onClose: () -> Unit) {
    if (features.isEmpty()) { androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }; return }
    val p = LocalPalette.current
    var page by remember { mutableIntStateOf(0) }
    NoticeFrame(true, onClose) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.muted)
        Spacer(Modifier.height(16.dp))
        androidx.compose.animation.AnimatedContent(page.coerceIn(0, features.lastIndex), transitionSpec = { sideMotion(targetState > initialState, 8, 220) }, label = "feature") { i -> Column(Modifier.fillMaxWidth()) {
            val f = features[i]
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(p.soft), contentAlignment = Alignment.Center) {
                Icon(f.icon, p.primary, 28.dp)
            }
            Spacer(Modifier.height(14.dp))
            Text(S(f.title), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
            Spacer(Modifier.height(8.dp))
            Text(S(f.text), fontSize = 14.sp, color = p.muted, lineHeight = 20.sp, modifier = Modifier.heightIn(min = 80.dp))
        } }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                features.indices.forEach { i ->
                    val at = presence(i == page)
                    Box(Modifier.layout { dot, _ ->
                        val w = (6 + 12 * at.value).dp.roundToPx(); val h = 6.dp.roundToPx()
                        val placed = dot.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
                        layout(w, h) { placed.place(0, 0) }
                    }.drawBehind { drawRoundRect(androidx.compose.ui.graphics.lerp(p.track, p.primary, at.value), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)) })
                }
            }
            if (page > 0) { SecondaryButton(S(R.string.back)) { page-- }; Spacer(Modifier.width(8.dp)) }
            PrimaryButton(if (page < features.lastIndex) S(R.string.next) else S(R.string.done)) { if (page < features.lastIndex) page++ else onClose() }
        }
    }
}
