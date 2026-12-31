package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

private fun HexPalette.toColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentContainer,
        onPrimaryContainer = onAccentContainer,
        secondary = accentHover,
        onSecondary = onAccent,
        secondaryContainer = accentDim,
        onSecondaryContainer = onAccentContainer,
        tertiary = aiCyan,
        onTertiary = Color(0xFF08161D),
        background = background,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceHover,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = surfaceElevated,
        surfaceContainerHigh = surfaceHover,
        surfaceContainerHighest = surfaceHighest,
        outline = border,
        outlineVariant = borderSubtle,
        error = danger,
        onError = Color(0xFF2A0B0A),
        errorContainer = Color(0xFF3A1B1A),
        onErrorContainer = Color(0xFFF7C9C6)
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentContainer,
        onPrimaryContainer = onAccentContainer,
        secondary = accentHover,
        onSecondary = onAccent,
        secondaryContainer = accentDim,
        onSecondaryContainer = onAccentContainer,
        tertiary = aiCyan,
        onTertiary = Color(0xFF08202A),
        background = background,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceHover,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = surfaceElevated,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceHover,
        surfaceContainerHighest = surfaceHighest,
        outline = border,
        outlineVariant = borderSubtle,
        error = danger,
        onError = Color.White,
        errorContainer = Color(0xFFFBE5E4),
        onErrorContainer = Color(0xFF5A1512)
    )
}

@Composable
fun MyApplicationTheme(
    palette: HexPalette = LocalHexPalette.current,
    content: @Composable () -> Unit,
) {
    val fontState by FontManager.state.collectAsState()
    val fontFamily = FontManager.familyFor(fontState.font, fontState.customPath)
    val typography = remember(fontFamily) { hexTypography(fontFamily) }
    CompositionLocalProvider(
        LocalHexPalette provides palette,
        LocalHexFontFamily provides fontFamily
    ) {
        MaterialTheme(
            colorScheme = palette.toColorScheme(),
            typography = typography
        ) {
            // Material3's Text() falls back to LocalTextStyle, not to MaterialTheme.typography.
            // Providing the live body style here is what actually switches the whole UI's
            // typeface to the selected font (Telegram/Roboto by default, Onest, Serif, Mono
            // or a user-supplied .ttf/.otf).
            CompositionLocalProvider(
                LocalTextStyle provides typography.bodyMedium
            ) {
                content()
            }
        }
    }
}
