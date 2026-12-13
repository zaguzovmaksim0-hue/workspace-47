package dev.junta.firmamobile.certificate.radar

import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certhealth.EndCertificate
import dev.junta.firmamobile.certhealth.PolicyHint
import dev.junta.firmamobile.certhealth.inspectCertificates
import dev.junta.firmamobile.profileguard.HolderAdvice
import dev.junta.firmamobile.profileguard.ProfileGuard
import dev.junta.firmamobile.profileguard.compareHolder
import dev.junta.firmamobile.signatureverify.SubjectClaims
import java.time.Instant
import org.bouncycastle.asn1.x500.X500Name

internal enum class RenewalNotice { INVALID, FUTURE, EXPIRED, FNMT_SOON, SOON, CURRENT }

internal data class CertificateRenewalRadarModel(
    val assessment: FnmtRenewalAssessment,
    val notice: RenewalNotice,
)

/** A known policy is a hint, never proof of trust, non-revocation or renewal eligibility. */
internal fun evaluateCertificateRenewalRadar(
    summary: CertificateSummary,
    now: Instant,
    hint: PolicyHint? = null,
): CertificateRenewalRadarModel {
    val assessment = FnmtRenewalWindowPolicy.evaluate(summary.validUntil, now)
    val notice = when {
        summary.validUntil < summary.validFrom -> RenewalNotice.INVALID
        now < summary.validFrom -> RenewalNotice.FUTURE
        assessment.isExpired -> RenewalNotice.EXPIRED
        !assessment.isOnlineRenewalAvailable -> RenewalNotice.CURRENT
        hint == PolicyHint.FNMT_PERSONAL -> RenewalNotice.FNMT_SOON
        else -> RenewalNotice.SOON
    }
    return CertificateRenewalRadarModel(assessment, notice)
}

internal enum class HolderNotice { INVALID, UNKNOWN, KIND, HOLDER, ALIKE }
internal data class HealthReading(
    val details: EndCertificate,
    val holder: HolderNotice?,
)

private fun HolderAdvice.notice(): HolderNotice = when (this) {
    HolderAdvice.INVALID_INPUT -> HolderNotice.INVALID
    HolderAdvice.INDETERMINATE -> HolderNotice.UNKNOWN
    HolderAdvice.DIFFERENT_KIND -> HolderNotice.KIND
    HolderAdvice.DIFFERENT_HOLDER -> HolderNotice.HOLDER
    HolderAdvice.SAME_FIELDS -> HolderNotice.ALIKE
}

/** No signing operation. Only public certificate fields survive the active-identity lookup, never a raw name or ID. */
internal class HealthReader(
    private val session: CertificateSession,
    private val summary: CertificateSummary,
    private val generation: Long = session.currentGeneration(),
) {
    fun watch(onRevoked: () -> Unit): AutoCloseable = session.observeGeneration(generation, onRevoked)

    fun isCurrent(): Boolean = generation == session.currentGeneration()

    fun inspect(now: Instant, expectedHolder: String?): HealthReading? {
        val leaf = session.identityForSigning()?.takeIf {
            it.summary == summary && it.certificate.basicConstraints < 0 && isCurrent()
        }
        val visible = leaf?.let { (listOf(it.certificate) + it.chain).distinct() }.orEmpty()
        val end = inspectCertificates(visible, now).singleOrNull() ?: return null
        val warning = expectedHolder?.let {
            val claims = SubjectClaims.read(X500Name.getInstance(visible.first().subjectX500Principal.encoded))
            ProfileGuard.compareHolder(it, claims, end.policy).notice()
        }
        return HealthReading(end, warning).takeIf { isCurrent() }
    }
}
