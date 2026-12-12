package dev.junta.firmamobile.certhealth

import java.time.Instant
import java.time.temporal.ChronoUnit

internal enum class PolicyHint {
    FNMT_PERSONAL, FNMT_REPRESENTATIVE, DNIE_SIGNATURE, DNIE_AUTHENTICATION,
    ABSENT, UNRECOGNIZED, UNREADABLE, CONFLICTING,
}

/** Guidance only. Static destinations, never an action, certificate-supplied URL or eligibility decision. */
internal data class RenewalGuide(val steps: List<RenewalStep>, val source: OfficialGuide?)

internal enum class OfficialGuide(val url: String) {
    CITIZEN_RENEWAL("https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar"),
    CITIZEN_APPLICATION("https://www.sede.fnmt.gob.es/certificados/persona-fisica"),
    REPRESENTATION("https://www.sede.fnmt.gob.es/certificados/certificado-de-representante"),
    DNIE("https://www.dnielectronico.es/PortalDNIe/PRF1_Cons02.action?pag=REF_1028"),
}

internal enum class RenewalStep {
    CONFIRM_ISSUER_AND_PROFILE,
    CHECK_DEVICE_TIME_AND_VALIDITY,
    REVIEW_IN_FINAL_60_DAYS,
    CHECK_REVOCATION_AND_IDENTIFICATION_REQUIREMENTS,
    PREPARE_FNMT_SOFTWARE,
    REQUEST_WITH_CURRENT_CERTIFICATE_IF_ELIGIBLE,
    DOWNLOAD_INSTALL_AND_BACK_UP,
    APPLY_FOR_NEW_CERTIFICATE,
    VERIFY_REPRESENTATION_TYPE_AND_AUTHORITY,
    FOLLOW_REQUIREMENTS_FOR_THAT_TYPE,
    DNIE_CARD_KEY_CANNOT_BE_EXPORTED_TO_PFX,
    BRING_CARD_TO_ISSUING_OFFICE,
    RENEW_AT_DNIE_UPDATE_POINT,
}

internal fun guide(hint: PolicyHint, period: CertificatePeriod, at: Instant): RenewalGuide {
    val confirm = RenewalStep.CONFIRM_ISSUER_AND_PROFILE
    return when (hint) {
        PolicyHint.FNMT_PERSONAL -> citizenGuide(period, at)
        PolicyHint.FNMT_REPRESENTATIVE -> RenewalGuide(
            listOf(
                confirm, RenewalStep.VERIFY_REPRESENTATION_TYPE_AND_AUTHORITY,
                RenewalStep.FOLLOW_REQUIREMENTS_FOR_THAT_TYPE,
            ),
            OfficialGuide.REPRESENTATION,
        )
        PolicyHint.DNIE_SIGNATURE, PolicyHint.DNIE_AUTHENTICATION -> RenewalGuide(
            listOf(
                RenewalStep.DNIE_CARD_KEY_CANNOT_BE_EXPORTED_TO_PFX, confirm,
                RenewalStep.BRING_CARD_TO_ISSUING_OFFICE, RenewalStep.RENEW_AT_DNIE_UPDATE_POINT,
            ),
            OfficialGuide.DNIE,
        )
        else -> RenewalGuide(listOf(confirm), null)
    }
}

private fun citizenGuide(period: CertificatePeriod, at: Instant): RenewalGuide {
    val confirm = RenewalStep.CONFIRM_ISSUER_AND_PROFILE
    val renewal = OfficialGuide.CITIZEN_RENEWAL
    return when {
        period.status == TimeStatus.EXPIRED -> RenewalGuide(
            listOf(confirm, RenewalStep.APPLY_FOR_NEW_CERTIFICATE), OfficialGuide.CITIZEN_APPLICATION,
        )
        period.status != TimeStatus.CURRENT -> RenewalGuide(
            listOf(RenewalStep.CHECK_DEVICE_TIME_AND_VALIDITY, confirm), null,
        )
        at < period.notAfter.minus(REVIEW_DAYS, ChronoUnit.DAYS) ->
            RenewalGuide(listOf(confirm, RenewalStep.REVIEW_IN_FINAL_60_DAYS), renewal)
        else -> RenewalGuide(
            listOf(
                confirm,
                RenewalStep.CHECK_REVOCATION_AND_IDENTIFICATION_REQUIREMENTS,
                RenewalStep.PREPARE_FNMT_SOFTWARE,
                RenewalStep.REQUEST_WITH_CURRENT_CERTIFICATE_IF_ELIGIBLE,
                RenewalStep.DOWNLOAD_INSTALL_AND_BACK_UP,
            ),
            renewal,
        )
    }
}

private const val REVIEW_DAYS = 60L
