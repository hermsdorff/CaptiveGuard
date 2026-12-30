package com.captiveguard.vpn.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Legacy exports kept for convenience
val BrandBlue = Color(0xFF0B57D0)
val BrandBlueContainer = Color(0xFFD3E3FD)
val OnBrandBlueContainer = Color(0xFF041E49)
val BrandGreen = Color(0xFF146C2E)
val BrandGreenContainer = Color(0xFFC4EED0)
val BrandRed = Color(0xFFB3261E)
val BrandRedContainer = Color(0xFFF9DEDC)
val BrandAmber = Color(0xFF8A5000)
val BrandAmberContainer = Color(0xFFFFF4E5)
val AppBackground = Color(0xFFF4F7FC)
val CardSurface = Color(0xFFFFFFFF)
val SurfaceVariantSoft = Color(0xFFEAF0FA)

@Immutable
data class CaptiveGuardExtendedColors(
    val accent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val cardBorder: Color,
    val dividerSoft: Color,
    val mutedText: Color,
    val neutralContainer: Color,
    val onNeutralContainer: Color,
    val navBarSurface: Color
)

private val LightExtendedColors = CaptiveGuardExtendedColors(
    accent = Color(0xFF0B57D0),
    accentContainer = Color(0xFFD3E3FD),
    onAccentContainer = Color(0xFF041E49),
    success = Color(0xFF146C2E),
    successContainer = Color(0xFFD6F5E0),
    onSuccessContainer = Color(0xFF0A3D19),
    warning = Color(0xFF8A4B00),
    warningContainer = Color(0xFFFFF1DB),
    onWarningContainer = Color(0xFF5A2F00),
    danger = Color(0xFFB3261E),
    dangerContainer = Color(0xFFFCE8E6),
    onDangerContainer = Color(0xFF601410),
    cardBorder = Color(0xFFDFE5EE),
    dividerSoft = Color(0xFFEEF2F7),
    mutedText = Color(0xFF5C6370),
    neutralContainer = Color(0xFFE9EDF3),
    onNeutralContainer = Color(0xFF3E4552),
    navBarSurface = Color(0xFFFFFFFF)
)

private val DarkExtendedColors = CaptiveGuardExtendedColors(
    accent = Color(0xFF8AB4F8),
    accentContainer = Color(0xFF1A355B),
    onAccentContainer = Color(0xFFD3E3FD),
    success = Color(0xFF81C995),
    successContainer = Color(0xFF12361F),
    onSuccessContainer = Color(0xFFC4EED0),
    warning = Color(0xFFFDD663),
    warningContainer = Color(0xFF3C2B07),
    onWarningContainer = Color(0xFFFFE5A0),
    danger = Color(0xFFF28B82),
    dangerContainer = Color(0xFF421A18),
    onDangerContainer = Color(0xFFF9DEDC),
    cardBorder = Color(0xFF283040),
    dividerSoft = Color(0xFF1E2532),
    mutedText = Color(0xFF9AA4B4),
    neutralContainer = Color(0xFF222A38),
    onNeutralContainer = Color(0xFFC6CEDB),
    navBarSurface = Color(0xFF131822)
)

val LocalCaptiveGuardColors = staticCompositionLocalOf { LightExtendedColors }

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF3C5A86),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3E3FD),
    onSecondaryContainer = Color(0xFF041E49),
    background = Color(0xFFF4F7FC),
    onBackground = Color(0xFF181C24),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF181C24),
    surfaceVariant = Color(0xFFEAF0FA),
    onSurfaceVariant = Color(0xFF475061),
    outline = Color(0xFF7B8494),
    outlineVariant = Color(0xFFDFE5EE),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFFCE8E6),
    onErrorContainer = Color(0xFF601410)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF1A355B),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFFA8C7FA),
    onSecondary = Color(0xFF0D2D5E),
    secondaryContainer = Color(0xFF1A355B),
    onSecondaryContainer = Color(0xFFD3E3FD),
    background = Color(0xFF0E121A),
    onBackground = Color(0xFFE6EAF2),
    surface = Color(0xFF161C27),
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = Color(0xFF1E2634),
    onSurfaceVariant = Color(0xFFB5BECE),
    outline = Color(0xFF5D6677),
    outlineVariant = Color(0xFF283040),
    error = Color(0xFFF28B82),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF421A18),
    onErrorContainer = Color(0xFFF9DEDC)
)

object CaptiveGuardThemeTokens {
    val colors: CaptiveGuardExtendedColors
        @Composable
        get() = LocalCaptiveGuardColors.current
}

@Composable
fun CaptiveGuardTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalCaptiveGuardColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
