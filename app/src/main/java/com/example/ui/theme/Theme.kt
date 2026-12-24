package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = HexShardTeal,
    onPrimary = Color.White,
    primaryContainer = HexShardTealContainer,
    onPrimaryContainer = HexShardOnTealContainer,
    secondary = HexShardTealHover,
    onSecondary = Color.White,
    secondaryContainer = HexShardTealDim,
    onSecondaryContainer = HexShardOnTealContainer,
    tertiary = HexAiCyan,
    onTertiary = Color.White,
    background = HexDarkBg,
    onBackground = HexTextPrimary,
    surface = HexDarkSurface,
    onSurface = HexTextPrimary,
    surfaceVariant = HexDarkSurfaceHover,
    onSurfaceVariant = HexTextSecondary,
    surfaceContainerLowest = HexDarkBg,
    surfaceContainerLow = HexDarkSurface,
    surfaceContainer = HexDarkSurfaceElevated,
    surfaceContainerHigh = HexDarkSurfaceHover,
    surfaceContainerHighest = Color(0xFF222A36),
    outline = HexDarkBorder,
    outlineVariant = HexDarkBorderSubtle,
    error = HexDanger,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = HexShardTeal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7FC),
    onPrimaryContainer = Color(0xFF1B2940),
    secondary = HexShardTealHover,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9F0FD),
    onSecondaryContainer = Color(0xFF1B2940),
    tertiary = HexAiCyan,
    onTertiary = Color.White,
    background = HexLightBg,
    onBackground = HexLightTextPrimary,
    surface = HexLightSurface,
    onSurface = HexLightTextPrimary,
    surfaceVariant = HexLightSurfaceHover,
    onSurfaceVariant = HexLightTextSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = HexLightSurfaceElevated,
    surfaceContainer = HexLightSurface,
    surfaceContainerHigh = HexLightSurfaceHover,
    surfaceContainerHighest = Color(0xFFDDE3EC),
    outline = HexLightBorder,
    outlineVariant = HexLightBorder,
    error = HexDanger,
    onError = Color.White
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true, // HexShard defaults to Dark Cinematic aesthetic
    dynamicColor: Boolean = false, // Preserve brand identity; dynamic colors disabled
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
