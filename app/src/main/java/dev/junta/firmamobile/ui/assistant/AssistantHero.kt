package dev.junta.firmamobile.ui.assistant

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.CobreSerif
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

private const val LIGHT_PAPER_THRESHOLD = 0.5f
private const val CREAM = 0xFFFFF0D5
private const val APRICOT = 0xFFFFB677
private const val UMBER = 0xFF682F28
private const val COPPER = 0xFFC75422
private const val ORBIT_COUNT = 12
private const val ORBIT_OPACITY = 0.16f
private const val COMPASS_TURN = -104f
private const val COMPASS_FRACTION = 0.32f
private const val TIGHT_TRACKING = -0.9f

@Composable
internal fun AssistantHero(search: @Composable () -> Unit) {
    val dark = JuntaPaper.luminance() < LIGHT_PAPER_THRESHOLD
    val gradient = if (dark) listOf(Color(UMBER), Color(COPPER)) else listOf(Color(CREAM), Color(APRICOT))
    Column(
        Modifier.fillMaxWidth().shadow(3.dp, RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(gradient)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            if (maxWidth < 220.dp * scale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Compass(Modifier.size(72.dp))
                    Prompt(compact = true, modifier = Modifier.fillMaxWidth())
                }
            } else {
                val compact = maxWidth < 300.dp * scale
                val diameter = if (compact) 72.dp else minOf(116.dp, maxWidth * COMPASS_FRACTION)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Prompt(compact, Modifier.weight(1f))
                    Compass(Modifier.size(diameter))
                }
            }
        }
        search()
    }
}

@Composable
private fun Prompt(compact: Boolean, modifier: Modifier) {
    val prompt = stringResource(R.string.va_search_prompt)
    Column(modifier.semantics(mergeDescendants = true) { heading() }) {
        Text(
            prompt.substringBeforeLast(' '), color = JuntaInk, style = MaterialTheme.typography.headlineSmall,
            fontSize = if (compact) 21.sp else 27.sp, lineHeight = if (compact) 24.sp else 29.sp,
            fontWeight = FontWeight.SemiBold, letterSpacing = TIGHT_TRACKING.sp,
        )
        Text(
            prompt.substringAfterLast(' '), color = JuntaInk, fontFamily = CobreSerif, fontStyle = FontStyle.Italic,
            fontSize = if (compact) 28.sp else 35.sp, lineHeight = if (compact) 32.sp else 39.sp,
        )
    }
}

@Composable
private fun Compass(modifier: Modifier) {
    val reduce = LocalReduceMotion.current
    val angle = remember { Animatable(COMPASS_TURN) }
    LaunchedEffect(reduce) {
        if (reduce) angle.snapTo(0f) else angle.animateTo(
            0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        )
    }
    val ink = JuntaInk
    Image(
        painterResource(R.drawable.cobre_needle), contentDescription = null,
        modifier = modifier.drawBehind {
            val stroke = Stroke(1.dp.toPx())
            repeat(ORBIT_COUNT) { index ->
                val fade = 1f - index.toFloat() / ORBIT_COUNT
                drawCircle(ink.copy(alpha = ORBIT_OPACITY * fade), (index + 1) * 12.dp.toPx(), style = stroke)
            }
        }.graphicsLayer { rotationZ = if (reduce) 0f else angle.value },
    )
}
