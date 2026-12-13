package dev.junta.firmamobile.ui.certtools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.radar.CertificateRenewalRadarModel
import dev.junta.firmamobile.certificate.radar.RenewalNotice
import dev.junta.firmamobile.certificate.radar.evaluateCertificateRenewalRadar
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.CertificateClockSnapshot
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.ConsentActionLabel
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.consentActionModifier
import dev.junta.firmamobile.ui.dnie.DnieCertificateEntry
import dev.junta.firmamobile.ui.primaryLocale
import dev.junta.firmamobile.ui.rememberCertificateForegroundClock
import dev.junta.firmamobile.voicesummary.CertificateAccess
import dev.junta.firmamobile.voicesummary.VoiceSummary
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private fun CertificateUiState.currentSummary(): CertificateSummary? = when (this) {
    is CertificateUiState.Locked -> summary
    is CertificateUiState.Unlocked -> summary
    is CertificateUiState.Unlocking -> summary
    else -> null
}

private fun CertificateUiState.access(): CertificateAccess = when (this) {
    is CertificateUiState.Locked -> if (revocationPending) CertificateAccess.LOCKING else CertificateAccess.LOCKED
    is CertificateUiState.Unlocked -> CertificateAccess.UNLOCKED
    is CertificateUiState.Unlocking -> CertificateAccess.UNLOCKING
    else -> CertificateAccess.NONE
}

@Composable
internal fun CertificateHealthEntry(state: CertificateUiState, compact: Boolean = false) {
    val summary = state.currentSummary()
    val clock = rememberCertificateForegroundClock(summary)
    val locale = primaryLocale(LocalConfiguration.current)
    val validity = summary?.let(clock::validity)
    val spoken = VoiceSummary(locale).certificate(state.access(), validity)
    val radar = summary?.let { evaluateCertificateRenewalRadar(it, clock.now) }
    var open by remember(state) { mutableStateOf(false) }
    val label = renewalStatus(radar)
    val tag = if (compact) "v15-health-compact" else "v15-health-card"
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
        .semantics { stateDescription = spoken }
    Surface(
        onClick = { open = true },
        modifier = modifier,
        shape = RoundedCornerShape(if (compact) 14.dp else 22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier.padding(if (compact) 10.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_ui_certificate), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val title = if (compact) R.string.v15_cert_view else R.string.v15_cert_title
                Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                Text(label, style = MaterialTheme.typography.bodyMedium)
                if (!compact) RemainingBar(validity)
            }
        }
    }
    if (open) HealthDetails(state, clock, radar) { open = false }
}

@Composable
private fun RemainingBar(validity: CertificateValidityPresentation?) {
    val segment = validity?.segmentIndex ?: return
    val last = CertificateValidityPresentation.SEGMENT_COUNT - 1
    val remaining = 1f - segment.toFloat() / last
    LinearProgressIndicator(progress = { remaining }, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun renewalStatus(radar: CertificateRenewalRadarModel?): String = when (radar?.notice) {
    RenewalNotice.INVALID, null -> stringResource(R.string.v15_cert_no_dates)
    RenewalNotice.FUTURE -> stringResource(R.string.v15_cert_future)
    RenewalNotice.EXPIRED -> stringResource(R.string.v15_cert_expired)
    RenewalNotice.FNMT_SOON -> stringResource(R.string.v15_cert_fnmt_soon)
    RenewalNotice.SOON, RenewalNotice.CURRENT -> {
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(primaryLocale(LocalConfiguration.current)).format(radar.assessment.expiryDate)
        val label = if (radar.notice == RenewalNotice.SOON) R.string.v15_cert_soon else R.string.v15_cert_until
        stringResource(label, date)
    }
}

@Composable
private fun HealthDetails(
    state: CertificateUiState,
    clock: CertificateClockSnapshot,
    radar: CertificateRenewalRadarModel?,
    close: () -> Unit,
) {
    AccessibleConsentDialog(
        onDismissRequest = close,
        modifier = Modifier.testTag("v15-health-details"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.v15_cert_title)) },
        text = {
            FilterObscuredTouches()
            Text(renewalStatus(radar), style = MaterialTheme.typography.titleMedium)
            if (state is CertificateUiState.Unlocked) {
                ActiveCertificateCheck(state.summary, clock.now)
            } else if (state.currentSummary() != null) {
                Text(stringResource(R.string.v15_cert_unlock_first))
            }
            Text(stringResource(R.string.v15_cert_scope), style = MaterialTheme.typography.bodySmall)
            DnieCertificateEntry()
        },
        confirmButton = {
            TextButton(onClick = close, modifier = consentActionModifier()) {
                ConsentActionLabel(stringResource(R.string.close))
            }
        },
        dismissButton = {},
    )
}
