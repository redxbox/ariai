package com.ariai.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// Brand palette: teal #1A9CB6 is the accent (buttons, switches, selected states);
// light blue #D3E3FD is the soft tint behind it. Neutrals stay icy grey/ink.
val AriAccent: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.accent
val AriAccentSoft: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.icy
val AriOnAccent: Color @Composable @ReadOnlyComposable get() = LocalAriPalette.current.onAccent

// Menu badges and the drawer header use icy grey stops (no hue), with dark ink on top.
val AriMenuMintStart = Color(0xFFD3E3FD)
val AriMenuMintEnd = Color(0xFFD3E3FD)
val AriMenuBlueStart = Color(0xFFD3E3FD)
val AriMenuBlueEnd = Color(0xFFD3E3FD)
val AriMenuInk = Color(0xFF12181C)

// Colourful icon tiles (settings and menus): soft background with a deep ink glyph.
val AriTileBlue = Color(0xFFD3E3FD)       // bright icy blue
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
