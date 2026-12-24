package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

private fun HexPalette.toColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = accentContainer,
        onPrimaryContainer = onAccentContainer,
        secondary = accentHover,
        onSecondary = Color.White,
        secondaryContainer = accentDim,
        onSecondaryContainer = onAccentContainer,
        tertiary = aiCyan,
        onTertiary = Color.White,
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
        onError = Color.White
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = accentContainer,
        onPrimaryContainer = onAccentContainer,
        secondary = accentHover,
        onSecondary = Color.White,
        secondaryContainer = accentDim,
        onSecondaryContainer = onAccentContainer,
        tertiary = aiCyan,
        onTertiary = Color.White,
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
        onError = Color.White
    )
}

@Composable
fun MyApplicationTheme(
    palette: HexPalette = LocalHexPalette.current,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalHexPalette provides palette) {
        MaterialTheme(
            colorScheme = palette.toColorScheme(),
            typography = Typography
        ) {
            // Material3's Text() falls back to LocalTextStyle, not to MaterialTheme.typography.
            // Providing the Onest body style here is what actually switches the whole UI's
            // typeface away from the platform Roboto.
            CompositionLocalProvider(
                LocalTextStyle provides Typography.bodyMedium
            ) {
                content()
            }
        }
    }
}
