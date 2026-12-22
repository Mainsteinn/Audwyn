package dev.mainstein.audwyn.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

@Immutable
data class Palette(
    val primary: Color, val onPrimary: Color, val accent: Color, val bg: Color, val surface: Color,
    val text: Color, val muted: Color, val line: Color, val soft: Color, val track: Color,
    /** Low battery and destructive actions. */
    val danger: Color = Color(0xFFD0483B), val warn: Color = Color(0xFFE09A2B),
    /** The listening card: a deep gradient that white text and bars sit on. */
    val hero: List<Color> = listOf(Color(0xFF1E3A5F), Color(0xFF2F5F99)), val heroBar: Color = Color(0xFF8DB8F2),
    /** The undo bar and its action. */
    val snack: Color = Color(0xFF14223A), val snackAction: Color = Color(0xFF9FC3FF),
    /** Icon colours of the tools and settings groups, see [ToolColors]. */
    val tools: List<Color> = listOf(Color(0xFF3A7BD5), Color(0xFF1C9AD6), Color(0xFF4A5FD0), Color(0xFF2D6AA8)),
)

val LightPalette = Palette(
    primary = Color(0xFF1F3A5F), onPrimary = Color.White, accent = Color(0xFF4F86C6), bg = Color(0xFFF4F6FA),
    surface = Color.White, text = Color(0xFF14202E), muted = Color(0xFF6B7686), line = Color(0xFFE3E8F0),
    soft = Color(0xFFDCE7F5), track = Color(0xFFC9D2DE),
)

val DarkPalette = Palette(
    primary = Color(0xFF8FB6EC), onPrimary = Color(0xFF0F1620), accent = Color(0xFF6FA3EC), bg = Color(0xFF0F1620),
    surface = Color(0xFF172131), text = Color(0xFFE6ECF4), muted = Color(0xFF93A0B2), line = Color(0xFF26334A),
    soft = Color(0xFF22344F), track = Color(0xFF34445C), danger = Color(0xFFF08A7E), warn = Color(0xFFF2B85C),
)

/** Pure black, so OLED pixels switch off, with neutral greys and white instead of the blues. Only the graphs keep one ice-blue accent. */
val OledPalette = Palette(
    primary = Color(0xFFF2F2F2), onPrimary = Color.Black, accent = Color(0xFF8FD3F4), bg = Color.Black,
    surface = Color(0xFF0F0F0F), text = Color(0xFFF2F2F2), muted = Color(0xFF9E9E9E), line = Color(0xFF262626),
    soft = Color(0xFF262626), track = Color(0xFF454545), danger = Color(0xFFF08A7E), warn = Color(0xFFF2B85C),
    hero = listOf(Color(0xFF161616), Color(0xFF2B2B2B)), heroBar = Color(0xFF8A8A8A),
    snack = Color(0xFF2B2B2B), snackAction = Color.White,
    tools = List(4) { Color(0xFFDADADA) },
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

@RequiresApi(31)
/** The palette from the wallpaper colours (Android 12 and later), mapped onto the app's roles. */
fun dynamicPalette(context: Context, dark: Boolean): Palette {
    val c = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    return Palette(
        primary = c.primary, onPrimary = c.onPrimary, accent = c.tertiary,
        bg = if (dark) c.surface else c.surfaceContainer,
        surface = if (dark) c.surfaceContainerHigh else c.surfaceContainerLowest,
        text = c.onSurface, muted = c.onSurfaceVariant, line = c.outlineVariant, soft = c.secondaryContainer,
        track = c.outline.copy(alpha = 0.55f), danger = c.error,
    )
}

/** The palette for a theme. On OLED the wallpaper only gives the highlights; backgrounds stay black and grey. */
fun paletteFor(context: Context, dynamic: Boolean, dark: Boolean, oled: Boolean): Palette {
    val wall = if (dynamic && Build.VERSION.SDK_INT >= 31) dynamicPalette(context, dark) else null
    return when {
        oled -> wall?.let { OledPalette.copy(primary = it.primary, onPrimary = it.onPrimary, accent = it.accent, tools = List(4) { _ -> it.primary }) } ?: OledPalette
        else -> wall ?: if (dark) DarkPalette else LightPalette
    }
}

@Composable
fun AudwynTheme(dynamic: Boolean = false, mode: Int = AppTheme.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) { AppTheme.LIGHT -> false; AppTheme.DARK, AppTheme.OLED -> true; else -> isSystemInDarkTheme() }
    val context = LocalContext.current
    val p = paletteFor(context, dynamic, dark, mode == AppTheme.OLED)
    // A chosen light or dark mode can differ from the system's: the status and navigation bar icons follow the app.
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
            // The window behind the app too: no light edge while a keyboard or a transition uncovers it.
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(p.bg.toArgb()))
        }
    }
    val scheme = if (dark) darkColorScheme(
        primary = p.primary, onPrimary = p.onPrimary, secondary = p.accent, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.soft, outline = p.line, surfaceContainerHigh = p.surface,
    ) else lightColorScheme(
        primary = p.primary, onPrimary = p.onPrimary, secondary = p.accent, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.soft, outline = p.line, surfaceContainerHigh = p.surface,
    )
    CompositionLocalProvider(LocalPalette provides glide(p)) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** [target], reached in a short blend when the theme changes while the app is open instead of a flash. */
@Composable
private fun glide(target: Palette): Palette {
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val t = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target == to) return@LaunchedEffect
        from = lerp(from, to, t.value)
        t.snapTo(0f)
        to = target
        t.animateTo(1f, tween(240))
    }
    return if (t.value >= 1f) to else lerp(from, to, t.value)
}

private fun lerp(a: Palette, b: Palette, t: Float): Palette {
    fun mix(x: Color, y: Color) = lerp(x, y, t)
    fun mix(x: List<Color>, y: List<Color>) = y.mapIndexed { i, c -> lerp(x.getOrElse(i) { c }, c, t) }
    return Palette(
        mix(a.primary, b.primary), mix(a.onPrimary, b.onPrimary), mix(a.accent, b.accent), mix(a.bg, b.bg), mix(a.surface, b.surface),
        mix(a.text, b.text), mix(a.muted, b.muted), mix(a.line, b.line), mix(a.soft, b.soft), mix(a.track, b.track),
        mix(a.danger, b.danger), mix(a.warn, b.warn), mix(a.hero, b.hero), mix(a.heroBar, b.heroBar),
        mix(a.snack, b.snack), mix(a.snackAction, b.snackAction), mix(a.tools, b.tools),
    )
}

/** Follow the system, or always light, dark or pure black. */
object AppTheme {
    const val SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2
    const val OLED = 3
}
