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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowStatus
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** In-app metadata only. This does not change validation, session state or signing eligibility. */
// Compose UI entry points use PascalCase by convention.
@Suppress("FunctionNaming")
@Composable
internal fun CertificateExpirationNotice(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
    modifier: Modifier = Modifier,
) {
    val presentation = rememberHomeLocalePresentation()
    val radar = remember(summary.issuerName, summary.validUntil, snapshot.now, snapshot.zone) {
        evaluateCertificateRenewalRadar(summary, snapshot)
    }
    val notice = snapshot.validity(summary).lifecycleNotice()
    if (notice == null) {
        if (radar.assessment.status == FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN) {
            CertificateFnmtRadarCard(radar = radar, locale = presentation.locale, modifier = modifier)
        }
        return
    }
    CertificateExpirationNoticeBody(summary, snapshot, notice, radar, modifier)
}

@Composable
private fun CertificateExpirationNoticeBody(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
    notice: Wave12CertLifecyclePresentation,
    radar: CertificateRenewalRadarModel,
    modifier: Modifier,
) {
    val presentation = rememberHomeLocalePresentation()
    val locale = presentation.locale
    val instant = if (notice == Wave12CertLifecyclePresentation.StartsLater) summary.validFrom else summary.validUntil
    val timestamp = remember(instant, snapshot.zone, locale, notice) {
        notice.displayTimestamp(instant, snapshot.zone, locale)
    }
    // Retain the established precise, zone-qualified accessibility value, including at DST overlaps.
    val exactTime = remember(instant, snapshot.zone) { PreciseNoticeTime.withZone(snapshot.zone).format(instant) }
    val detail = notice.detailResource()
    val spokenDetail = presentation.text(detail, exactTime)
    Row(
        modifier = modifier.fillMaxWidth().testTag("certificate-expiration-notice")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .firmaBodyRecess(JuntaFieldShape, depth = 3.dp).padding(horizontal = 14.dp, vertical = 12.dp),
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
        Column(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                presentation.text(notice.titleResource()),
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                color = JuntaInk,
                style = MaterialTheme.typography.titleSmall,
            )
            if (notice is Wave12CertLifecyclePresentation.Countdown) Text(
                presentation.quantity(R.plurals.wave12_cert_life_days, notice.days, notice.days),
                modifier = Modifier.fillMaxWidth(),
                color = JuntaInk,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                presentation.text(detail, timestamp),
                modifier = Modifier.fillMaxWidth().semantics { text = AnnotatedString(spokenDetail) },
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall,
            )
            if (notice != Wave12CertLifecyclePresentation.StartsLater) {
                CertificateRenewalRadarInlineNote(radar = radar, locale = locale)
            }
        }
    }
}

private val PreciseNoticeTime = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX", Locale.ROOT)
private val NoticeDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
private val NoticeDateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

internal fun Wave12CertLifecyclePresentation.displayTimestamp(instant: Instant, zone: ZoneId, locale: Locale): String {
    val formatter = when (this) {
        Wave12CertLifecyclePresentation.Today, Wave12CertLifecyclePresentation.StartsLater -> NoticeDateTime
        Wave12CertLifecyclePresentation.Expired, is Wave12CertLifecyclePresentation.Countdown -> NoticeDate
    }
    return formatter.withLocale(locale).withZone(zone).format(instant)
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
