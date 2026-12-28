package com.bitcoinai.analyst.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AppColors {
    val Background = Color(0xFF0B1118)
    val Surface = Color(0xFF121A24)
    val SurfaceVariant = Color(0xFF1A2430)
    val SurfaceHigh = Color(0xFF202C3A)
    val Outline = Color(0xFF2A3644)
    val Primary = Color(0xFFF7931A)
    val Secondary = Color(0xFF4FC3F7)
    val Tertiary = Color(0xFF26A17B)
    val Bullish = Color(0xFF26A17B)
    val Bearish = Color(0xFFEF5350)
    val Neutral = Color(0xFF9AA7B4)
    val TextPrimary = Color(0xFFE6EDF3)
    val TextSecondary = Color(0xFF9AA7B4)
    val Warning = Color(0xFFFFB74D)
}

private val AnalystColorScheme = darkColorScheme(
    primary = AppColors.Primary,
    onPrimary = Color(0xFF1A1000),
    primaryContainer = Color(0xFF3A2A12),
    onPrimaryContainer = Color(0xFFFFD9A8),
    secondary = AppColors.Secondary,
    onSecondary = Color(0xFF00202E),
    secondaryContainer = Color(0xFF12303F),
    onSecondaryContainer = Color(0xFFBFE9FF),
    tertiary = AppColors.Tertiary,
    onTertiary = Color(0xFF002017),
    background = AppColors.Background,
    onBackground = AppColors.TextPrimary,
    surface = AppColors.Surface,
    onSurface = AppColors.TextPrimary,
    surfaceVariant = AppColors.SurfaceVariant,
    onSurfaceVariant = AppColors.TextSecondary,
    outline = AppColors.Outline,
    outlineVariant = AppColors.Outline,
    error = AppColors.Bearish,
    onError = Color(0xFF2A0505),
    errorContainer = Color(0xFF4A1515),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainer = AppColors.Surface,
    surfaceContainerHigh = AppColors.SurfaceVariant,
    surfaceContainerHighest = AppColors.SurfaceHigh,
    surfaceContainerLow = AppColors.Surface,
)

private val AnalystTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp,
    ),
)

@Composable
fun BitcoinAnalystTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AnalystColorScheme,
        typography = AnalystTypography,
        content = content,
    )
}
