package com.example.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * In-app brand logo that follows the user's selected launcher icon.
 *
 * The owner's sources (ic_app_*.jpg) are opaque images on a white background.
 * A color matrix knocks pure/near white out to alpha 0 at render time, so the
 * logo sits cleanly on dark and light surfaces without generating new assets
 * and without leaving a white square or white crystal fill behind.
 */
private val WHITE_KNOCKOUT = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            -0.6f, -0.6f, -0.6f, 0f, 1.8f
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
    Image(
        painter = painterResource(id = AppIconManager.iconRes(selected)),
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        contentScale = ContentScale.Fit,
        colorFilter = WHITE_KNOCKOUT
    )
}
