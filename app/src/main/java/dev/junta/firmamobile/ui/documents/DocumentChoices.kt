package dev.junta.firmamobile.ui.documents

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress

@Composable
internal fun DocumentHeading() {
    Text(
        stringResource(R.string.dv_documents),
        Modifier.padding(vertical = 6.dp).semantics { heading() },
        color = JuntaInk,
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
    )
}

private enum class DocumentChoice(
    @DrawableRes val image: Int,
    @StringRes val title: Int,
    @StringRes val caption: Int,
    @StringRes val detail: Int,
    val tag: String,
) {
    VERIFY(
        R.drawable.cobre_seal, R.string.dv_verify, R.string.cobre_documents_offline,
        R.string.dv_verify_hint, "open-offline-verification",
    ),
    HISTORY(
        R.drawable.cobre_calendar, R.string.cobre_documents_journal, R.string.cobre_documents_session,
        R.string.dv_journal, "open-verification-journal",
    ),
}

@Composable
internal fun DocumentChoices(onVerify: () -> Unit, onJournal: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val pairWidth = 328.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth >= pairWidth) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val half = Modifier.weight(1f).fillMaxHeight()
                ChoiceTile(DocumentChoice.VERIFY, half, stacked = true, open = onVerify)
                ChoiceTile(DocumentChoice.HISTORY, half, stacked = true, open = onJournal)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceTile(DocumentChoice.VERIFY, Modifier.fillMaxWidth(), stacked = false, open = onVerify)
                ChoiceTile(DocumentChoice.HISTORY, Modifier.fillMaxWidth(), stacked = false, open = onJournal)
            }
        }
    }
}

@Composable
private fun ChoiceTile(choice: DocumentChoice, modifier: Modifier, stacked: Boolean, open: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val detail = stringResource(choice.detail)
    val wash = if (choice == DocumentChoice.VERIFY) Firma.status else Firma.accentSoft
    Surface(
        onClick = open,
        interactionSource = interaction,
        modifier = modifier.heightIn(min = 48.dp).testTag(choice.tag).cobrePress().semantics {
            role = Role.Button
            stateDescription = detail
        },
        shape = RoundedCornerShape(24.dp),
        color = Firma.surface,
        border = BorderStroke(1.dp, Firma.border),
        shadowElevation = 2.dp,
    ) {
        val body = Modifier.background(Brush.linearGradient(listOf(wash, Firma.surface))).padding(15.dp)
        if (stacked) {
            Column(body, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                DocumentIllustration(choice.image, interaction, Modifier.size(60.dp))
                ChoiceLabel(choice)
            }
        } else {
            Row(
                body,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DocumentIllustration(choice.image, interaction, Modifier.size(48.dp))
                ChoiceLabel(choice)
            }
        }
    }
}

@Composable
private fun ChoiceLabel(choice: DocumentChoice) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(choice.title), color = JuntaInk,
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        )
        Text(stringResource(choice.caption), color = JuntaMutedInk, style = MaterialTheme.typography.bodySmall)
    }
}

private const val ART_TILT = -8f
private const val ART_GROWTH = 0.05f

@Composable
internal fun DocumentIllustration(@DrawableRes image: Int, interaction: MutableInteractionSource, modifier: Modifier) {
    val motion = if (LocalReduceMotion.current) {
        Modifier
    } else {
        val pressed by interaction.collectIsPressedAsState()
        val amount by animateFloatAsState(if (pressed) 1f else 0f, label = "Document illustration")
        Modifier.graphicsLayer {
            rotationZ = ART_TILT * amount
            translationY = -5.dp.toPx() * amount
            scaleX = 1f + ART_GROWTH * amount
            scaleY = scaleX
        }
    }
    Image(painterResource(image), contentDescription = null, modifier = modifier.then(motion))
}
