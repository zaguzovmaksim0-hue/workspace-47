package dev.junta.firmamobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.FirmaDarkColors

private const val PRESSED_SCALE = 0.98f

private const val LIGHT_SHIFT_MS = 285
private const val GLOW_WIDTH = 0.94f
private const val GLOW_HEIGHT = 0.36f
private const val LIGHT_OPACITY = 0.53f
private const val NIGHT_OPACITY = 0.31f
private const val INDIGO = 0xFFC8C6FF
private const val NIGHT_INDIGO = 0xFF6156AA
private const val NIGHT_COPPER = 0xFFB6552C

/** The same light falls across the chrome and the reading surface. */
@Suppress("FunctionNaming")
@Composable
internal fun JuntaBackdrop(modifier: Modifier = Modifier, cool: Boolean = false) {
    val dark = Firma === FirmaDarkColors
    val copper = if (dark) Color(NIGHT_COPPER) else Firma.highlight
    val violet = Color(if (dark) NIGHT_INDIGO else INDIGO)
    val quiet = LocalReduceMotion.current
    val glow by animateColorAsState(
        (if (cool) violet else copper).copy(alpha = if (dark) NIGHT_OPACITY else LIGHT_OPACITY),
        animationSpec = if (quiet) snap() else tween(LIGHT_SHIFT_MS),
        label = "ambient-light",
    )
    val top = Firma.bodyTop
    val bottom = Firma.bodyBottom
    Canvas(modifier = modifier) {
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
        if (!size.isEmpty()) {
            drawRect(
                Brush.radialGradient(
                    listOf(glow, Color.Transparent), center = Offset(size.width, 0f),
                    radius = minOf(size.width * GLOW_WIDTH, size.height * GLOW_HEIGHT),
                ),
            )
        }
    }
}

/** Gentle press feedback for custom tappable surfaces; layout and semantics bounds stay unchanged. */
internal fun Modifier.juntaPressScale(interactionSource: InteractionSource): Modifier = composed {
    if (LocalReduceMotion.current) return@composed this
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (pressed) PRESSED_SCALE else 1f, label = "press-scale")
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Pulls a block up over the previous one, e.g. the card's lower edge into the reader slot. */
internal fun Modifier.juntaOverlapAbove(overlap: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = overlap.roundToPx().coerceIn(0, placeable.height)
    layout(placeable.width, placeable.height - shift) {
        placeable.place(0, -shift)
    }
}
