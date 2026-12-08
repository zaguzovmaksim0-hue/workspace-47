package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateExpirationWindow
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.time.format.DateTimeFormatter

/** In-app metadata only. This does not change validation, session state or signing eligibility. */
// Compose UI entry points use PascalCase by convention.
@Suppress("FunctionNaming")
@Composable
internal fun CertificateExpirationNotice(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
    modifier: Modifier = Modifier,
) {
    val validity = snapshot.validity(summary)
    val warning = validity.warning
    val notYetValid = validity.status == CertificateValidityStatus.NOT_YET_VALID
    if (warning == null && !notYetValid) return
    val formatter = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX").withZone(snapshot.zone)
    val timestamp = formatter.format(summary.validUntil)
    val title = stringResource(when (warning?.window) {
        CertificateExpirationWindow.WITHIN_THIRTY_DAYS -> R.string.certificate_expiration_soon_title
        CertificateExpirationWindow.WITHIN_SEVEN_DAYS -> R.string.certificate_expiration_week_title
        CertificateExpirationWindow.TODAY -> R.string.certificate_expiration_today_title
        CertificateExpirationWindow.EXPIRED -> R.string.certificate_expiration_expired_title
        null -> R.string.certificate_validity_not_yet_valid
    })
    val days = warning?.daysRemaining?.toInt() ?: 0
    val copy = when {
        notYetValid -> stringResource(R.string.certificate_validity_starts_at, formatter.format(summary.validFrom))
        days > 0 -> pluralStringResource(R.plurals.certificate_expiration_days, days, days, timestamp)
        else -> stringResource(R.string.certificate_expiration_timestamp_copy, timestamp)
    }
    val urgent = warning?.window != CertificateExpirationWindow.WITHIN_THIRTY_DAYS
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("certificate-expiration-notice")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .firmaBodyRecess(JuntaFieldShape, depth = 3.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        FirmaLed(
            state = if (urgent) FirmaLedState.ALERT else FirmaLedState.WARN,
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                color = JuntaInk,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(copy, color = JuntaMutedInk, style = MaterialTheme.typography.bodySmall)
        }
    }
}
