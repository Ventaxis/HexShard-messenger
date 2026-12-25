package com.example.ui.theme

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * In-app brand logo that follows the user's selected launcher icon.
 *
 * The owner's sources (ic_app_*.jpg) are opaque images on a white background.
 * A color matrix knocks the white background out to alpha 0 at render time, so
 * the logo sits cleanly on light and dark surfaces without generating new
 * assets. Note: Android's ColorMatrix operates on 0..255 channel values (not
 * 0..1), so the alpha row is A' = 255 - luminance(R, G, B): white becomes 0,
 * dark/coloured crystal strokes stay opaque.
 *
 * On dark surfaces the dark crystal tones are lifted by a linear tone curve
 * (0.72 * channel + 90) so the mark stays readable against the near-black
 * palette instead of disappearing into the background.
 */
private val LIGHT_SURFACE_KNOCKOUT = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            -0.299f, -0.587f, -0.114f, 0f, 255f
        )
    )
)

private val DARK_SURFACE_KNOCKOUT = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.72f, 0f, 0f, 0f, 90f,
            0f, 0.72f, 0f, 0f, 90f,
            0f, 0f, 0.72f, 0f, 90f,
            -0.299f, -0.587f, -0.114f, 0f, 255f
        )
    )
)

@Composable
fun BrandLogo(
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
    contentDescription: String = "HexShard Logo"
) {
    val selected by AppIconManager.current.collectAsState()
    val darkSurface = LocalHexPalette.current.isDark
    val context = LocalContext.current
    // The 1920px owner JPEGs live in the density-less drawable/ folder: decoding
    // them with resource density scaling would upscale them for high-dpi screens
    // (~100+ MB bitmap). Decode once per selection at 480px with inScaled=false.
    val bitmap = remember(selected) {
        try {
            val options = BitmapFactory.Options().apply {
                inScaled = false
                inSampleSize = 4
            }
            BitmapFactory.decodeResource(context.resources, AppIconManager.iconRes(selected), options)
                ?.asImageBitmap()
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }
    val knockout = if (darkSurface) DARK_SURFACE_KNOCKOUT else LIGHT_SURFACE_KNOCKOUT
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            modifier = modifier.size(size),
            contentScale = ContentScale.Fit,
            colorFilter = knockout
        )
    } else {
        Image(
            painter = painterResource(id = AppIconManager.iconRes(selected)),
            contentDescription = contentDescription,
            modifier = modifier.size(size),
            contentScale = ContentScale.Fit,
            colorFilter = knockout
        )
    }
}
