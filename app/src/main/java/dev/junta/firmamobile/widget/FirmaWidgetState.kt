package dev.junta.firmamobile.widget

import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowPolicy
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowStatus
import java.time.Instant

internal enum class WidgetCertStatus { ACTIVE, RENEWAL_WINDOW, NOT_YET_VALID, EXPIRED, NO_CERTIFICATE }

/** The launcher is a different process. No names, aliases, URIs, identifiers or unlock state cross that boundary. */
internal data class FirmaWidgetState(val status: WidgetCertStatus, val daysRemaining: Long? = null) {
    companion object {
        fun fromSummary(summary: CertificateSummary?, now: Instant): FirmaWidgetState {
            if (summary == null || summary.validUntil < summary.validFrom) {
                return FirmaWidgetState(WidgetCertStatus.NO_CERTIFICATE)
            }
            return if (now < summary.validFrom) FirmaWidgetState(WidgetCertStatus.NOT_YET_VALID)
            else dated(summary, now)
        }

        private fun dated(summary: CertificateSummary, now: Instant): FirmaWidgetState {
            val radar = FnmtRenewalWindowPolicy.evaluate(summary.validUntil, now)
            return when (radar.status) {
                FnmtRenewalWindowStatus.HEALTHY -> FirmaWidgetState(WidgetCertStatus.ACTIVE, radar.daysRemaining)
                FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN ->
                    FirmaWidgetState(WidgetCertStatus.RENEWAL_WINDOW, radar.daysRemaining)
                FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED -> FirmaWidgetState(WidgetCertStatus.EXPIRED)
            }
        }
    }
}
