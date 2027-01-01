package com.lightworldtech.tobiassistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.lightworldtech.tobiassistant.data.repository.ThemeMode

/**
 * Tobi design system (TA-001A §4): premium palettes for light and dark, plus
 * a dedicated HIGH-CONTRAST scheme (black/white/yellow) for the accessibility
 * mode. The palette mirrors the Windows design system so the product feels
 * like one product across platforms.
 */

private val Primary = Color(0xFF2F6FED)
private val PrimaryDark = Color(0xFF8FB1FF)
private val AccentYellow = Color(0xFFFFD400)

private val LightColors: ColorScheme = lightColorScheme(
    primary = Primary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EBFD),
    onPrimaryContainer = Color(0xFF16286B),
    secondary = Color(0xFF545F70),
    secondaryContainer = Color(0xFFEEF0F6),
    tertiary = Color(0xFF6B5778),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF1B1E28),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1E28),
    surfaceVariant = Color(0xFFEEF0F6),
    onSurfaceVariant = Color(0xFF5A6172),
    outline = Color(0xFFE2E6EF),
    error = Color(0xFFC62828)
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = Color(0xFF11182E),
    primaryContainer = Color(0xFF242E4A),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFFA8AFBF),
    secondaryContainer = Color(0xFF262A34),
    tertiary = Color(0xFFD6BEE4),
    background = Color(0xFF14161C),
    onBackground = Color(0xFFECEEF4),
    surface = Color(0xFF1D2028),
    onSurface = Color(0xFFECEEF4),
    surfaceVariant = Color(0xFF262A34),
    onSurfaceVariant = Color(0xFFA8AFBF),
    outline = Color(0xFF343946),
    error = Color(0xFFFF8A80)
)

/** §4 high-contrast accessibility mode: maximum contrast, no subtle greys. */
private val HighContrastColors: ColorScheme = darkColorScheme(
    primary = AccentYellow,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF332B00),
    onPrimaryContainer = AccentYellow,
    secondary = Color.White,
    secondaryContainer = Color(0xFF111111),
    tertiary = AccentYellow,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF111111),
    onSurfaceVariant = Color(0xFFE0E0E0),
    outline = Color.White,
    error = Color(0xFFFF6B6B)
)

/** Extra-large, high-legibility type scaled by the user's font-size setting. */
fun tobiTypography(fontScale: Float): Typography {
    fun sp(value: Int) = (value * fontScale).sp
    return Typography(
        displaySmall = TextStyle(fontSize = sp(40), fontWeight = FontWeight.Bold, lineHeight = sp(48)),
        headlineMedium = TextStyle(fontSize = sp(30), fontWeight = FontWeight.SemiBold, lineHeight = sp(38)),
        titleLarge = TextStyle(fontSize = sp(24), fontWeight = FontWeight.SemiBold, lineHeight = sp(32)),
        titleMedium = TextStyle(fontSize = sp(20), fontWeight = FontWeight.Medium, lineHeight = sp(28)),
        bodyLarge = TextStyle(fontSize = sp(20), lineHeight = sp(32)),
        bodyMedium = TextStyle(fontSize = sp(17), lineHeight = sp(26)),
        labelLarge = TextStyle(fontSize = sp(17), fontWeight = FontWeight.Medium, lineHeight = sp(24)),
        labelMedium = TextStyle(fontSize = sp(15), lineHeight = sp(20))
    )
}

/**
 * Highlight color for the sentence currently being spoken. Theme-aware:
 * a translucent yellow in light/dark, solid yellow with black text in
 * high contrast. NEVER changes font weight (§1: no layout shift).
 */
val ColorScheme.sentenceHighlight: Color
    get() = if (this == HighContrastColors) AccentYellow else Color(0xFFFFE182).copy(alpha = 0.9f)

/** Legacy alias kept for existing call sites; prefer sentenceHighlight. */
val HighlightYellow = Color(0xFFF5C211)

@Composable
fun TobiTheme(
    themeMode: ThemeMode,
    fontScale: Float,
    content: @Composable () -> Unit
) {
    val scheme = when (themeMode) {
        ThemeMode.SYSTEM -> if (isSystemInDarkTheme()) DarkColors else LightColors
        ThemeMode.LIGHT -> LightColors
        ThemeMode.DARK -> DarkColors
        ThemeMode.HIGH_CONTRAST -> HighContrastColors
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = tobiTypography(fontScale),
        content = content
    )
}
