package dev.junta.firmamobile.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.ChipEdge
import dev.junta.firmamobile.ui.theme.ChipHighlight
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaMutedInk

private val InsertLift = 8.dp
private const val INSERT_DAMPING = 0.86f
private const val INSERT_STIFFNESS = 240f
private const val INSERT_FADE = 0.55f
private const val GHOST_DASH = 7f
private const val MARK_TEXT_RATIO = 0.58f
private const val MARK_EDGE_ALPHA = 0.16f
private const val MARK_RADIUS = 0.333f

/** A whole card, including its lower corners. Never crop or add a slot under the card. */
@Composable
internal fun FirmaCardReader(
    insertedKey: Any?,
    modifier: Modifier = Modifier,
    card: @Composable () -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val lift = remember(insertedKey) { Animatable(if (!reduce && insertedKey != null) 1f else 0f) }
    LaunchedEffect(insertedKey, reduce) {
        if (reduce) lift.snapTo(0f) else if (insertedKey != null) {
            lift.animateTo(0f, spring(dampingRatio = INSERT_DAMPING, stiffness = INSERT_STIFFNESS))
        }
    }
    Box(
        modifier.fillMaxWidth().graphicsLayer {
            translationY = if (reduce) 0f else lift.value * InsertLift.toPx()
            alpha = if (reduce) 1f else 1f - INSERT_FADE * lift.value
        },
    ) { card() }
}

/** The validity caption belongs with the credential, never floating between the route and the card. */
@Suppress("FunctionNaming")
@Composable
internal fun FirmaCard(
    modifier: Modifier = Modifier,
    locked: Boolean = false,
    caption: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val card = Brush.linearGradient(listOf(Firma.card, Firma.cardMid, Firma.cardEdge))
    val chip = Firma.chip
    val chipLine = Firma.chipLine
    Column(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawRoundRect(card, cornerRadius = CornerRadius(22.dp.toPx()))
                drawSecurityThread(chip)
            }
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(modifier = Modifier.size(width = 38.dp, height = 28.dp)) { drawChip(chip, chipLine) }
            Box(Modifier.weight(1f).padding(horizontal = 12.dp)) { caption?.invoke() }
            if (locked) {
                Icon(
                    painter = painterResource(R.drawable.ic_ui_lock),
                    contentDescription = null,
                    tint = Firma.cardMuted,
                    modifier = Modifier.size(19.dp),
                )
            }
            if (caption == null && !locked) FirmaMark()
        }
        Spacer(modifier = Modifier.height(10.dp))
        content()
    }
}

// Fine engraved lines cross only the free corner; the credential's printed fields stay on a solid ground.
@Suppress("MagicNumber") // Vector geometry for the printed security thread.
private fun DrawScope.drawSecurityThread(ink: Color) {
    val edge = 22.dp.toPx()
    val span = 108.dp.toPx()
    val cut = size.width - span
    val thread = ink.copy(alpha = 0.19f)
    clipRect(left = cut, top = 0f, right = size.width - edge, bottom = edge) {
        val path = Path()
        repeat(7) { index ->
            val shift = index * 3.dp.toPx()
            path.reset()
            path.moveTo(cut + shift, 0f)
            path.cubicTo(
                cut + 18.dp.toPx() + shift, edge, cut + 40.dp.toPx() + shift, edge,
                cut + 64.dp.toPx() + shift, 0f,
            )
            drawPath(path, thread, style = Stroke(0.75.dp.toPx()))
        }
    }
}

internal fun firmaMarkTextStyle(size: Dp, density: Density): TextStyle {
    val textSize = with(density) { (size * MARK_TEXT_RATIO).toSp() }
    return TextStyle(
        color = Color.White,
        fontSize = textSize,
        lineHeight = textSize,
        fontWeight = FontWeight.Bold,
    )
}

