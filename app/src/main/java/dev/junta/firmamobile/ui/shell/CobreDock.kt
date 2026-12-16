package dev.junta.firmamobile.ui.shell

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.ui.theme.Firma

private const val GLIDE_DAMPING = 0.81f

/** The same measured widths drive selection and hit targets, including the icon-only layout. */
@Composable
internal fun Modifier.dockIndicator(tab: FirmaTab, columns: List<Int>?): Modifier {
    val widths = columns ?: List(FirmaTab.entries.size) { 1 }
    val total = widths.sum().toFloat()
    val left = widths.take(tab.ordinal).sum() / total
    val right = left + widths[tab.ordinal] / total
    val motion = if (LocalReduceMotion.current) snap<Float>() else {
        spring<Float>(dampingRatio = GLIDE_DAMPING, stiffness = Spring.StiffnessMediumLow)
    }
    val start = animateFloatAsState(left, motion, label = "dock-start")
    val end = animateFloatAsState(right, motion, label = "dock-end")
    val fill = Brush.verticalGradient(listOf(Firma.accentTop, Firma.keyOrange))
    return drawBehind {
        val x = if (layoutDirection == LayoutDirection.Ltr) start.value else 1f - end.value
        val width = size.width * (end.value - start.value).coerceAtLeast(0f)
        drawRoundRect(
            brush = fill,
            topLeft = Offset(x * size.width, 0f),
            size = Size(width, size.height),
            cornerRadius = CornerRadius(26.dp.toPx()),
        )
    }
}
