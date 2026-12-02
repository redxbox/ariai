package com.ariai.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// AriAi uses icy neutrals only: no blue or green anywhere in the app.
// The accent is the theme's ink (near-black in light mode, icy white in dark mode),
// so buttons, switches and selected states follow the same black-and-white rule.
val AriAccent: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.ink
val AriAccentSoft: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.tint
val AriOnAccent: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.onAccent

// Menu badges and the drawer header use icy grey stops (no hue), with dark ink on top.
val AriMenuMintStart = Color(0xFFDDEEF4)
val AriMenuMintEnd = Color(0xFFD4EAF1)
val AriMenuBlueStart = Color(0xFFDDEEF4)
val AriMenuBlueEnd = Color(0xFFD4EAF1)
val AriMenuInk = Color(0xFF12181C)

val AriError = Color(0xFFAD4A42)
val AriErrorSoft = Color(0xFFFBE6E2)

// Brand marks for providers: monochrome ink tones, so no brand adds blue or green.
val AriOpenAI = Color(0xFF1F272C)
val AriGemini = Color(0xFF5B82C9)
val AriAnthropic = Color(0xFFC9785A)
val AriOllama = Color(0xFF454D53)
val AriCustom = Color(0xFF6A7379)
val AriTagAmberBg = Color(0xFFF4E2B8)
val AriTagAmberFg = Color(0xFF785D2C)
