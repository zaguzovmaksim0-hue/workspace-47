package dev.junta.firmamobile.certificate.radar

import java.security.cert.X509Certificate
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.security.auth.x500.X500Principal

/** Traffic-light summary for overall certificate health. */
enum class CertificateHealthTrafficLight {
    GREEN,
    AMBER,
    RED,
}

/** Recognized Spanish qualified trust service providers and public CAs. */
enum class RecognizedCertificateIssuer {
    FNMT_RCM,
    DNIE,
    ACCV,
    CAMERFIRMA,
    IZENPE,
    CATCERT,
    UNKNOWN,
}

/** Machine-readable actionable codes emitted by [CertificateHealthInspector]. */
enum class CertificateHealthActionCode {
    RENEW_ONLINE_FNMT_WINDOW,
    RENEW_URGENT_TAX_WINDOW_OVERLAP,
    CERTIFICATE_EXPIRED_OFFICE_VISIT,
    CERTIFICATE_NOT_YET_VALID,
    VALIDITY_PERIOD_MALFORMED,
    KEY_USAGE_NOT_FOR_SIGNING,
    KEY_USAGE_MISSING,
    UNRECOGNIZED_ISSUER,
    CLOCK_SKEW_DETECTED,
    CLOCK_SKEW_SUSPECTED,
}

/** Structured diagnostic item attached to a [CertificateHealthReport]. */
data class CertificateHealthFinding(
    val code: CertificateHealthActionCode,
    val severity: CertificateHealthTrafficLight,
    val detail: String,
)

/** Summary of X.509 KeyUsage bits relevant to electronic signatures. */
data class KeyUsageAssessment(
    val extensionPresent: Boolean,
    val digitalSignature: Boolean,
    val nonRepudiation: Boolean,
) {
    /** True when the certificate either allows digitalSignature/nonRepudiation or omits KeyUsage. */
    val canSign: Boolean
        get() = !extensionPresent || digitalSignature || nonRepudiation
}

/** Summary of device clock-skew verification. */
data class ClockSkewAssessment(
    val detected: Boolean,
    val suspected: Boolean,
    val skewSeconds: Long?,
) {
    val hasWarning: Boolean
        get() = detected || suspected
}

/** Complete structured traffic-light health report for an X.509 signing certificate. */
data class CertificateHealthReport(
    val trafficLight: CertificateHealthTrafficLight,
    val recognizedIssuer: RecognizedCertificateIssuer,
    val issuerDistinguishedName: String,
    val subjectDistinguishedName: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val renewalAssessment: FnmtRenewalAssessment,
    val keyUsage: KeyUsageAssessment,
    val clockSkew: ClockSkewAssessment,
    val findings: List<CertificateHealthFinding>,
    val renewalUrl: String?,
) {
    val actionCodes: Set<CertificateHealthActionCode>
        get() = findings.mapTo(linkedSetOf()) { it.code }
}

/**
 * Pure Kotlin X.509 certificate health inspector.
 *
 * Evaluates validity period, FNMT 60-day renewal radar, X.509 KeyUsage (`digitalSignature` and
 * `nonRepudiation`), Spanish QTSP issuer recognition, and device clock skew, producing a
 * structured traffic-light [CertificateHealthReport].
 */
object CertificateHealthInspector {
    private const val KEY_USAGE_DIGITAL_SIGNATURE_BIT = 0
    private const val KEY_USAGE_NON_REPUDIATION_BIT = 1

    val DEFAULT_MAX_CLOCK_SKEW: Duration = Duration.ofMinutes(5)
    val NOT_YET_VALID_SKEW_HORIZON: Duration = Duration.ofHours(24)
    val MIN_PLAUSIBLE_DEVICE_INSTANT: Instant = Instant.parse("2020-01-01T00:00:00Z")

    private val COMBINING_MARKS_REGEX = Regex("\\p{Mn}+")

