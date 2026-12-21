package dev.mainstein.audwyn.ui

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

@Immutable
data class Palette(
    val primary: Color, val onPrimary: Color, val accent: Color, val bg: Color, val surface: Color,
    val text: Color, val muted: Color, val line: Color, val soft: Color, val track: Color,
    /** Low battery and destructive actions. */
    val danger: Color = Color(0xFFD0483B), val warn: Color = Color(0xFFE09A2B),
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

@Composable
fun AudwynTheme(dynamic: Boolean = false, mode: Int = AppTheme.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) { AppTheme.LIGHT -> false; AppTheme.DARK -> true; else -> isSystemInDarkTheme() }
    val context = LocalContext.current
    // A chosen light or dark mode can differ from the system's: the status and navigation bar icons follow the app.
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val p = if (dynamic && Build.VERSION.SDK_INT >= 31) dynamicPalette(context, dark) else if (dark) DarkPalette else LightPalette
    val scheme = if (dark) darkColorScheme(
        primary = p.primary, onPrimary = p.onPrimary, secondary = p.accent, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.soft, outline = p.line,
    ) else lightColorScheme(
        primary = p.primary, onPrimary = p.onPrimary, secondary = p.accent, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.soft, outline = p.line,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Light or dark: follow the system, or always one of them. */
object AppTheme {
    const val SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2
}
