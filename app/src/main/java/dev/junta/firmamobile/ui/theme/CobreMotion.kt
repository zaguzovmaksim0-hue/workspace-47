package dev.junta.firmamobile.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import dev.junta.firmamobile.ui.shell.LocalReduceMotion

private const val KEY_DAMPING = 0.72f
private const val KEY_COMPRESSION = 0.034f
private const val PRESSED = 0.966f
private const val PRESS_MILLIS = 72

@Composable
internal fun Modifier.keyTravel(pressed: Boolean, enabled: Boolean, depth: Dp): Modifier {
    val haptics = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    LaunchedEffect(pressed) {
        if (pressed && enabled && !reduce) haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
    }
    val sunk by animateFloatAsState(
        targetValue = if ((!reduce && pressed) || !enabled) 1f else 0f,
        animationSpec = if (reduce) snap() else spring(KEY_DAMPING, Spring.StiffnessMedium),
        label = "key-travel",
    )
    return graphicsLayer {
        translationY = sunk * depth.toPx()
        scaleX = if (enabled && !reduce) 1f - sunk * KEY_COMPRESSION else 1f
        scaleY = scaleX
    }
}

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
