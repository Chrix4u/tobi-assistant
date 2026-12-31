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

private val TobiBlue = Color(0xFF1A56A0)
private val TobiBlueDark = Color(0xFF0D2E5C)
private val TobiYellow = Color(0xFFF5C211)

private val LightColors: ColorScheme = lightColorScheme(
    primary = TobiBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FA),
    onPrimaryContainer = TobiBlueDark,
    secondary = Color(0xFF545F70),
    tertiary = Color(0xFF6B5778),
    background = Color(0xFFFAFAF7),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE1E5EC),
    onBackground = Color(0xFF191C20),
    onSurface = Color(0xFF191C20)
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFA8C8F5),
    onPrimary = Color(0xFF0A2A55),
    primaryContainer = TobiBlueDark,
    onPrimaryContainer = Color(0xFFD3E3FA),
    secondary = Color(0xFFBBC7DB),
    tertiary = Color(0xFFD6BEE4),
    background = Color(0xFF101318),
    surface = Color(0xFF161A20),
    surfaceVariant = Color(0xFF43474E),
    onBackground = Color(0xFFE1E2E8),
    onSurface = Color(0xFFE1E2E8)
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

/** Highlight color for the sentence currently being spoken. */
val HighlightYellow = TobiYellow

@Composable
fun TobiTheme(
    themeMode: ThemeMode,
    fontScale: Float,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = tobiTypography(fontScale),
        content = content
    )
}
