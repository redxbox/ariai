package com.ariai.app.ui.theme

import androidx.compose.ui.graphics.Color

// Icy teal #1AB2B3 (sampled from the supplied colour reference) is AriAi's single accent family.
val AriAccent = Color(0xFF1AB2B3)
val AriAccentLight = Color(0xFF7FD9DA)
val AriAccentDark = Color(0xFF0C7D80)
val AriAccentSoft = Color(0xFFE2F6F6)
val AriAccentGreen = Color(0xFF13969A)
val AriAccentGreenSoft = Color(0xFFE4F5F5)

// Menu accent stops sampled from the supplied Mi Mover screenshot (1220 x 2712 JPEG).
// Each is the median RGB from an unobstructed 90 x 60 px patch near the top of its card:
// mint left/right at (140, 1940)/(460, 1940), blue left/right at (710, 1940)/(1020, 1940).
val AriMenuMintStart = Color(0xFF6FD6D6)
val AriMenuMintEnd = Color(0xFF78DCDC)
val AriMenuBlueStart = Color(0xFF8ACFE6)
val AriMenuBlueEnd = Color(0xFF92D6EA)
// Sampled dark label/foreground color from the same reference, used on the bright menu accents.
val AriMenuInk = Color(0xFF333333)

val AriError = Color(0xFFAD4A42)
val AriErrorSoft = Color(0xFFFBE6E2)

// Soft brand colours for providers and tags (kept light, like the reference).
val AriOpenAI = Color(0xFF19A3A5)
val AriGemini = Color(0xFF5B82C9)
val AriAnthropic = Color(0xFFC9785A)
val AriOllama = Color(0xFF4A4A55)
val AriCustom = Color(0xFF4F9FA3)
val AriTagAmberBg = Color(0xFFF4E2B8)
val AriTagAmberFg = Color(0xFF785D2C)
