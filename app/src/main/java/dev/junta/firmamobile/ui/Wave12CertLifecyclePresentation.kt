package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateExpirationWindow
import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.CertificateValidityStatus

/** Project the existing validity policy; never turn an inclusive notAfter into an expired certificate. */
internal sealed interface Wave12CertLifecyclePresentation {
    data object StartsLater : Wave12CertLifecyclePresentation
    data object Expired : Wave12CertLifecyclePresentation
    data object Today : Wave12CertLifecyclePresentation
    data class Countdown(val days: Int, val lastWeek: Boolean) : Wave12CertLifecyclePresentation
}

internal fun CertificateValidityPresentation.lifecycleNotice(): Wave12CertLifecyclePresentation? =
    when {
        status == CertificateValidityStatus.NOT_YET_VALID -> Wave12CertLifecyclePresentation.StartsLater
        warning == null -> null
        else -> when (warning.window) {
            CertificateExpirationWindow.EXPIRED -> Wave12CertLifecyclePresentation.Expired
            CertificateExpirationWindow.TODAY -> Wave12CertLifecyclePresentation.Today
            CertificateExpirationWindow.WITHIN_SEVEN_DAYS ->
                Wave12CertLifecyclePresentation.Countdown(warning.daysRemaining.toInt(), true)
            CertificateExpirationWindow.WITHIN_THIRTY_DAYS ->
                Wave12CertLifecyclePresentation.Countdown(warning.daysRemaining.toInt(), false)
        }
    }
