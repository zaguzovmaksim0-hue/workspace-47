package dev.junta.firmamobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.ui.shell.LocalShellSlots
import dev.junta.firmamobile.ui.theme.Firma
import java.time.format.DateTimeFormatter

private const val OPEN_GOLD_ARGB = 0xFFFFDD9A
private const val WARNING_GOLD_ARGB = 0xFFFFCB75
private const val EXPIRED_CORAL_ARGB = 0xFFFFB4A6
private val OpenGold = Color(OPEN_GOLD_ARGB)
private val WarningGold = Color(WARNING_GOLD_ARGB)
private val ExpiredCoral = Color(EXPIRED_CORAL_ARGB)
private const val STATUS_WEIGHT = 1.2f
private const val HOOK_START = 180f
private const val HOOK_SWEEP = 180f

private fun CertificateValidityStatus.finish(open: Boolean) = when (this) {
    CertificateValidityStatus.EXPIRED -> R.drawable.cobre_expired
    CertificateValidityStatus.EXPIRING_SOON, CertificateValidityStatus.NOT_YET_VALID -> R.drawable.cobre_soon
    CertificateValidityStatus.VALID -> if (open) R.drawable.cobre_open else R.drawable.cobre_closed
}

@Composable
internal fun SummaryCard(summary: CertificateSummary, state: CertificateUiState, snapshot: CertificateClockSnapshot) {
    val shell = LocalShellSlots.current
    val open = state is CertificateUiState.Unlocked
    val validity = snapshot.validity(summary)
    val owner = certificateDisplayNameText(summary.ownerName)
    val issuer = certificateDisplayNameText(summary.issuerName)
    // An embedded reader with no detail sheet already shows the date on its expandable display.
    val hasDisplay = open && shell?.certificateHealth == null
    val printStatus = shell != null && (!hasDisplay || validity.status != CertificateValidityStatus.VALID)
    FirmaCard(
        finish = validity.status.finish(open),
        header = { CredentialHeader(issuer, state, validity.status, printStatus) },
    ) {
        FirmaCardField(
            label = null,
            value = owner,
            spoken = stringResource(R.string.certificate_owner, owner),
            maxLines = 2,
        )
        if (!hasDisplay) CardExpiry(summary, snapshot, validity)
    }
}

@Composable
private fun CredentialHeader(
    issuer: String,
    state: CertificateUiState,
    validity: CertificateValidityStatus,
    printStatus: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = printStatus && maxWidth < 276.dp * LocalDensity.current.fontScale
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardChip()
                Box(Modifier.weight(1f)) {
                    FirmaCardField(null, issuer, stringResource(R.string.certificate_issuer, issuer))
                }
                if (!stacked) {
                    val end = if (printStatus) Modifier.weight(STATUS_WEIGHT) else Modifier
                    CardStatus(state, validity, printStatus, end)
                }
            }
            if (stacked) CardStatus(state, validity, printStatus, Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun CardStatus(
    state: CertificateUiState,
    validity: CertificateValidityStatus,
    printStatus: Boolean,
    modifier: Modifier,
) {
    val open = state is CertificateUiState.Unlocked
    val ink = when (validity) {
        CertificateValidityStatus.EXPIRED -> ExpiredCoral
        CertificateValidityStatus.EXPIRING_SOON, CertificateValidityStatus.NOT_YET_VALID -> WarningGold
        CertificateValidityStatus.VALID -> if (open) OpenGold else Firma.cardInk
    }
    Row(
        modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
    ) {
        if (printStatus) {
            val label = when (validity) {
                CertificateValidityStatus.EXPIRED -> R.string.widget_firma_expired
                CertificateValidityStatus.EXPIRING_SOON -> R.string.widget_firma_soon
                CertificateValidityStatus.NOT_YET_VALID -> R.string.widget_firma_future
                CertificateValidityStatus.VALID -> if (open) R.string.cobre_card_open else homeStatus(state).first
            }
            val presentation = rememberHomeLocalePresentation()
            val spoken = presentation.text(validity.labelRes())
            Text(
                presentation.text(label).replaceFirstChar { it.titlecase(presentation.locale) },
                modifier = Modifier.weight(1f, fill = false).testTag("certificate-validity-status")
                    .clearAndSetSemantics { text = AnnotatedString(spoken); liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelMedium,
                color = ink,
            )
        }
        if (open) OpenLock() else Icon(painterResource(R.drawable.ic_ui_lock), null, Modifier.size(21.dp), tint = ink)
    }
}

@Composable
private fun OpenLock() {
    Canvas(Modifier.size(23.dp)) {
        val stroke = 2.dp.toPx()
        drawArc(
            OpenGold, HOOK_START, HOOK_SWEEP, false,
            topLeft = Offset(10.dp.toPx(), stroke), size = Size(10.dp.toPx(), 10.dp.toPx()),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawLine(OpenGold, Offset(10.dp.toPx(), 7.dp.toPx()), Offset(10.dp.toPx(), 12.dp.toPx()), stroke)
        drawRoundRect(
            OpenGold, Offset(stroke, 10.dp.toPx()), Size(16.dp.toPx(), 12.dp.toPx()), CornerRadius(3.dp.toPx()),
        )
        drawLine(
            Color.Black, Offset(10.dp.toPx(), 15.dp.toPx()), Offset(10.dp.toPx(), 17.dp.toPx()),
            stroke, StrokeCap.Round,
        )
    }
}

@Composable
private fun CardExpiry(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
    validity: CertificateValidityPresentation,
) {
    val presentation = rememberHomeLocalePresentation()
    val status = validity.status
    val notice = validity.lifecycleNotice()
    val date = if (notice == Wave12CertLifecyclePresentation.Today) {
        Wave12CertLifecyclePresentation.Today.displayTimestamp(summary.validUntil, snapshot.zone, presentation.locale)
    } else homeExpiryDate(summary.validUntil, snapshot.zone, presentation.locale)
    val formatter = DateTimeFormatter.ISO_LOCAL_DATE.withZone(snapshot.zone)
    val spoken = presentation.text(
        R.string.certificate_validity, formatter.format(summary.validFrom), formatter.format(summary.validUntil),
    )
    val expired = status == CertificateValidityStatus.EXPIRED
    Box(
        Modifier.padding(top = 8.dp).testTag("home-card-expiry")
            .clearAndSetSemantics { text = AnnotatedString(spoken) },
    ) {
        Text(
            presentation.text(if (expired) R.string.dnie_nfc_expired else R.string.v15_cert_until, date),
            style = MaterialTheme.typography.bodyMedium,
            color = when (status) {
                CertificateValidityStatus.EXPIRED -> ExpiredCoral
                CertificateValidityStatus.EXPIRING_SOON -> WarningGold
                else -> Firma.cardMuted
            },
        )
    }
}
