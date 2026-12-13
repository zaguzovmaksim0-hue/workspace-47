package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.security.GeneralSecurityException
import java.security.cert.X509Certificate
import java.time.Instant

/**
 * External trust boundary. Supply only an offline source that
 * authenticated the TL signature and its LOTL chain, checked freshness/territory and resolved
 * service scope for this exact certificate. An unsigned import is NOT a verified source.
 * Return null for unauthenticated data, an empty list for no match, all candidates if ambiguous.
 * See Implementing Decision (EU) 2025/2164 and ETSI TS 119 612 V2.4.1 §§5.5–5.6.
 */
internal fun interface VerifiedServiceSource {
    fun resolve(certificate: X509Certificate): List<ServiceHistory>?
}

/** Direct CA/QC or exact TSA/QTST identity only. One history per type and public key. */
internal class ServiceHistory(
    val coveredCertificate: X509Certificate,
    val identity: X509Certificate,
    val typeUri: String,
    periods: List<ServicePeriod>,
) {
    val periods: List<ServicePeriod> = if (periods.size <= MAX_PERIODS) periods.toList() else emptyList()

    private companion object {
        const val MAX_PERIODS = 512
    }
}

/**
 * Half-open interval clipped to the authenticated coverage horizon, never extrapolated.
 * Supply only qualifiers matching the certificate's criteria. Null means unprocessed scope
 * or restrictions; an empty set explicitly means processed with no applicable qualifiers.
 */
internal class ServicePeriod(
    val from: Instant,
    val untilExclusive: Instant,
    val statusUri: String,
    qualifiers: Set<String>?,
) {
    val qualifiers: Set<String>? = qualifiers?.takeIf { it.size <= MAX_QUALIFIERS }?.toSet()

    private companion object {
        const val MAX_QUALIFIERS = 32
    }
}

internal enum class ServiceStatus {
    UNVERIFIED, NOT_LISTED, IDENTITY_MISMATCH, TYPE_MISMATCH, INVALID_HISTORY, AMBIGUOUS,
    OUTSIDE_COVERAGE, UNKNOWN_STATUS, UNKNOWN_SCOPE, EXCLUDED, CONFLICT, WITHDRAWN, GRANTED,
}

internal enum class DeviceEvidence(val supported: Boolean) {
    UNKNOWN(false), EXCLUDED(false), CERTIFICATE(true), TRUST_LIST(true),
}

internal data class ServiceObservation(
    val status: ServiceStatus,
    val device: DeviceEvidence = DeviceEvidence.UNKNOWN,
)

internal class ServiceTimeline private constructor(
    private val claims: QcClaims,
    private val periods: List<ServicePeriod>,
    private val issue: ServiceStatus?,
) {
    fun observe(at: Instant): ServiceObservation {
        val period = periods.firstOrNull { at >= it.from && at < it.untilExclusive }
        return when {
            issue != null -> ServiceObservation(issue)
            period == null || at < EIDAS_START -> ServiceObservation(ServiceStatus.OUTSIDE_COVERAGE)
            period.statusUri == WITHDRAWN -> ServiceObservation(ServiceStatus.WITHDRAWN)
            period.statusUri != GRANTED -> ServiceObservation(ServiceStatus.UNKNOWN_STATUS)
            else -> evaluateScope(claims, period.qualifiers)
        }
    }

    companion object {
        const val CA = "http://uri.etsi.org/TrstSvc/Svctype/CA/QC"
        const val TSA = "http://uri.etsi.org/TrstSvc/Svctype/TSA/QTST"
        private const val STATUS = "http://uri.etsi.org/TrstSvc/TrustedList/Svcstatus/"
        private const val GRANTED = STATUS + "granted"
        private const val WITHDRAWN = STATUS + "withdrawn"
        private const val KEY_CERT_SIGN = 5
        private val EIDAS_START = Instant.parse("2016-06-30T22:00:00Z")

        fun bind(certificate: X509Certificate, claims: QcClaims, matches: List<ServiceHistory>?): ServiceTimeline {
            val history = matches?.singleOrNull()
            val issue = when {
                matches == null -> ServiceStatus.UNVERIFIED
                matches.isEmpty() -> ServiceStatus.NOT_LISTED
                history == null -> ServiceStatus.AMBIGUOUS
                else -> history.problem(certificate, claims.purpose)
            }
            return ServiceTimeline(claims, if (issue == null) history?.periods.orEmpty() else emptyList(), issue)
        }

        private fun ServiceHistory.problem(leaf: X509Certificate, purpose: Purpose): ServiceStatus? {
            val timestamp = purpose == Purpose.TIME_STAMP
            return when {
                typeUri != (if (timestamp) TSA else CA) -> ServiceStatus.TYPE_MISMATCH
                coveredCertificate != leaf -> ServiceStatus.IDENTITY_MISMATCH
                timestamp && identity != leaf -> ServiceStatus.IDENTITY_MISMATCH
                !timestamp && !issued(identity, leaf) -> ServiceStatus.IDENTITY_MISMATCH
                periods.isEmpty() -> ServiceStatus.INVALID_HISTORY
                periods.any { it.from >= it.untilExclusive } -> ServiceStatus.INVALID_HISTORY
                periods.sortedBy { it.from }.zipWithNext().any { (a, b) -> a.untilExclusive > b.from } ->
                    ServiceStatus.AMBIGUOUS
                else -> null
            }
        }

        fun issued(issuer: X509Certificate, leaf: X509Certificate): Boolean = try {
            val usage = issuer.keyUsage
            val canIssue = usage == null || usage.getOrNull(KEY_CERT_SIGN) == true
            val canSign = issuer.basicConstraints >= 0 && canIssue
            if (!canSign || issuer.subjectX500Principal != leaf.issuerX500Principal) {
                false
            } else {
                issuer.checkValidity(leaf.notBefore)
                leaf.verify(issuer.publicKey, BundledBouncyCastle.provider)
                true
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }
}
