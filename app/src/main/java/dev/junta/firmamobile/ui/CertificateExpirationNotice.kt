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
import dev.junta.firmamobile.certificate.CertificateSummary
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
    val notice = snapshot.validity(summary).lifecycleNotice() ?: return
    val formatter = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX").withZone(snapshot.zone)
    val startsLater = notice == Wave12CertLifecyclePresentation.StartsLater
    val timestamp = formatter.format(if (startsLater) summary.validFrom else summary.validUntil)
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
            state = when (notice) {
                Wave12CertLifecyclePresentation.Expired -> FirmaLedState.ALERT
                Wave12CertLifecyclePresentation.StartsLater -> FirmaLedState.OFF
                else -> FirmaLedState.WARN
            },
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(notice.titleResource()),
                modifier = Modifier.semantics { heading() },
                color = JuntaInk,
                style = MaterialTheme.typography.titleSmall,
            )
            if (notice is Wave12CertLifecyclePresentation.Countdown) Text(
                pluralStringResource(R.plurals.wave12_cert_life_days, notice.days, notice.days),
                color = JuntaInk,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(notice.detailResource(), timestamp),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun Wave12CertLifecyclePresentation.titleResource(): Int = when (this) {
    Wave12CertLifecyclePresentation.StartsLater -> R.string.certificate_validity_not_yet_valid
    Wave12CertLifecyclePresentation.Expired -> R.string.certificate_expiration_expired_title
    Wave12CertLifecyclePresentation.Today -> R.string.certificate_expiration_today_title
    is Wave12CertLifecyclePresentation.Countdown -> if (lastWeek) R.string.certificate_expiration_week_title
        else R.string.certificate_expiration_soon_title
}

private fun Wave12CertLifecyclePresentation.detailResource(): Int = when (this) {
    Wave12CertLifecyclePresentation.StartsLater -> R.string.certificate_validity_starts_at
    Wave12CertLifecyclePresentation.Expired -> R.string.wave12_cert_life_replacement
    else -> R.string.wave12_cert_life_renewal
}
