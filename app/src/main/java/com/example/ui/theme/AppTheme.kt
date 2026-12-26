package com.example.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Four app themes, one per launcher crystal: Blue, Graphite, Purple, Red.
 * Each theme has a dark and a light variant; surfaces stay on the same quiet
 * graphite ramp, and only the accent (plus "my" bubble tint) changes colour.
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
    onAccent: Color = Color.White
) = HexPalette(
    accent = accent,
    accentLight = accentLight,
    accentHover = accentHover,
    accentDim = accentDim,
    accentGlow = accent.copy(alpha = 0.12f),
    accentContainer = accentContainer,
    onAccentContainer = onAccentContainer,
    background = Color(0xFF0E1116),
    surface = Color(0xFF141922),
    surfaceElevated = Color(0xFF1A202A),
    surfaceHover = Color(0xFF222A36),
    surfaceInput = Color(0xFF151B24),
    surfaceHighest = Color(0xFF232B38),
    border = Color(0xFF232B37),
    borderSubtle = Color(0xFF1A212B),
    borderGlow = accent.copy(alpha = 0.20f),
    textPrimary = Color(0xFFEDF1F7),
    textSecondary = Color(0xFF97A3B4),
    textTertiary = Color(0xFF6B7787),
    bubbleMe = bubbleMe,
    bubbleMeBorder = bubbleMeBorder,
    bubbleOther = Color(0xFF1A2029),
    bubbleOtherBorder = Color(0xFF242C38),
    online = Color(0xFF4FD08A),
    danger = Color(0xFFE8736E),
    warning = Color(0xFFE0A75E),
    aiPurple = Color(0xFF8C7BE0),
    aiCyan = Color(0xFF5FB6D9),
    onAccent = onAccent,
    unreadBadge = Color(0xFF4FD08A),
    onUnreadBadge = Color(0xFF0B1F14),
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
    background = Color(0xFFF6F7FA),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF9FAFC),
    surfaceHover = Color(0xFFEDF0F5),
    surfaceInput = Color(0xFFF1F3F7),
    surfaceHighest = Color(0xFFE4E8EF),
    border = Color(0xFFE2E6ED),
    borderSubtle = Color(0xFFEEF1F5),
    borderGlow = accent.copy(alpha = 0.22f),
    textPrimary = Color(0xFF151A22),
    textSecondary = Color(0xFF68738A),
    textTertiary = Color(0xFF8A94A5),
    bubbleMe = bubbleMe,
    bubbleMeBorder = bubbleMeBorder,
    bubbleOther = Color(0xFFEFF2F7),
    bubbleOtherBorder = Color(0xFFE2E6ED),
    online = Color(0xFF2FA96B),
    danger = Color(0xFFD9534F),
    warning = Color(0xFFB87514),
    aiPurple = Color(0xFF6C58D8),
    aiCyan = Color(0xFF2E8FB3),
    onAccent = Color.White,
    unreadBadge = Color(0xFF4FD08A),
    onUnreadBadge = Color(0xFF0B1F14),
    isDark = false
)

private val BlueDark = darkPalette(
    accent = Color(0xFF5B8DEF), accentLight = Color(0xFF7BA6F5), accentHover = Color(0xFF6E9BF3),
    accentDim = Color(0xFF23324C), accentContainer = Color(0xFF1B2940), onAccentContainer = Color(0xFFB9CFFA),
    bubbleMe = Color(0xFF2F4A78), bubbleMeBorder = Color(0xFF3A5A8F),
    onAccent = Color(0xFF0B1220)
)
private val BlueLight = lightPalette(
    accent = Color(0xFF3F6FD1), accentLight = Color(0xFF3F6FD1), accentHover = Color(0xFF4E80E0),
    accentDim = Color(0xFFDCE7FC), accentContainer = Color(0xFFDCE7FC), onAccentContainer = Color(0xFF1B2940),
    bubbleMe = Color(0xFF3F6FD1), bubbleMeBorder = Color(0xFF3562BC)
)

private val GraphiteDark = darkPalette(
    accent = Color(0xFF6A7687), accentLight = Color(0xFF9AA7B8), accentHover = Color(0xFF788696),
    accentDim = Color(0xFF2A323E), accentContainer = Color(0xFF1E2630), onAccentContainer = Color(0xFFC4D0DE),
    bubbleMe = Color(0xFF364150), bubbleMeBorder = Color(0xFF465366)
)
private val GraphiteLight = lightPalette(
    accent = Color(0xFF586374), accentLight = Color(0xFF6A7687), accentHover = Color(0xFF647083),
    accentDim = Color(0xFFE3E8EE), accentContainer = Color(0xFFE3E8EE), onAccentContainer = Color(0xFF1F2733),
    bubbleMe = Color(0xFF586374), bubbleMeBorder = Color(0xFF4B5565)
)

private val PurpleDark = darkPalette(
    accent = Color(0xFF7763DC), accentLight = Color(0xFFA79BF3), accentHover = Color(0xFF8674E6),
    accentDim = Color(0xFF2B2547), accentContainer = Color(0xFF251F3F), onAccentContainer = Color(0xFFD6CEFC),
    bubbleMe = Color(0xFF463D75), bubbleMeBorder = Color(0xFF5A4F90)
)
private val PurpleLight = lightPalette(
    accent = Color(0xFF6650D2), accentLight = Color(0xFF7763DC), accentHover = Color(0xFF715CE0),
    accentDim = Color(0xFFEAE5FC), accentContainer = Color(0xFFEAE5FC), onAccentContainer = Color(0xFF2A2150),
    bubbleMe = Color(0xFF6650D2), bubbleMeBorder = Color(0xFF5A46C0)
)

private val RedDark = darkPalette(
    accent = Color(0xFFBF4D4D), accentLight = Color(0xFFE28B8B), accentHover = Color(0xFFCF5E5E),
    accentDim = Color(0xFF3B2327), accentContainer = Color(0xFF322025), onAccentContainer = Color(0xFFF2C4C4),
    bubbleMe = Color(0xFF6B3438), bubbleMeBorder = Color(0xFF7F4347)
)
private val RedLight = lightPalette(
    accent = Color(0xFFB84343), accentLight = Color(0xFFBF4D4D), accentHover = Color(0xFFC95656),
    accentDim = Color(0xFFF8E4E4), accentContainer = Color(0xFFF8E4E4), onAccentContainer = Color(0xFF4A1E1E),
    bubbleMe = Color(0xFFB84343), bubbleMeBorder = Color(0xFFA03A3A)
)
