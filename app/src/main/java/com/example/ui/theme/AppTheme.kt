package com.example.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Four app themes, one per launcher crystal: Blue, Graphite, Purple, Red.
 * Each theme has a dark and a light variant.
 *
 * Direction — warm graphite: every surface sits on one neutral, faintly warm
 * graphite ramp (no blue cast), text is soft off-white / ink, and only the
 * theme's crystal accent (plus the "my" bubble tint) carries colour. All text
 * pairs are verified against WCAG AA (>= 4.5:1); `onAccent` and `onBubbleMe`
 * are picked per theme so text on colour never drops below AA.
 */
enum class AppTheme(val id: String, val enLabel: String, val ruLabel: String) {
    BLUE("blue", "Blue", "Синяя"),
    GRAPHITE("graphite", "Graphite", "Графит"),
    PURPLE("purple", "Purple", "Сиреневая"),
    RED("red", "Red", "Красная");

    fun palette(dark: Boolean): HexPalette = when (this) {
        BLUE -> if (dark) BlueDark else BlueLight
        GRAPHITE -> if (dark) GraphiteDark else GraphiteLight
        PURPLE -> if (dark) PurpleDark else PurpleLight
        RED -> if (dark) RedDark else RedLight
    }

    companion object {
        fun fromId(id: String?): AppTheme = entries.firstOrNull { it.id == id } ?: BLUE
    }
}

/** All semantic colour roles the app reads through ui/theme/Color.kt tokens. */
data class HexPalette(
    val accent: Color,
    val accentLight: Color,
    val accentHover: Color,
    val accentDim: Color,
    val accentGlow: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceHover: Color,
    val surfaceInput: Color,
    val surfaceHighest: Color,
    val border: Color,
    val borderSubtle: Color,
    val borderGlow: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val bubbleMe: Color,
    val bubbleMeBorder: Color,
    val onBubbleMe: Color,
    val bubbleOther: Color,
    val bubbleOtherBorder: Color,
    val online: Color,
    val danger: Color,
    val warning: Color,
    val aiPurple: Color,
    val aiCyan: Color,
    val onAccent: Color,
    val unreadBadge: Color,
    val onUnreadBadge: Color,
    val isDark: Boolean
)

private fun darkPalette(
    accent: Color,
    accentLight: Color,
    accentHover: Color,
    accentDim: Color,
    accentContainer: Color,
    onAccentContainer: Color,
    bubbleMe: Color,
    bubbleMeBorder: Color,
    onAccent: Color
) = HexPalette(
    accent = accent,
    accentLight = accentLight,
    accentHover = accentHover,
    accentDim = accentDim,
    accentGlow = accent.copy(alpha = 0.12f),
    accentContainer = accentContainer,
    onAccentContainer = onAccentContainer,
    background = Color(0xFF101010),
    surface = Color(0xFF171716),
    surfaceElevated = Color(0xFF1E1E1C),
    surfaceHover = Color(0xFF282826),
    surfaceInput = Color(0xFF1A1A19),
    surfaceHighest = Color(0xFF2F2F2C),
    border = Color(0xFF2D2C29),
    borderSubtle = Color(0xFF22221F),
    borderGlow = accent.copy(alpha = 0.20f),
    textPrimary = Color(0xFFEEEDE9),
    textSecondary = Color(0xFFA9A7A1),
    textTertiary = Color(0xFF8D8B84),
    bubbleMe = bubbleMe,
    bubbleMeBorder = bubbleMeBorder,
    onBubbleMe = Color(0xFFEEEDE9),
    bubbleOther = Color(0xFF1E1E1C),
    bubbleOtherBorder = Color(0xFF2A2926),
    online = Color(0xFF57C98A),
    danger = Color(0xFFEE7A76),
    warning = Color(0xFFE3B063),
    aiPurple = Color(0xFF9B87E8),
    aiCyan = Color(0xFF69B9DA),
    onAccent = onAccent,
    unreadBadge = accent,
    onUnreadBadge = onAccent,
    isDark = true
)

