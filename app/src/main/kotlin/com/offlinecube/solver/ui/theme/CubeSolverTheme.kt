package com.offlinecube.solver.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Shared dark-first palette tokens matching the OpenGL ES 3.0 stage and feature UIs. */
object CubeThemeColors {
    val Background = Color(0xFF0E1117)
    val Surface = Color(0xFF161B22)
    val SurfaceElevated = Color(0xFF1F2630)
    val SurfaceHighest = Color(0xFF262E3B)
    val Outline = Color(0xFF30363D)
    val OutlineVariant = Color(0xFF262E3B)
    val TextPrimary = Color(0xFFF0F6FC)
    val TextSecondary = Color(0xFF9EAAB8)
    val PrimaryCyan = Color(0xFF3DC2FF)
    val OnPrimary = Color(0xFF041C2B)
    val PrimaryContainer = Color(0xFF0E3A5C)
    val OnPrimaryContainer = Color(0xFFCDEEFF)
    val SecondaryBlue = Color(0xFF58A6FF)
    val SecondaryContainer = Color(0xFF1F6FEB)
    val SuccessGreen = Color(0xFF3FB950)
    val ErrorCoral = Color(0xFFFF5C6A)
    val OnError = Color(0xFF2D060A)
    val ErrorContainer = Color(0xFF491219)
    val OnErrorContainer = Color(0xFFFFD8DC)
}

private val CubeDarkColorScheme = darkColorScheme(
    primary = CubeThemeColors.PrimaryCyan,
    onPrimary = CubeThemeColors.OnPrimary,
    primaryContainer = CubeThemeColors.PrimaryContainer,
    onPrimaryContainer = CubeThemeColors.OnPrimaryContainer,
    secondary = CubeThemeColors.SecondaryBlue,
    onSecondary = CubeThemeColors.OnPrimary,
    secondaryContainer = CubeThemeColors.SecondaryContainer,
    onSecondaryContainer = CubeThemeColors.TextPrimary,
    tertiary = CubeThemeColors.SuccessGreen,
    onTertiary = Color(0xFF04210B),
    background = CubeThemeColors.Background,
    onBackground = CubeThemeColors.TextPrimary,
    surface = CubeThemeColors.Surface,
    onSurface = CubeThemeColors.TextPrimary,
    surfaceVariant = CubeThemeColors.SurfaceElevated,
    onSurfaceVariant = CubeThemeColors.TextSecondary,
    surfaceContainerLowest = CubeThemeColors.Background,
    surfaceContainerLow = CubeThemeColors.Surface,
    surfaceContainer = CubeThemeColors.SurfaceElevated,
    surfaceContainerHigh = CubeThemeColors.SurfaceHighest,
    surfaceContainerHighest = Color(0xFF2E3746),
    outline = CubeThemeColors.Outline,
    outlineVariant = CubeThemeColors.OutlineVariant,
    error = CubeThemeColors.ErrorCoral,
    onError = CubeThemeColors.OnError,
    errorContainer = CubeThemeColors.ErrorContainer,
    onErrorContainer = CubeThemeColors.OnErrorContainer,
)

private val CubeTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
    ),
)

/**
 * Dark-first Material 3 theme tuned for the `#0E1117` 3D cube stage and elevated charcoal panels.
 */
@Composable
fun CubeSolverTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CubeDarkColorScheme,
        typography = CubeTypography,
        content = content,
    )
}
