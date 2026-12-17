package com.ariai.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Icy neutral surfaces and text. Light and dark sets are switched by [AriAiTheme]. */
data class AriPalette(
    val paper: Color,
    val card: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val tint: Color,
    val fold: Color,
    val onAccent: Color,
    val icy: Color,
    /** Brand accent: buttons, switches, selected states and links. */
    val accent: Color
)

val LightAriPalette = AriPalette(
    // Icy white page and cards, near-black ink, cool grey dividers.
    paper = Color(0xFFF7F5FB),
    card = Color(0xFFFFFFFF),
    ink = Color(0xFF12181C),
    muted = Color(0xFF66727A),
    line = Color(0xFFDCE2E6),
    tint = Color(0xFFEEF2F4),
    fold = Color(0xFFDCE2E6),
    onAccent = Color(0xFFFFFFFF),
    icy = Color(0xFFD3E3FD),
    accent = Color(0xFF1A9CB6)
)

val DarkAriPalette = AriPalette(
    paper = Color(0xFF0E1215),
    card = Color(0xFF161C20),
    ink = Color(0xFFEDF3F7),
    muted = Color(0xFF97A4AD),
    line = Color(0xFF2A3339),
    tint = Color(0xFF1E262B),
    fold = Color(0xFF313D44),
    onAccent = Color(0xFF0E1215),
    icy = Color(0xFF1E4262),
    accent = Color(0xFF1A9CB6)
)

val LocalAriPalette = staticCompositionLocalOf { LightAriPalette }

/** Theme-aware neutrals. Read inside composables, so both themes work everywhere. */
val AriPaper: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.paper
val AriCard: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.card
val AriInk: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.ink
val AriMuted: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.muted
val AriLine: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.line
val AriFold: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.fold
val AriTint: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.tint
val AriIcy: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.icy
