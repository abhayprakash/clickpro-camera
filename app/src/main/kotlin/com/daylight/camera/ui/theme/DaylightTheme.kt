package com.daylight.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Pure darkroom palette anchored by warm gold light — zero Material chrome defaults.
 */
object DaylightPalette {
    val PureBlack = Color(0xFF000000)
    val DarkroomSurface = Color(0xFF101012)
    val DarkroomElevated = Color(0xFF1B1B1E)
    val WarmGold = Color(0xFFE9C46A)
    val WarmGoldSoft = Color(0x33E9C46A)
    val PureWhite = Color(0xFFFFFFFF)
    val SoftWhite = Color(0xD9FFFFFF)
    val LookUnselectedWhite = Color(0xC7FFFFFF)
    val MutedWhite = Color(0x8AFFFFFF)
    val HairlineWhite = Color(0x33FFFFFF)
    val ScrimDark = Color(0x99000000)
    val RichGlassScrim = Color(0xB8000000)
}

private val DaylightColorScheme = darkColorScheme(
    primary = DaylightPalette.WarmGold,
    onPrimary = DaylightPalette.PureBlack,
    background = DaylightPalette.PureBlack,
    onBackground = DaylightPalette.PureWhite,
    surface = DaylightPalette.DarkroomSurface,
    onSurface = DaylightPalette.PureWhite,
    surfaceVariant = DaylightPalette.DarkroomElevated,
    onSurfaceVariant = DaylightPalette.SoftWhite,
)

private val DaylightTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = 0.4.sp,
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.4.sp,
    ),
)

@Composable
fun DaylightTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DaylightColorScheme,
        typography = DaylightTypography,
        content = content,
    )
}
