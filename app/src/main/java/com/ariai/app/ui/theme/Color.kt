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
val AriMenuMintStart = Color(0xFF9DD2FE)
val AriMenuMintEnd = Color(0xFF9DD2FE)
val AriMenuBlueStart = Color(0xFF9DD2FE)
val AriMenuBlueEnd = Color(0xFF9DD2FE)
val AriMenuInk = Color(0xFF12181C)

// Colourful icon tiles (settings and menus): soft background with a deep ink glyph.
val AriTileBlue = Color(0xFF9DD2FE)       // bright icy blue
val AriTileBlueInk = Color(0xFF0B4A6E)
val AriTilePurple = Color(0xFFE3D8FB)
val AriTilePurpleInk = Color(0xFF4A2D9C)
val AriTileGreen = Color(0xFFCDF2E4)      // icy green
val AriTileGreenInk = Color(0xFF0E6B52)
val AriTileOrange = Color(0xFFFFDCB8)
val AriTileOrangeInk = Color(0xFF8F4400)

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
