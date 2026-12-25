package dev.mainstein.audwyn.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S

/** A page opened from a tab (a tool, a settings group): a back arrow and a title over the usual scrolling column. */
@Composable
fun SubPage(
    title: String, onBack: () -> Unit, icon: Int? = null, tint: Color? = null, subtitle: String? = null,
    trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    Screen {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = S(R.string.back), onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(R.drawable.ic_back, p.text, 24.dp, S(R.string.back)) }
            Spacer(Modifier.width(4.dp))
            if (icon != null && tint != null) { IconBadge(icon, tint, 36.dp); Spacer(Modifier.width(12.dp)) }
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text(title, Modifier.semantics { heading() }, fontSize = if (icon != null) 20.sp else 22.sp, fontWeight = FontWeight.Bold, color = p.text)
                if (subtitle != null) Sub(subtitle)
            }
            trailing()
        }
        content()
    }
}

/** A rounded square behind an icon, tinted with the icon's colour. */
@Composable
fun IconBadge(icon: Int, tint: Color, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, tint, size * 0.5f)
    }
}

/** [text] in capitals. Turkish has a dotted İ of its own; the other languages here, English on a phone set to something else included, don't. */
internal fun capitals(text: String, locale: java.util.Locale): String = text.uppercase(if (locale.language == "tr") locale else java.util.Locale.ROOT)

/** A section label above a group of cards. */
@Composable
fun SectionLabel(text: String) {
    Text(
        capitals(text, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), Modifier.padding(start = 6.dp, top = 6.dp), fontSize = 12.sp, letterSpacing = 0.6.sp,
        fontWeight = FontWeight.Bold, color = LocalPalette.current.muted,
    )
}

/** Tool colours: four blues, from sky to navy, so the tools stay in the app's blue family. Neutral on OLED. */
object ToolColors {
    val blue: Color @Composable get() = LocalPalette.current.tools[0]
    val sky: Color @Composable get() = LocalPalette.current.tools[1]
    val indigo: Color @Composable get() = LocalPalette.current.tools[2]
    val steel: Color @Composable get() = LocalPalette.current.tools[3]
}

/** A small (i) that opens a plain explanation, for screens whose terms aren't obvious. */
@Composable
fun InfoButton(title: String, text: String) {
    val p = LocalPalette.current
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = S(R.string.what_is_this)) { open = true },
        contentAlignment = Alignment.Center,
    ) { Icon(R.drawable.ic_info, p.muted, 20.dp, S(R.string.what_is_this)) }
    if (open) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { androidx.compose.material3.TextButton({ open = false }) { Text(S(R.string.ok)) } },
        title = { Text(title) },
        text = { Text(text) },
    )
}

/** The page of an app, Audwyn's own by default, in Android's settings: battery use, permissions, force stop. */
fun openAppSettings(context: android.content.Context, pkg: String = context.packageName) {
    runCatching {
        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", pkg, null)))
    }
}

/** Whether Android may close Audwyn in the background, read again whenever the user comes back from the settings. */
@Composable
fun BackgroundRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val p = LocalPalette.current
    var free by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        free = context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        onPauseOrDispose { }
    }
    Card(padding = 0.dp) {
        ListRow(
            S(R.string.background_battery), if (free) S(R.string.background_free) else S(R.string.background_limited),
            onClick = { openAppSettings(context) },
        ) { Icon(if (free) R.drawable.ic_check else R.drawable.ic_chevron, if (free) p.primary else p.muted, 18.dp) }
    }
}

/** Android's own mono audio switch (in Accessibility): its state, and a tap to open it. Apps can't change it. */
@Composable
fun MonoAudioRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var on by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        on = runCatching { android.provider.Settings.System.getInt(context.contentResolver, "master_mono", 0) == 1 }.getOrDefault(false)
        onPauseOrDispose { }
    }
    Card(padding = 0.dp) {
        ListRow(S(R.string.mono_audio), (if (on) S(R.string.on) else S(R.string.off)) + " · " + S(R.string.mono_audio_hint), onClick = {
            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }) { Icon(R.drawable.ic_chevron, LocalPalette.current.muted, 18.dp) }
    }
}
