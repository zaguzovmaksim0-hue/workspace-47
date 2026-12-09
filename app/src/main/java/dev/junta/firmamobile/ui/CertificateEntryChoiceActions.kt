package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.time.Instant

/** Choice actions for a multi-key file; absent where the panel cannot choose. */
internal class CertificateEntryChoiceActions(
    val onChoose: (CertificateEntryChoice) -> Unit,
    val onCancel: () -> Unit,
)

internal val LocalCertificateEntryChoice = staticCompositionLocalOf<CertificateEntryChoiceActions?> { null }

@Composable
internal fun certificateEntryChooser(state: CertificateUiState.Locked) {
    val actions = LocalCertificateEntryChoice.current
    val enabled = actions.choiceEnabled
    val snapshot = rememberCertificateForegroundClock(
        Wave12CertificateChoicePresentation.clockReference(state.choices, Instant.now()),
    )
    val locale = LocalConfiguration.current.locales[0]
    val presentation = remember(locale, snapshot.zone) { Wave12CertificateChoicePresentation(locale, snapshot.zone) }
    Column(modifier = Modifier.fillMaxWidth().testTag("certificate-entry-chooser")) {
        Text(
            stringResource(
                R.string.certificate_entry_choose_title,
                certificateDisplayNameText(state.reference.displayName),
            ),
            color = JuntaInk,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(modifier = Modifier.height(12.dp))
        CertificateChoiceGuidance(state.choices.size)
        Spacer(modifier = Modifier.height(12.dp))
        presentation.rows(state.choices, snapshot.now).forEach { row ->
            key(row.choice.number) {
                certificateEntryChoiceRow(row, enabled = enabled) { actions?.onChoose?.invoke(row.choice) }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
        Spacer(modifier = Modifier.height(4.dp))
        JuntaOutlinedAction(
            text = stringResource(R.string.certificate_entry_cancel),
            onClick = { actions?.onCancel?.invoke() },
            enabled = enabled,
        )
    }
}

internal val CertificateEntryChoiceActions?.choiceEnabled: Boolean
    get() = this != null

@Composable
private fun CertificateChoiceGuidance(count: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.wave19_choice_count, count),
            color = JuntaInk,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.wave19_choice_guidance),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** A single button, with wrapping text in reading order even at large font scales. */
@Composable
private fun certificateEntryChoiceRow(
    row: Wave12CertificateChoicePresentation.Row,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val choice = row.choice
    val summary = choice.summary
    FirmaKey(
        onClick = onClick,
        style = FirmaKeyStyle.LIGHT,
        shape = FirmaWideKeyShape,
        modifier = Modifier.fillMaxWidth().testTag("certificate-entry-${choice.number}"),
        enabled = enabled,
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.wave12_choice_entry_number, choice.number),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                certificateDisplayNameText(summary.ownerName),
                color = JuntaInk,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                stringResource(R.string.certificate_issuer, certificateDisplayNameText(summary.issuerName)),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodyMedium,
            )
            CertificateChoiceValidity(row)
        }
    }
}

@Composable
private fun CertificateChoiceValidity(row: Wave12CertificateChoicePresentation.Row) {
    Text(
        stringResource(R.string.certificate_valid_from, row.from),
        color = JuntaMutedInk,
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        stringResource(R.string.certificate_valid_until, row.until),
        color = JuntaInk,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
    )
    JuntaStatusPill(stringResource(row.status.labelRes()), row.status.choiceTone())
    row.status.choiceHintRes()?.let { hint ->
        Text(
            stringResource(hint),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@StringRes
internal fun CertificateValidityStatus.choiceHintRes(): Int? = when (this) {
    CertificateValidityStatus.EXPIRED -> R.string.wave19_choice_expired_hint
    CertificateValidityStatus.NOT_YET_VALID -> R.string.wave19_choice_future_hint
    CertificateValidityStatus.VALID, CertificateValidityStatus.EXPIRING_SOON -> null
}

private fun CertificateValidityStatus.choiceTone(): JuntaTone = when (this) {
    CertificateValidityStatus.NOT_YET_VALID -> JuntaTone.SAFFRON
    CertificateValidityStatus.EXPIRED -> JuntaTone.CORAL
    CertificateValidityStatus.VALID, CertificateValidityStatus.EXPIRING_SOON -> JuntaTone.MINT
}
