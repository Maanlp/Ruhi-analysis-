package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val StudioDarkColorScheme = darkColorScheme(
    primary = StudioBlue,
    onPrimary = Color.White,
    primaryContainer = StudioBlueContainer,
    onPrimaryContainer = StudioBlueOnContainer,
    secondary = StudioViolet,
    onSecondary = Color.White,
    secondaryContainer = StudioVioletContainer,
    onSecondaryContainer = StudioVioletOnContainer,
    tertiary = VerdictEmerald,
    onTertiary = Color(0xFF042117),
    background = GraphiteObsidian,
    onBackground = GraphiteTextPrimary,
    surface = GraphiteCanvas,
    onSurface = GraphiteTextPrimary,
    surfaceVariant = GraphiteSurface,
    onSurfaceVariant = GraphiteTextSecondary,
    surfaceContainerLowest = GraphiteObsidian,
    surfaceContainerLow = GraphiteCanvas,
    surfaceContainer = GraphiteSurface,
    surfaceContainerHigh = GraphiteSurfaceHigh,
    surfaceContainerHighest = GraphiteSurfaceHighest,
    outline = GraphiteBorder,
    outlineVariant = GraphiteBorderSubtle,
    error = VerdictCrimson,
    onError = Color.White,
    errorContainer = VerdictCrimsonContainer,
    onErrorContainer = Color(0xFFFFD6DF)
)

private val StudioLightColorScheme = lightColorScheme(
    primary = LightBlue,
    onPrimary = Color.White,
    primaryContainer = LightBlueContainer,
    onPrimaryContainer = Color(0xFF102060),
    secondary = LightViolet,
    onSecondary = Color.White,
    secondaryContainer = LightVioletContainer,
    onSecondaryContainer = Color(0xFF2B1065),
    tertiary = VerdictEmeraldLight,
    onTertiary = Color.White,
    background = LightCanvas,
    onBackground = LightTextPrimary,
    surface = LightCanvas,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightCanvas,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = LightSurfaceHighest,
    outline = LightBorder,
    outlineVariant = Color(0xFFE3E7F0),
    error = VerdictCrimsonLight,
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E9),
    onErrorContainer = Color(0xFF5D0A1D)
)

val StudioShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun RuhiNoirTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
