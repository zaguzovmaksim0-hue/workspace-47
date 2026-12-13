package dev.junta.firmamobile.ui.dnie

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.dnie.DnieCertificateDates
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReport
import dev.junta.firmamobile.certificate.dnie.DnieDateState
import dev.junta.firmamobile.ui.effectiveHomeLocale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun DnieDateReview(report: DnieCertificateReport) {
    val now = remember(report) { Instant.now() }
    CertificatePeriod(R.string.dnie_nfc_auth, report.authentication, now, "dnie-auth-dates")
    CertificatePeriod(R.string.dnie_nfc_sign, report.signature, now, "dnie-sign-dates")
    Text(stringResource(R.string.dnie_nfc_unverified), Modifier.testTag("dnie-unverified"))
}

@Composable
private fun CertificatePeriod(label: Int, dates: DnieCertificateDates, now: Instant, tag: String) {
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val format = remember(locale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
            .withZone(ZoneId.systemDefault())
    }
    Text(
        stringResource(label),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    val state = dates.stateAt(now)
    if (state == DnieDateState.NOT_YET) Text(stringResource(R.string.dnie_nfc_future, format.format(dates.from)))
    val end = if (state == DnieDateState.EXPIRED) R.string.dnie_nfc_expired else R.string.dnie_nfc_expires
    Text(stringResource(end, format.format(dates.until)), Modifier.testTag(tag))
}
