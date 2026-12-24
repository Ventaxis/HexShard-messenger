package com.example.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.max

/**
 * Hosts the whole app UI and performs the theme switch as a radial reveal:
 * the previous frame is kept in a graphics layer and hidden behind an
 * expanding circular mask from the centre (or the tap origin), so the new
 * palette washes over the screen like a soft wave.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HexThemeHost(
    state: AppThemeState,
    content: @Composable () -> Unit
) {
    val palette = state.palette()
    val oldFrame = rememberGraphicsLayer()
    val progress = remember { Animatable(1f) }
    var animating by remember { mutableStateOf(false) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var lastKey by remember { mutableStateOf(state.key) }
    var origin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(state.key) {
        if (state.key != lastKey) {
            lastKey = state.key
            val o = if (rootSize.width > 0 && rootSize.height > 0) {
                Offset(rootSize.width / 2f, rootSize.height / 2f)
            } else {
                Offset.Zero
            }
            origin = o
            animating = true
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = HexMotion.THEME_MS, easing = HexMotion.Easing)
            )
            progress.snapTo(1f)
            animating = false
        }
    }

    CompositionLocalProvider(LocalHexPalette provides palette) {
        MyApplicationTheme(palette = palette) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { rootSize = it }
                    .drawWithContent {
                        if (!animating) {
                            // Keep the last painted frame ready for the next theme switch.
                            oldFrame.record { this@drawWithContent.drawContent() }
                            drawContent()
                        } else {
                            drawContent()
                            val o = if (origin == Offset.Zero) {
                                Offset(this.size.width / 2f, this.size.height / 2f)
                            } else {
                                origin
                            }
                            val maxRadius = hypot(
                                max(o.x, this.size.width - o.x),
                                max(o.y, this.size.height - o.y)
                            )
                            val radius = maxRadius * progress.value
                            if (radius > 0f && radius < maxRadius) {
                                val wave = Path().apply {
                                    addOval(
                                        Rect(
                                            left = o.x - radius,
                                            top = o.y - radius,
                                            right = o.x + radius,
                                            bottom = o.y + radius
                                        )
                                    )
                                }
                                // Old palette stays visible outside the growing circle.
                                clipPath(wave, ClipOp.Difference) {
                                    drawLayer(oldFrame)
                                }
                                // Quiet leading edge of the wave.
                                drawCircle(
                                    color = palette.accent.copy(alpha = 0.22f * (1f - progress.value)),
                                    radius = radius,
                                    center = o,
                                    style = Stroke(width = 2.dp.toPx())
                                )
                            } else if (radius <= 0f) {
                                drawLayer(oldFrame)
                            }
                        }
                    }
            ) {
                content()
            }
        }
    }
}