    fun inspect(
        certificate: X509Certificate,
        now: Instant,
        zoneId: ZoneId = FnmtRenewalWindowPolicy.SPAIN_ZONE_ID,
        referenceTime: Instant? = null,
        maxAllowedClockSkew: Duration = DEFAULT_MAX_CLOCK_SKEW,
    ): CertificateHealthReport {
        val notBefore = certificate.notBefore.toInstant()
        val notAfter = certificate.notAfter.toInstant()
        val issuerDn = certificate.issuerX500Principal.getName(X500Principal.RFC2253)
        val subjectDn = certificate.subjectX500Principal.getName(X500Principal.RFC2253)

        val recognizedIssuer = recognizeIssuer(issuerDn)
        val renewalAssessment = FnmtRenewalWindowPolicy.evaluate(
            notAfter = notAfter,
            now = now,
            zoneId = zoneId,
        )
        val keyUsage = inspectKeyUsage(certificate.keyUsage)
        val clockSkew = inspectClockSkew(
            now = now,
            notBefore = notBefore,
            referenceTime = referenceTime,
            maxAllowedClockSkew = maxAllowedClockSkew,
        )

        val findings = mutableListOf<CertificateHealthFinding>()

        // 1. Validity period & FNMT renewal window checks
        if (notAfter.isBefore(notBefore)) {
            findings += CertificateHealthFinding(
                code = CertificateHealthActionCode.VALIDITY_PERIOD_MALFORMED,
                severity = CertificateHealthTrafficLight.RED,
                detail = "Certificate notAfter ($notAfter) precedes notBefore ($notBefore).",
            )
        } else {
            if (now.isBefore(notBefore)) {
                findings += CertificateHealthFinding(
                    code = CertificateHealthActionCode.CERTIFICATE_NOT_YET_VALID,
                    severity = CertificateHealthTrafficLight.RED,
                    detail = "Certificate is not valid until $notBefore.",
                )
            }
            when (renewalAssessment.status) {
                FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED -> {
                    findings += CertificateHealthFinding(
                        code = CertificateHealthActionCode.CERTIFICATE_EXPIRED_OFFICE_VISIT,
                        severity = CertificateHealthTrafficLight.RED,
                        detail = "Certificate expired (${renewalAssessment.daysRemaining} days remaining); online renewal closed.",
                    )
                }
                FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> {
                    findings += CertificateHealthFinding(
                        code = CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW,
                        severity = CertificateHealthTrafficLight.AMBER,
                        detail = "Certificate expires in ${renewalAssessment.daysRemaining} days; FNMT 60-day online renewal window is open.",
                    )
                }
                FnmtRenewalWindowStatus.HEALTHY -> Unit
            }

            if (renewalAssessment.overlapsTaxWindow &&
                renewalAssessment.status != FnmtRenewalWindowStatus.HEALTHY
            ) {
                findings += CertificateHealthFinding(
                    code = CertificateHealthActionCode.RENEW_URGENT_TAX_WINDOW_OVERLAP,
                    severity = CertificateHealthTrafficLight.AMBER,
                    detail = "Renewal period overlaps Spanish quarterly tax window(s): ${renewalAssessment.overlappingTaxWindows.joinToString()}.",
                )
            }
        }

        // 2. X.509 KeyUsage checks
        if (!keyUsage.extensionPresent) {
            findings += CertificateHealthFinding(
                code = CertificateHealthActionCode.KEY_USAGE_MISSING,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "X.509 KeyUsage extension is absent.",
            )
        } else if (!keyUsage.canSign) {
            findings += CertificateHealthFinding(
                code = CertificateHealthActionCode.KEY_USAGE_NOT_FOR_SIGNING,
                severity = CertificateHealthTrafficLight.RED,
                detail = "X.509 KeyUsage lacks both digitalSignature and nonRepudiation bits.",
            )
        }

        // 3. Issuer recognition
        if (recognizedIssuer == RecognizedCertificateIssuer.UNKNOWN) {
            findings += CertificateHealthFinding(
                code = CertificateHealthActionCode.UNRECOGNIZED_ISSUER,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "Issuer '$issuerDn' is not in the recognized Spanish QTSP list.",
            )
        }

        // 4. Clock-skew warnings
        if (clockSkew.detected) {
            findings += CertificateHealthFinding(
                code = CertificateHealthActionCode.CLOCK_SKEW_DETECTED,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "Device clock differs from reference time by ${clockSkew.skewSeconds} seconds.",
            )
        } else if (clockSkew.suspected) {
            findings += CertificateHealthFinding(
                code = CertificateHealthActionCode.CLOCK_SKEW_SUSPECTED,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "Device clock appears skewed relative to certificate validity or plausible date.",
            )
        }

        val trafficLight = when {
            findings.any { it.severity == CertificateHealthTrafficLight.RED } ->
                CertificateHealthTrafficLight.RED
            findings.any { it.severity == CertificateHealthTrafficLight.AMBER } ->
                CertificateHealthTrafficLight.AMBER
            else ->
                CertificateHealthTrafficLight.GREEN
        }

        val renewalUrl = if (
            recognizedIssuer == RecognizedCertificateIssuer.FNMT_RCM &&
            renewalAssessment.status != FnmtRenewalWindowStatus.HEALTHY
        ) {
            renewalAssessment.renewalUrl
        } else {
            null
        }

        return CertificateHealthReport(
            trafficLight = trafficLight,
            recognizedIssuer = recognizedIssuer,
            issuerDistinguishedName = issuerDn,
            subjectDistinguishedName = subjectDn,
            notBefore = notBefore,
            notAfter = notAfter,
            renewalAssessment = renewalAssessment,
            keyUsage = keyUsage,
            clockSkew = clockSkew,
            findings = findings,
            renewalUrl = renewalUrl,
        )
    }

