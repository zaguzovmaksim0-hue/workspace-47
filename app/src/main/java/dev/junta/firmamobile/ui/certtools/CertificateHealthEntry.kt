package dev.junta.firmamobile.ui.certtools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.lifecycleNotice
import dev.junta.firmamobile.ui.rememberCertificateForegroundClock
import dev.junta.firmamobile.ui.renewalDate
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.FirmaColors
import dev.junta.firmamobile.ui.theme.cobrePress
import dev.junta.firmamobile.voicesummary.CertificateAccess
import dev.junta.firmamobile.voicesummary.VoiceSummary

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
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val validity = summary?.let(clock::validity)
    val spoken = VoiceSummary(locale).certificate(state.access(), validity)
    val radar = summary?.let { evaluateCertificateRenewalRadar(it, clock.now) }
    var open by remember(state) { mutableStateOf(false) }
    val tag = if (compact) "v15-health-compact" else "v15-health-card"
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).cobrePress()
        .semantics { stateDescription = spoken }
    Surface(
        onClick = { open = true },
        modifier = modifier,
        shape = RoundedCornerShape(if (compact) 14.dp else 22.dp),
        border = if (compact) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = if (compact) Color.Transparent else MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            if (compact) Modifier.padding(horizontal = 4.dp, vertical = 6.dp) else Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (compact) {
                HealthLink(radar, validity, Modifier.weight(1f))
                Icon(painterResource(R.drawable.ic_ui_open_in_new), null, Modifier.size(16.dp), tint = Firma.accentText)
            } else {
                Icon(painterResource(R.drawable.ic_ui_certificate), null, tint = Firma.accentText)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.v15_cert_title), style = MaterialTheme.typography.titleSmall)
                    Text(renewalStatus(radar), style = MaterialTheme.typography.bodyMedium, color = Firma.secondary)
                    if (radar != null) RemainingBar(validity, radar.notice)
                }
                Icon(painterResource(R.drawable.ic_ui_chevron_right), null)
            }
        }
    }
    if (open) HealthDetails(state, clock, radar) { open = false }
}

/** The date is already printed on the credential. Keep renewal advice and issuer-specific warnings. */
@Composable
private fun HealthLink(
    radar: CertificateRenewalRadarModel?,
    validity: CertificateValidityPresentation?,
    modifier: Modifier,
) {
    val advice = when (radar?.notice) {
        RenewalNotice.CURRENT -> null
        RenewalNotice.SOON -> if (validity?.lifecycleNotice() == null) {
            stringResource(R.string.cobre_renew_prompt)
        } else null
        else -> renewalStatus(radar)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(R.string.v15_cert_view), style = MaterialTheme.typography.labelLarge,
            color = Firma.accentText,
        )
        if (advice != null) Text(advice, style = MaterialTheme.typography.bodySmall, color = Firma.secondary)
    }
}

internal fun FirmaColors.renewalBarColor(notice: RenewalNotice) = when (notice) {
    RenewalNotice.CURRENT -> certificateProgress
    RenewalNotice.SOON, RenewalNotice.FNMT_SOON -> ledWarn
    RenewalNotice.EXPIRED -> ledAlert
    RenewalNotice.FUTURE, RenewalNotice.INVALID -> ledOff
}

@Composable
private fun RemainingBar(validity: CertificateValidityPresentation?, notice: RenewalNotice) {
    val segment = validity?.segmentIndex ?: return
    if (notice == RenewalNotice.INVALID || notice == RenewalNotice.FUTURE) return
    val expired = notice == RenewalNotice.EXPIRED
    val remaining = if (expired) 0f else 1f - segment.toFloat() / CertificateValidityPresentation.SEGMENT_COUNT
    val tone = Firma.renewalBarColor(notice)
    LinearProgressIndicator(
        progress = { remaining },
        modifier = Modifier.fillMaxWidth().height(8.dp).testTag("v15-health-bar"),
        color = tone,
        trackColor = if (expired) tone else Firma.border,
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable
internal fun renewalStatus(radar: CertificateRenewalRadarModel?): String = when (radar?.notice) {
    RenewalNotice.INVALID, null -> stringResource(R.string.v15_cert_no_dates)
    RenewalNotice.FUTURE -> stringResource(R.string.v15_cert_future)
    RenewalNotice.EXPIRED -> stringResource(R.string.v15_cert_expired)
    RenewalNotice.FNMT_SOON -> stringResource(R.string.v15_cert_fnmt_soon)
    RenewalNotice.SOON, RenewalNotice.CURRENT -> {
        val date = renewalDate(radar.assessment.expiryDate, effectiveHomeLocale(LocalConfiguration.current))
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
