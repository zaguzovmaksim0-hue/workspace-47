package dev.junta.firmamobile.ui.documents

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DocumentHeading(onJournal: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            stringResource(R.string.dv_documents),
            Modifier.padding(end = 8.dp).heightIn(min = 48.dp).wrapContentHeight().semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        TextButton(
            onClick = onJournal,
            modifier = Modifier.heightIn(min = 48.dp).testTag("open-verification-journal"),
        ) {
            Icon(painterResource(R.drawable.ic_ui_history), null, Modifier.size(20.dp))
            Text(
                stringResource(R.string.dv_journal),
                Modifier.padding(start = 6.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private enum class DocumentChoice(
    @DrawableRes val icon: Int,
    @StringRes val title: Int,
    val tag: String,
) {
    SIGN(R.drawable.ic_ui_v15_doc_sign, R.string.dv_sign, "open-document-sign"),
    VERIFY(R.drawable.ic_ui_v15_doc_verify, R.string.dv_verify, "open-offline-verification"),
}

// Two equally tall choices on a regular phone. Never squeeze large text into a half-width column.
@Composable
internal fun DocumentChoices(unlocked: Boolean, onSign: () -> Unit, onVerify: () -> Unit) {
    val signHint = if (unlocked) R.string.dv_sign_hint else R.string.dv_unlock_hint
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val pairWidth = 328.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth >= pairWidth) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val half = Modifier.weight(1f).fillMaxHeight()
                ChoiceTile(DocumentChoice.SIGN, signHint, half, onSign)
                ChoiceTile(DocumentChoice.VERIFY, R.string.dv_verify_hint, half, onVerify)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceTile(DocumentChoice.SIGN, signHint, Modifier.fillMaxWidth(), onSign)
                ChoiceTile(DocumentChoice.VERIFY, R.string.dv_verify_hint, Modifier.fillMaxWidth(), onVerify)
            }
        }
    }
}

@Composable
private fun ChoiceTile(choice: DocumentChoice, @StringRes detail: Int, modifier: Modifier, open: () -> Unit) {
    val sign = choice == DocumentChoice.SIGN
    val ink = if (sign) Firma.keyOrangeInk else MaterialTheme.colorScheme.onSurface
    val icon = if (sign) Firma.keyOrangeInk else Firma.accentText
    Surface(
        onClick = open,
        modifier = modifier.heightIn(min = 48.dp).testTag(choice.tag).semantics { role = Role.Button },
        shape = MaterialTheme.shapes.extraLarge,
        color = if (sign) Firma.keyOrange else Firma.surface,
        contentColor = ink,
        border = if (sign) null else BorderStroke(1.dp, Firma.border),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(painterResource(choice.icon), null, Modifier.size(36.dp), tint = icon)
                Icon(painterResource(R.drawable.ic_ui_arrow_forward), null, Modifier.size(20.dp))
            }
            Text(stringResource(choice.title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(detail),
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (sign) ink else Firma.secondary,
            )
        }
    }
}