/** The black F badge printed in the card's corner. */
@Suppress("FunctionNaming")
@Composable
internal fun FirmaMark(size: Dp = 26.dp, onTextLayout: (TextLayoutResult) -> Unit = {}) {
    val face = Firma.slot
    val style = firmaMarkTextStyle(size, LocalDensity.current)
    Box(
        modifier = Modifier
            .size(size)
            .drawBehind {
                val corner = CornerRadius(this.size.minDimension * MARK_RADIUS)
                drawRoundRect(face, cornerRadius = corner)
                drawRoundRect(
                    Color.White.copy(alpha = MARK_EDGE_ALPHA), cornerRadius = corner, style = Stroke(1.dp.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "F",
            style = style,
            maxLines = 1,
            onTextLayout = onTextLayout,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** A small printed caption on the card, such as "titular". */
@Suppress("FunctionNaming")
@Composable
internal fun FirmaCardLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = Firma.cardMuted,
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
    )
}

/**
 * One printed field: the visual caption and value, announced as the full localized sentence
 * (for example "Titular: Persona de Prueba"). A one-line print preference uses tighter tracking,
 * not a line cap: the complete owner, issuer, identifier or expiry can always wrap.
 */
@Suppress("FunctionNaming", "LongParameterList")
@Composable
internal fun FirmaCardField(
    label: String,
    value: String,
    spoken: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    maxLines: Int = 1,
) {
    Column(modifier = modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }) {
        FirmaCardLabel(label)
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = value,
            color = Firma.cardInk,
            style = if (mono) {
                if (maxLines == 1) firmaMono(15.sp, letterSpacing = 0.sp)
                else MaterialTheme.typography.titleMedium.copy(letterSpacing = 0.4.sp)
            } else {
                MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, lineHeight = 19.sp)
            },
            fontWeight = if (mono) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** The empty reader: a dashed outline where the card goes and an arrow into the slot. */
@Suppress("FunctionNaming")
@Composable
internal fun FirmaGhostCard(text: String?, modifier: Modifier = Modifier) {
    val line = JuntaMutedInk.copy(alpha = 0.55f)
    val wash = Firma.recess.copy(alpha = 0.45f)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 150.dp)
            .drawBehind {
                val radius = CornerRadius(15.dp.toPx())
                drawRoundRect(wash, cornerRadius = radius)
                drawRoundRect(
                    line,
                    cornerRadius = radius,
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(GHOST_DASH * density, GHOST_DASH * density),
                        ),
                    ),
                )
            }
            .padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (text != null) {
            Text(
                text = text,
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(14.dp))
        }
        Canvas(modifier = Modifier.size(width = 22.dp, height = 26.dp)) { drawInsertArrow(line) }
    }
}

@Suppress("MagicNumber") // Proportions of the drawn arrow.
private fun DrawScope.drawInsertArrow(color: Color) {
    val width = 2.dp.toPx()
    val cx = size.width / 2
    val tip = Offset(cx, size.height * 0.84f)
    val wing = size.width * 0.36f
    drawLine(color, Offset(cx, 0f), Offset(cx, size.height * 0.82f), width, StrokeCap.Round)
    drawLine(color, Offset(cx - wing, size.height / 2), tip, width, StrokeCap.Round)
    drawLine(color, Offset(cx + wing, size.height / 2), tip, width, StrokeCap.Round)
}

@Suppress("MagicNumber") // Proportions of the drawn contact pads.
private fun DrawScope.drawChip(fill: Color, line: Color) {
    val radius = CornerRadius(6.dp.toPx())
    drawRoundRect(Brush.linearGradient(listOf(ChipHighlight, fill, ChipEdge)), cornerRadius = radius)
    val w = size.width
    val h = size.height
    val stroke = 1.dp.toPx()
    drawRoundRect(line, cornerRadius = radius, style = Stroke(stroke))
    val left = w * 0.32f
    val right = w * 0.68f
    drawLine(line, Offset(left, 0f), Offset(left, h), stroke)
    drawLine(line, Offset(right, 0f), Offset(right, h), stroke)
    for (y in listOf(h * 0.34f, h * 0.66f)) {
        drawLine(line, Offset(0f, y), Offset(left, y), stroke)
        drawLine(line, Offset(right, y), Offset(w, y), stroke)
    }
    drawLine(line, Offset(left, h * 0.5f), Offset(right, h * 0.5f), stroke)
}
