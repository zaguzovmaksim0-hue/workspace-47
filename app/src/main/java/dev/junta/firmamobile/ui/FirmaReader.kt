package dev.junta.firmamobile.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.shell.LocalShellSlots
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

private const val CARD_RATIO = 1.65f
private const val SHINE_MILLIS = 820
private const val BEAM_WIDTH = 0.32f
private const val BEAM_SLOPE = 0.4f
private const val MARK_TEXT_RATIO = 0.58f
private const val MARK_GLYPH_SCALE = 2.36f
private const val MARK_RADIUS = 0.333f
private val CardShape = RoundedCornerShape(25.dp)
private const val RIM_LIGHT_ARGB = 0x63FFF5DF
private const val RIM_SHADE_ARGB = 0x22000000
private const val RIM_COPPER_ARGB = 0x40FFC58B
private const val BEAM_ARGB = 0x38FFF9DC
private val MetalRim = Brush.linearGradient(
    listOf(Color(RIM_LIGHT_ARGB), Color(RIM_SHADE_ARGB), Color(RIM_COPPER_ARGB)),
)

/** Keep the reader mounted across password checks, including checks with no cached summary. */
@Composable
internal fun FirmaCardReader(
    insertedKey: Any?,
    modifier: Modifier = Modifier,
    unlocked: Boolean = false,
    card: @Composable () -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val open = rememberUpdatedState(unlocked)
    val shine = remember(reduce) { Animatable(1f) }
    // Do not celebrate a restored screen, returning to Inicio, or a preference change.
    LaunchedEffect(reduce, shine) {
        if (!reduce) {
            snapshotFlow { open.value }.drop(1).collectLatest { ready ->
                if (ready) {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    shine.snapTo(0f)
                    shine.animateTo(1f, tween(SHINE_MILLIS))
                } else shine.snapTo(1f)
            }
        }
    }
    Box(modifier.fillMaxWidth()) {
        card()
        if (insertedKey != null && unlocked && !reduce) {
            Box(Modifier.matchParentSize().clip(CardShape).drawBehind {
                val progress = shine.value
                if (progress < 1f) {
                    val width = size.width * BEAM_WIDTH
                    val x = progress * (size.width + width * 2) - width
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, Color(BEAM_ARGB), Color.Transparent),
                            Offset(x, 0f), Offset(x + width, width * BEAM_SLOPE),
                        ),
                    )
                }
            })
        }
    }
}

/** A minimum aspect height, not a fixed one: a long name or larger text grows the metal face. */
@Composable
internal fun FirmaCard(
    modifier: Modifier = Modifier,
    @DrawableRes finish: Int = R.drawable.cobre_closed,
    header: @Composable () -> Unit = { CardChip() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val shell = LocalShellSlots.current != null
    val inset = if (shell) 20.dp else 14.dp
    BoxWithConstraints(
        modifier.fillMaxWidth().shadow(9.dp, CardShape).clip(CardShape)
            .background(Firma.card).border(1.dp, MetalRim, CardShape),
    ) {
        val face = if (JuntaPaper.luminance() < JuntaInk.luminance()) nightPlate(finish) else finish
        Image(
            painterResource(face), null, Modifier.matchParentSize(),
            contentScale = ContentScale.FillBounds,
        )
        val minimum = if (shell) maxWidth / CARD_RATIO else 138.dp
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(min = minimum).padding(inset),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            header()
            Column(Modifier.fillMaxWidth().padding(top = if (shell) 22.dp else 10.dp), content = content)
        }
    }
}

@DrawableRes
private fun nightPlate(@DrawableRes face: Int): Int = when (face) {
    R.drawable.cobre_closed -> R.drawable.cobre_night_closed
    R.drawable.cobre_open -> R.drawable.cobre_night_open
    R.drawable.cobre_soon -> R.drawable.cobre_night_soon
    R.drawable.cobre_expired -> R.drawable.cobre_night_expired
    else -> face
}

@Composable
internal fun CardChip() {
    Image(painterResource(R.drawable.cobre_chip), null, Modifier.size(44.dp, 33.dp))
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

/** Use the launcher glyph as the F in the header, without its adaptive-icon safety margins. */
@Composable
internal fun FirmaMark(size: Dp = 26.dp, onTextLayout: (TextLayoutResult) -> Unit = {}) {
    val style = firmaMarkTextStyle(size, LocalDensity.current)
    val shape = RoundedCornerShape(size * MARK_RADIUS)
    val glyph = InlineTextContent(Placeholder(style.fontSize, style.fontSize, PlaceholderVerticalAlign.Center)) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.scale(MARK_GLYPH_SCALE))
    }
    Box(Modifier.size(size).shadow(3.dp, shape), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize())
        Text(
            text = buildAnnotatedString { appendInlineContent("mark", "F") },
            inlineContent = mapOf("mark" to glyph),
            style = style,
            maxLines = 1,
            onTextLayout = onTextLayout,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** Tighter tracking is a print preference, never a reason to truncate a credential. */
@Composable
internal fun FirmaCardField(
    label: String?,
    value: String,
    spoken: String,
    mono: Boolean = false,
    maxLines: Int = 1,
) {
    val type = when {
        mono -> firmaMono(15.sp)
        maxLines == 1 -> MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.9.sp)
        else -> MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.5).sp)
    }
    Column(modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }) {
        if (label != null) Text(label, color = Firma.cardMuted, style = MaterialTheme.typography.bodySmall)
        Text(
            text = value,
            color = Firma.cardInk,
            style = type.copy(shadow = Shadow(Color.Black, Offset(0f, 1f), 2f)),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun FirmaGhostCard(text: String?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.cobre_cards), null, Modifier.size(104.dp))
        if (text != null) {
            Spacer(Modifier.height(8.dp))
            Text(text, color = JuntaMutedInk, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}
