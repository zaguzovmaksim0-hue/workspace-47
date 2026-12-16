package dev.junta.firmamobile.ui.documents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.cobrePress

private const val DESK_START = 0xFF343154
private const val DESK_MIDDLE = 0xFF514C92
private const val DESK_END = 0xFF847DE1
private const val NIGHT_START = 0xFF272548
private const val NIGHT_MIDDLE = 0xFF3A3480
private const val NIGHT_END = 0xFF9F79D4
private const val DESK_INK = 0xFFFFFCF3
private const val DESK_HINT = 0xFFE5E3FF
private const val DESK_EDGE = 0x21FFFFFF
private const val DESK_LINE = 0x22EEEAFF
private const val RING_ORIGIN_X = 0.95f
private const val RING_ORIGIN_Y = 1.45f
private const val ART_WIDTH = 0.48f
private const val DARK_SURFACE = 0.5f

@Composable
internal fun DocumentDesk(unlocked: Boolean, onSign: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onSign,
        interactionSource = interaction,
        modifier = Modifier.fillMaxWidth().testTag("open-document-sign").cobrePress().semantics { role = Role.Button },
        shape = RoundedCornerShape(26.dp),
        color = Color(DESK_START),
        contentColor = Color(DESK_INK),
        border = BorderStroke(1.dp, Color(DESK_EDGE)),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints(Modifier.deskBackdrop(Firma.surface.luminance() < DARK_SURFACE).heightIn(min = 207.dp)) {
            val below = maxWidth < 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val art = (maxWidth * ART_WIDTH).coerceAtMost(if (below) 128.dp else 207.dp)
            DocumentIllustration(R.drawable.cobre_desk, interaction, Modifier.align(Alignment.BottomEnd).size(art))
            Column(
                modifier = Modifier.align(Alignment.CenterStart).padding(
                    start = 18.dp, top = 20.dp,
                    end = if (below) 18.dp else art,
                    bottom = if (below) art else 20.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.cobre_documents_copy),
                    color = Color(DESK_HINT), style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    stringResource(R.string.dv_sign), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, letterSpacing = (-1).sp,
                )
                Text(
                    stringResource(if (unlocked) R.string.dv_sign_hint else R.string.dv_unlock_hint),
                    color = Color(DESK_HINT), style = MaterialTheme.typography.bodySmall,
                )
                DeskAction(unlocked)
            }
        }
    }
}

// One touch target and one TalkBack action for the entire desk, including its printed button.
@Composable
private fun DeskAction(unlocked: Boolean) {
    Row(
        Modifier.padding(top = 6.dp).background(Firma.keyOrange, RoundedCornerShape(24.dp))
            .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(if (unlocked) R.string.dv_pick_pdf else R.string.cobre_documents_home),
            Modifier.weight(1f, fill = false), color = Firma.keyOrangeInk, style = MaterialTheme.typography.labelLarge,
        )
        Icon(painterResource(R.drawable.ic_ui_arrow_forward), null, Modifier.size(18.dp), tint = Firma.keyOrangeInk)
    }
}

private fun Modifier.deskBackdrop(night: Boolean) = drawWithCache {
    val gradient = Brush.linearGradient(
        if (night) listOf(Color(NIGHT_START), Color(NIGHT_MIDDLE), Color(NIGHT_END))
        else listOf(Color(DESK_START), Color(DESK_MIDDLE), Color(DESK_END)),
        // Keep the bright end behind the illustration when the copy wraps at large font scales.
        end = Offset(size.width.coerceAtLeast(size.height), size.height),
    )
    val lines = Brush.horizontalGradient(listOf(Color.Transparent, Color(DESK_LINE)), startX = size.width / 2)
    val origin = Offset(size.width * RING_ORIGIN_X, size.height * RING_ORIGIN_Y)
    val stroke = Stroke(1.dp.toPx())
    val step = 17.dp.toPx()
    val outer = origin.getDistance()
    onDrawBehind {
        drawRect(gradient)
        var radius = origin.y - size.height
        while (radius < outer) {
            drawCircle(lines, radius, origin, style = stroke)
            radius += step
        }
    }
}
