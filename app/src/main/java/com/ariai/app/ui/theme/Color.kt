package com.ariai.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// AriAi uses icy neutrals only: no blue or green anywhere in the app.
// The accent is the theme's ink (near-black in light mode, icy white in dark mode),
// so buttons, switches and selected states follow the same black-and-white rule.
val AriAccent: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.ink
val AriAccentSoft: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.icy
val AriOnAccent: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.onAccent

// Menu badges and the drawer header use icy grey stops (no hue), with dark ink on top.
val AriMenuMintStart = Color(0xFFBFE3F0)
val AriMenuMintEnd = Color(0xFFB0DCEB)
val AriMenuBlueStart = Color(0xFFBFE3F0)
val AriMenuBlueEnd = Color(0xFFB0DCEB)
val AriMenuInk = Color(0xFF12181C)

val AriError = Color(0xFFAD4A42)
val AriErrorSoft = Color(0xFFFBE6E2)

// Brand marks for providers: monochrome ink tones, so no brand adds blue or green.
val AriOpenAI = Color(0xFF10A37F)
val AriGemini = Color(0xFF4285F4)
val AriAnthropic = Color(0xFFD97757)
val AriOllama = Color(0xFF1F2328)
val AriCustom = Color(0xFF4FA8C8)
val AriTagAmberBg = Color(0xFFF4E2B8)
val AriTagAmberFg = Color(0xFF785D2C)
