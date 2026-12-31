package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * HexShard design tokens.
 *
 * Every token below resolves against the active [HexPalette] (provided by
 * MyApplicationTheme / HexThemeHost), so switching the app theme (Blue /
 * Graphite / Purple / Red, dark or light) repaints the whole UI without any
 * screen reading a hardcoded colour.
 *
 * Legacy names (HexDark*, HexLight*, HexShardTeal*, SpotifyGreen) are kept so
 * existing call sites compile, and both the "Dark" and "Light" spellings map to
 * the same semantic role of the active palette.
 */

val LocalHexPalette = staticCompositionLocalOf { AppTheme.BLUE.palette(true) }

// ---------------------------------------------------------------- Accent
val HexShardTeal: Color @Composable get() = LocalHexPalette.current.accent
val HexShardTealLight: Color @Composable get() = LocalHexPalette.current.accentLight
val HexShardTealHover: Color @Composable get() = LocalHexPalette.current.accentHover
val HexShardTealDim: Color @Composable get() = LocalHexPalette.current.accentDim
val HexShardTealGlow: Color @Composable get() = LocalHexPalette.current.accentGlow
val HexShardTealContainer: Color @Composable get() = LocalHexPalette.current.accentContainer
val HexShardOnTealContainer: Color @Composable get() = LocalHexPalette.current.onAccentContainer
val HexOnAccent: Color @Composable get() = LocalHexPalette.current.onAccent
val HexUnreadBadge: Color @Composable get() = LocalHexPalette.current.unreadBadge
val HexOnUnreadBadge: Color @Composable get() = LocalHexPalette.current.onUnreadBadge

// ------------------------------------------------------------ Dark ramp
val HexDarkBg: Color @Composable get() = LocalHexPalette.current.background
val HexDarkSurface: Color @Composable get() = LocalHexPalette.current.surface
val HexDarkSurfaceElevated: Color @Composable get() = LocalHexPalette.current.surfaceElevated
val HexDarkSurfaceHover: Color @Composable get() = LocalHexPalette.current.surfaceHover
val HexDarkSurfaceInput: Color @Composable get() = LocalHexPalette.current.surfaceInput
val HexDarkBorder: Color @Composable get() = LocalHexPalette.current.border
val HexDarkBorderSubtle: Color @Composable get() = LocalHexPalette.current.borderSubtle
val HexDarkBorderGlow: Color @Composable get() = LocalHexPalette.current.borderGlow
val HexDarkBubbleMe: Color @Composable get() = LocalHexPalette.current.bubbleMe
val HexDarkBubbleMeBorder: Color @Composable get() = LocalHexPalette.current.bubbleMeBorder
val HexOnBubbleMe: Color @Composable get() = LocalHexPalette.current.onBubbleMe
val HexDarkBubbleOther: Color @Composable get() = LocalHexPalette.current.bubbleOther
val HexDarkBubbleOtherBorder: Color @Composable get() = LocalHexPalette.current.bubbleOtherBorder

// ------------------------------------------------------------ Light ramp
val HexLightBg: Color @Composable get() = LocalHexPalette.current.background
val HexLightSurface: Color @Composable get() = LocalHexPalette.current.surface
val HexLightSurfaceElevated: Color @Composable get() = LocalHexPalette.current.surfaceElevated
val HexLightSurfaceHover: Color @Composable get() = LocalHexPalette.current.surfaceHover
val HexLightSurfaceInput: Color @Composable get() = LocalHexPalette.current.surfaceInput
val HexLightBorder: Color @Composable get() = LocalHexPalette.current.border
val HexLightBubbleMe: Color @Composable get() = LocalHexPalette.current.bubbleMe
val HexLightBubbleOther: Color @Composable get() = LocalHexPalette.current.bubbleOther

// ------------------------------------------------------------- Text roles
val HexTextPrimary: Color @Composable get() = LocalHexPalette.current.textPrimary
val HexTextSecondary: Color @Composable get() = LocalHexPalette.current.textSecondary
val HexTextTertiary: Color @Composable get() = LocalHexPalette.current.textTertiary
val HexLightTextPrimary: Color @Composable get() = LocalHexPalette.current.textPrimary
val HexLightTextSecondary: Color @Composable get() = LocalHexPalette.current.textSecondary

// ---------------------------------------------------------------- Semantic
val HexOnlineGreen: Color @Composable get() = LocalHexPalette.current.online
val HexDanger: Color @Composable get() = LocalHexPalette.current.danger
val HexWarning: Color @Composable get() = LocalHexPalette.current.warning
val HexAiPurple: Color @Composable get() = LocalHexPalette.current.aiPurple
val HexAiCyan: Color @Composable get() = LocalHexPalette.current.aiCyan

// ------------------------------------------------------ Compatibility aliases
val SpotifyGreen: Color @Composable get() = HexShardTeal
val SpotifyGreenHover: Color @Composable get() = HexShardTealHover
val DarkBgCard: Color @Composable get() = HexDarkSurfaceElevated
val LightBgCard: Color @Composable get() = HexLightSurfaceElevated
