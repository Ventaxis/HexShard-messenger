package com.example.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color

/**
 * One easing curve and a handful of durations for the whole app.
 *
 * Motion only explains something: feedback answers a press in ~120ms;
 * things that enter take ~220ms; a whole-screen change takes ~320ms.
 * Nothing loops for decoration, nothing animates layout properties.
 */
object HexMotion {
    /** A calm ease-out curve; no bounce, no overshoot. */
    val Easing: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    const val PRESS_MS = 120
    const val ENTER_MS = 220
    const val SCREEN_MS = 320
    const val THEME_MS = 460
}

/** Color transition used for selection, tab and accent changes. */
@androidx.compose.runtime.Composable
fun animatedHexColor(target: Color, durationMs: Int = HexMotion.PRESS_MS, label: String = "hexColor"): Color =
    animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = durationMs, easing = HexMotion.Easing),
        label = label
    ).value
