package com.example.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * HexShard Design Tokens
 * Soft graphite surfaces tinted toward cold crystal blue, one quiet accent.
 *
 * Rules this palette follows:
 *  - Surfaces and text come from a single neutral ramp (graphite with a blue tint),
 *    never a colored wash. Screens are read for hours; the content carries the color.
 *  - One accent (CrystalBlue) marks the primary action and the selection, nothing else.
 *  - Depth comes from surface steps and hairlines, not shadows or glows.
 */

// ---------------------------------------------------------------- Accent
// Muted crystal blue: reads as the app's own material without glowing.
val HexShardTeal = Color(0xFF5B8DEF)            // was acid teal; kept name for existing call sites
val HexShardTealLight = Color(0xFF7BA6F5)
val HexShardTealHover = Color(0xFF6E9BF3)
val HexShardTealDim = Color(0xFF23324C)
val HexShardTealGlow = Color(0x1F5B8DEF)         // very quiet, used only as a press tint
val HexShardTealContainer = Color(0xFF1B2940)
val HexShardOnTealContainer = Color(0xFFB9CFFA)

// ------------------------------------------------ Dark ramp (graphite + blue tint)
val HexDarkBg = Color(0xFF0E1116)               // root canvas
val HexDarkSurface = Color(0xFF141922)          // bars, cards
val HexDarkSurfaceElevated = Color(0xFF1A202A)  // sheets, dialogs, raised rows
val HexDarkSurfaceHover = Color(0xFF222A36)     // selection / pressed row
val HexDarkSurfaceInput = Color(0xFF151B24)     // input fields

// Borders & dividers: hairline, text color at low alpha rather than a second hue
val HexDarkBorder = Color(0xFF232B37)
val HexDarkBorderSubtle = Color(0xFF1A212B)
val HexDarkBorderGlow = Color(0x335B8DEF)

// Text roles: exactly three
val HexTextPrimary = Color(0xFFEDF1F7)
val HexTextSecondary = Color(0xFF97A3B4)
val HexTextTertiary = Color(0xFF6B7787)

// Chat bubbles
val HexDarkBubbleMe = Color(0xFF2F4A78)         // calm blue, not a saturated bar
val HexDarkBubbleMeBorder = Color(0xFF3A5A8F)
val HexDarkBubbleOther = Color(0xFF1A2029)
val HexDarkBubbleOtherBorder = Color(0xFF242C38)

// Semantic
val HexOnlineGreen = Color(0xFF4FD08A)
val HexDanger = Color(0xFFE8736E)
val HexWarning = Color(0xFFE0A75E)
val HexAiPurple = Color(0xFF8C7BE0)
val HexAiCyan = Color(0xFF5FB6D9)

// ------------------------------------------------ Light ramp
val HexLightBg = Color(0xFFF6F7FA)
val HexLightSurface = Color(0xFFFFFFFF)
val HexLightSurfaceElevated = Color(0xFFF9FAFC)
val HexLightSurfaceHover = Color(0xFFEDF0F5)
val HexLightSurfaceInput = Color(0xFFF1F3F7)
val HexLightBorder = Color(0xFFE2E6ED)
val HexLightTextPrimary = Color(0xFF151A22)
val HexLightTextSecondary = Color(0xFF68738A)
val HexLightBubbleMe = Color(0xFF5B8DEF)
val HexLightBubbleOther = Color(0xFFEFF2F7)

// Compatibility aliases for legacy references
val SpotifyGreen = HexShardTeal
val SpotifyGreenHover = HexShardTealHover
val DarkBgCard = HexDarkSurfaceElevated
val LightBgCard = HexLightSurfaceElevated