private fun lightPalette(
    accent: Color,
    accentLight: Color,
    accentHover: Color,
    accentDim: Color,
    accentContainer: Color,
    onAccentContainer: Color,
    bubbleMe: Color,
    bubbleMeBorder: Color
) = HexPalette(
    accent = accent,
    accentLight = accentLight,
    accentHover = accentHover,
    accentDim = accentDim,
    accentGlow = accent.copy(alpha = 0.10f),
    accentContainer = accentContainer,
    onAccentContainer = onAccentContainer,
    background = Color(0xFFF6F5F3),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF9F8F5),
    surfaceHover = Color(0xFFEFEDE9),
    surfaceInput = Color(0xFFF0EEEB),
    surfaceHighest = Color(0xFFE4E2DC),
    border = Color(0xFFDCDAD4),
    borderSubtle = Color(0xFFEBE9E4),
    borderGlow = accent.copy(alpha = 0.22f),
    textPrimary = Color(0xFF1A1A18),
    textSecondary = Color(0xFF5F5E5A),
    textTertiary = Color(0xFF736F69),
    bubbleMe = bubbleMe,
    bubbleMeBorder = bubbleMeBorder,
    onBubbleMe = Color.White,
    bubbleOther = Color(0xFFECEAE6),
    bubbleOtherBorder = Color(0xFFDDDAD3),
    online = Color(0xFF17834B),
    danger = Color(0xFFC54842),
    warning = Color(0xFF9A640E),
    aiPurple = Color(0xFF6B55D6),
    aiCyan = Color(0xFF2E8FB3),
    onAccent = Color.White,
    unreadBadge = accent,
    onUnreadBadge = Color.White,
    isDark = false
)

private val BlueDark = darkPalette(
    accent = Color(0xFF6F9DF2), accentLight = Color(0xFF9CBBF8), accentHover = Color(0xFF82ABF5),
    accentDim = Color(0xFF223250), accentContainer = Color(0xFF1B2A45), onAccentContainer = Color(0xFFC6D8FA),
    bubbleMe = Color(0xFF2A4268), bubbleMeBorder = Color(0xFF35507C),
    onAccent = Color(0xFF0B1324)
)
private val BlueLight = lightPalette(
    accent = Color(0xFF2F63C7), accentLight = Color(0xFF3D72D9), accentHover = Color(0xFF3A6ED4),
    accentDim = Color(0xFFDDE7FA), accentContainer = Color(0xFFDDE7FA), onAccentContainer = Color(0xFF152A52),
    bubbleMe = Color(0xFF2F63C7), bubbleMeBorder = Color(0xFF2A58B3)
)

private val GraphiteDark = darkPalette(
    accent = Color(0xFFA3A7AE), accentLight = Color(0xFFC2C5CA), accentHover = Color(0xFFB4B7BD),
    accentDim = Color(0xFF2C2E33), accentContainer = Color(0xFF26282C), onAccentContainer = Color(0xFFD6D8DB),
    bubbleMe = Color(0xFF34373D), bubbleMeBorder = Color(0xFF42464D),
    onAccent = Color(0xFF15161A)
)
private val GraphiteLight = lightPalette(
    accent = Color(0xFF555A62), accentLight = Color(0xFF6B7079), accentHover = Color(0xFF61666F),
    accentDim = Color(0xFFE4E5E8), accentContainer = Color(0xFFE4E5E8), onAccentContainer = Color(0xFF1B1D21),
    bubbleMe = Color(0xFF555A62), bubbleMeBorder = Color(0xFF4B5057)
)

private val PurpleDark = darkPalette(
    accent = Color(0xFF8B79E6), accentLight = Color(0xFFB4A7F7), accentHover = Color(0xFF9D8DF4),
    accentDim = Color(0xFF2A2347), accentContainer = Color(0xFF231D3D), onAccentContainer = Color(0xFFD9D2FA),
    bubbleMe = Color(0xFF3D3460), bubbleMeBorder = Color(0xFF4E4380),
    onAccent = Color(0xFF150F2B)
)
private val PurpleLight = lightPalette(
    accent = Color(0xFF6850CF), accentLight = Color(0xFF7763DC), accentHover = Color(0xFF715CE0),
    accentDim = Color(0xFFE9E4FA), accentContainer = Color(0xFFE9E4FA), onAccentContainer = Color(0xFF251C4E),
    bubbleMe = Color(0xFF6850CF), bubbleMeBorder = Color(0xFF5D47BC)
)

private val RedDark = darkPalette(
    accent = Color(0xFFE07874), accentLight = Color(0xFFEEA09D), accentHover = Color(0xFFE68A86),
    accentDim = Color(0xFF3C2523), accentContainer = Color(0xFF33201F), onAccentContainer = Color(0xFFF3C8C6),
    bubbleMe = Color(0xFF5B3130), bubbleMeBorder = Color(0xFF6E3E3D),
    onAccent = Color(0xFF2A0E0D)
)
private val RedLight = lightPalette(
    accent = Color(0xFFB8433E), accentLight = Color(0xFFBF4D4D), accentHover = Color(0xFFC95656),
    accentDim = Color(0xFFF7E3E1), accentContainer = Color(0xFFF7E3E1), onAccentContainer = Color(0xFF451715),
    bubbleMe = Color(0xFFB8433E), bubbleMeBorder = Color(0xFFAD413C)
)
