package dev.mainstein.tunelace.ui

import androidx.compose.foundation.isSystemInDarkTheme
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
)

val LightPalette = Palette(
    primary = Color(0xFF1F3A5F), onPrimary = Color.White, accent = Color(0xFF4F86C6), bg = Color(0xFFF4F6FA),
    surface = Color.White, text = Color(0xFF14202E), muted = Color(0xFF6B7686), line = Color(0xFFE3E8F0),
    soft = Color(0xFFDCE7F5), track = Color(0xFFC9D2DE),
)

val DarkPalette = Palette(
    primary = Color(0xFF8FB6EC), onPrimary = Color(0xFF0F1620), accent = Color(0xFF6FA3EC), bg = Color(0xFF0F1620),
    surface = Color(0xFF172131), text = Color(0xFFE6ECF4), muted = Color(0xFF93A0B2), line = Color(0xFF26334A),
    soft = Color(0xFF22344F), track = Color(0xFF34445C),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun TunelaceTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) DarkPalette else LightPalette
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