    /** Recognizes major Spanish public/qualified issuers from an X.500 issuer distinguished name. */
    fun recognizeIssuer(issuerDistinguishedName: String): RecognizedCertificateIssuer {
        val normalized = normalizeForMatching(issuerDistinguishedName)
        return when {
            normalized.contains("FNMT") ||
                normalized.contains("FABRICA NACIONAL DE MONEDA Y TIMBRE") ||
                normalized.contains("CERES") -> RecognizedCertificateIssuer.FNMT_RCM

            normalized.contains("DNIE") ||
                normalized.contains("DIRECCION GENERAL DE LA POLICIA") ||
                normalized.contains("POLICIA NACIONAL") -> RecognizedCertificateIssuer.DNIE

            normalized.contains("ACCV") ||
                normalized.contains("AGENCIA DE TECNOLOGIA Y CERTIFICACION ELECTRONICA") ->
                RecognizedCertificateIssuer.ACCV

            normalized.contains("CAMERFIRMA") -> RecognizedCertificateIssuer.CAMERFIRMA

            normalized.contains("IZENPE") -> RecognizedCertificateIssuer.IZENPE

            normalized.contains("CATCERT") ||
                normalized.contains("CONSORCI AOC") ||
                normalized.contains("AGENCIA CATALANA DE CERTIFICACIO") ||
                normalized.contains("IDCAT") -> RecognizedCertificateIssuer.CATCERT

            else -> RecognizedCertificateIssuer.UNKNOWN
        }
    }

    fun inspectKeyUsage(keyUsageBits: BooleanArray?): KeyUsageAssessment {
        if (keyUsageBits == null) {
            return KeyUsageAssessment(
                extensionPresent = false,
                digitalSignature = false,
                nonRepudiation = false,
            )
        }
        return KeyUsageAssessment(
            extensionPresent = true,
            digitalSignature = keyUsageBits.getOrElse(KEY_USAGE_DIGITAL_SIGNATURE_BIT) { false },
            nonRepudiation = keyUsageBits.getOrElse(KEY_USAGE_NON_REPUDIATION_BIT) { false },
        )
    }

    private fun inspectClockSkew(
        now: Instant,
        notBefore: Instant,
        referenceTime: Instant?,
        maxAllowedClockSkew: Duration,
    ): ClockSkewAssessment {
        if (referenceTime != null) {
            val delta = Duration.between(referenceTime, now)
            val absDelta = delta.abs()
            val detected = absDelta > maxAllowedClockSkew
            return ClockSkewAssessment(
                detected = detected,
                suspected = false,
                skewSeconds = delta.seconds,
            )
        }

        val notBeforeDelta = Duration.between(now, notBefore)
        val suspectedFromNotBefore = now.isBefore(notBefore) && notBeforeDelta <= NOT_YET_VALID_SKEW_HORIZON
        val suspectedFromImplausibleDate = now.isBefore(MIN_PLAUSIBLE_DEVICE_INSTANT)
        return ClockSkewAssessment(
            detected = false,
            suspected = suspectedFromNotBefore || suspectedFromImplausibleDate,
            skewSeconds = if (suspectedFromNotBefore) -notBeforeDelta.seconds else null,
        )
    }

    private fun normalizeForMatching(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
        return COMBINING_MARKS_REGEX.replace(decomposed, "").uppercase(Locale.ROOT)
    }
}
