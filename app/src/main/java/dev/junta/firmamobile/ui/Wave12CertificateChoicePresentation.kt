package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Labels describe time validity; they never filter, sort or authorize a key. */
internal class Wave12CertificateChoicePresentation(locale: Locale, private val zone: ZoneId) {
    data class Row(
        val choice: CertificateEntryChoice,
        val from: String,
        val until: String,
        val status: CertificateValidityStatus,
    )

    private val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(zone)

    fun rows(choices: List<CertificateEntryChoice>, now: Instant): List<Row> = choices.map { choice ->
        val summary = choice.summary
        val status = CertificateValidityPresentation.evaluate(summary.validFrom, summary.validUntil, now, zone).status
        // A certificate nearing renewal is still valid, including its last instant.
        val badge = if (status == CertificateValidityStatus.EXPIRING_SOON) CertificateValidityStatus.VALID else status
        Row(choice, date.format(summary.validFrom), date.format(summary.validUntil), badge)
    }

    companion object {
        /** Reuse the home clock's inclusive expiry, minute and local-midnight scheduling for every entry. */
        fun nextRefreshMillis(choices: List<CertificateEntryChoice>, sample: CertificateClockSnapshot): Long =
            choices.minOfOrNull { nextCertificateRefreshMillis(sample, it.summary) } ?: EMPTY_REFRESH_MILLIS

        private const val EMPTY_REFRESH_MILLIS = 60_000L
    }
}
