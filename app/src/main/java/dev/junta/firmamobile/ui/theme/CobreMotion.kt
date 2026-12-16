package dev.junta.firmamobile.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import dev.junta.firmamobile.ui.shell.LocalReduceMotion

private const val PRESSED = 0.966f
private const val PRESS_MILLIS = 72

/** Observe only: the underlying Material control still owns click, scroll cancellation and semantics. */
internal fun Modifier.cobrePress(enabled: Boolean = true): Modifier = composed {
    if (!enabled || LocalReduceMotion.current) return@composed this
    var pressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(
        if (pressed) PRESSED else 1f,
        animationSpec = if (pressed) tween(PRESS_MILLIS) else {
            spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)
        },
        label = "surface-press",
    )
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            pressed = true
            try {
                waitForUpOrCancellation(pass = PointerEventPass.Initial)
            } finally {
                pressed = false
            }
        }
    }.graphicsLayer {
        scaleX = scale.value
        scaleY = scaleX
    }
}
