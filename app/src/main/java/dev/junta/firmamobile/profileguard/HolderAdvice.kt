package dev.junta.firmamobile.profileguard

import dev.junta.firmamobile.certhealth.PolicyHint
import dev.junta.firmamobile.signatureverify.CertificateClaims

/** A discrepancy warning only. Never manufactures Verification or a decision for ProfileGuard.check. */
internal enum class HolderAdvice { INVALID_INPUT, INDETERMINATE, DIFFERENT_KIND, DIFFERENT_HOLDER, SAME_FIELDS }

internal fun ProfileGuard.compareHolder(raw: String, claims: CertificateClaims, policy: PolicyHint): HolderAdvice {
    val company = raw.forProfile(ProfileKind.COMPANY)
    val person = raw.forProfile(ProfileKind.PERSONAL)
    val credential = when (policy) {
        PolicyHint.FNMT_PERSONAL, PolicyHint.DNIE_AUTHENTICATION, PolicyHint.DNIE_SIGNATURE -> ProfileKind.PERSONAL
        PolicyHint.FNMT_REPRESENTATIVE -> ProfileKind.COMPANY
        else -> null
    }
    val actual = if (credential == ProfileKind.COMPANY) claims.organizationNif else claims.personNif
    return when {
        company == null && person == null -> HolderAdvice.INVALID_INPUT
        credential == null -> HolderAdvice.INDETERMINATE
        (company != null) != (credential == ProfileKind.COMPANY) -> HolderAdvice.DIFFERENT_KIND
        actual == null -> HolderAdvice.INDETERMINATE
        actual != (company ?: person) -> HolderAdvice.DIFFERENT_HOLDER
        else -> HolderAdvice.SAME_FIELDS
    }
}
