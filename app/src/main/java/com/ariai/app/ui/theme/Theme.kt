package com.ariai.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = DarkAriPalette.ink,
    onPrimary = DarkAriPalette.paper,
    primaryContainer = DarkAriPalette.fold,
    onPrimaryContainer = DarkAriPalette.ink,
    secondary = DarkAriPalette.muted,
    onSecondary = DarkAriPalette.paper,
    secondaryContainer = DarkAriPalette.tint,
    onSecondaryContainer = DarkAriPalette.ink,
    tertiary = DarkAriPalette.muted,
    onTertiary = DarkAriPalette.paper,
    tertiaryContainer = DarkAriPalette.tint,
    onTertiaryContainer = DarkAriPalette.ink,
    background = DarkAriPalette.paper,
    surface = DarkAriPalette.card,
    surfaceVariant = DarkAriPalette.tint,
    onBackground = DarkAriPalette.ink,
    onSurface = DarkAriPalette.ink,
    onSurfaceVariant = DarkAriPalette.muted,
    outline = DarkAriPalette.line,
    outlineVariant = DarkAriPalette.fold,
    error = Color(0xFFFFB4AB)
)

private val LightColorScheme = lightColorScheme(
    primary = LightAriPalette.ink,
    onPrimary = LightAriPalette.card,
    primaryContainer = LightAriPalette.tint,
    onPrimaryContainer = LightAriPalette.ink,
    secondary = LightAriPalette.muted,
    onSecondary = LightAriPalette.card,
    secondaryContainer = LightAriPalette.tint,
    onSecondaryContainer = LightAriPalette.ink,
    tertiary = LightAriPalette.muted,
    onTertiary = LightAriPalette.card,
    tertiaryContainer = LightAriPalette.tint,
    onTertiaryContainer = LightAriPalette.ink,
    background = LightAriPalette.paper,
    surface = LightAriPalette.card,
    surfaceVariant = LightAriPalette.tint,
    onBackground = LightAriPalette.ink,
    onSurface = LightAriPalette.ink,
    onSurfaceVariant = LightAriPalette.muted,
    outline = LightAriPalette.line,
    outlineVariant = LightAriPalette.fold,
    error = AriError
)

// A softer, more continuous corner rhythm for AriAi's main surfaces and controls.
private val AriShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(30.dp),
    extraLarge = RoundedCornerShape(38.dp)
)

@Suppress("UNUSED_PARAMETER")
@Composable
fun AriAiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val palette = if (darkTheme) DarkAriPalette else LightAriPalette
    // Wallpaper colours are never used: they can bring blue or green into the app.
    val dynamicScheme = false
    val baseScheme = when {
        dynamicScheme && darkTheme -> dynamicDarkColorScheme(context)
        dynamicScheme -> dynamicLightColorScheme(context)
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    // AriAi keeps its icy neutral palette in every mode.
    val colorScheme = baseScheme.copy(
        background = palette.paper,
        surface = palette.card,
        surfaceVariant = palette.tint,
        onBackground = palette.ink,
        onSurface = palette.ink,
        onSurfaceVariant = palette.muted,
        outline = palette.line,
        outlineVariant = palette.fold
    )
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            window.navigationBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalAriPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AriShapes,
            content = content
        )
    }
}
