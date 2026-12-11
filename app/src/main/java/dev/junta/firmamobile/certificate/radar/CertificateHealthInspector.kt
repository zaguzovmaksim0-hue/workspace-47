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
    private const val DEFAULT_MAX_CLOCK_SKEW_MINUTES = 5L
    private const val NOT_YET_VALID_SKEW_HORIZON_HOURS = 24L

    val DEFAULT_MAX_CLOCK_SKEW: Duration = Duration.ofMinutes(DEFAULT_MAX_CLOCK_SKEW_MINUTES)
    val NOT_YET_VALID_SKEW_HORIZON: Duration = Duration.ofHours(NOT_YET_VALID_SKEW_HORIZON_HOURS)
    val MIN_PLAUSIBLE_DEVICE_INSTANT: Instant = Instant.parse("2020-01-01T00:00:00Z")

    private val COMBINING_MARKS_REGEX = Regex("\\p{Mn}+")
    private val ISSUER_KEYWORDS: List<Pair<RecognizedCertificateIssuer, List<String>>> = listOf(
        RecognizedCertificateIssuer.FNMT_RCM to listOf(
            "FNMT",
            "FABRICA NACIONAL DE MONEDA Y TIMBRE",
            "CERES",
        ),
        RecognizedCertificateIssuer.DNIE to listOf(
            "DNIE",
            "DIRECCION GENERAL DE LA POLICIA",
            "POLICIA NACIONAL",
        ),
        RecognizedCertificateIssuer.ACCV to listOf(
            "ACCV",
            "AGENCIA DE TECNOLOGIA Y CERTIFICACION ELECTRONICA",
        ),
        RecognizedCertificateIssuer.CAMERFIRMA to listOf("CAMERFIRMA"),
        RecognizedCertificateIssuer.IZENPE to listOf("IZENPE"),
        RecognizedCertificateIssuer.CATCERT to listOf(
            "CATCERT",
            "CONSORCI AOC",
            "AGENCIA CATALANA DE CERTIFICACIO",
            "IDCAT",
        ),
    )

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
        val renewalAssessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = zoneId)
        val keyUsage = inspectKeyUsage(certificate.keyUsage)
        val clockSkew = inspectClockSkew(now, notBefore, referenceTime, maxAllowedClockSkew)

        val findings = buildList {
            addAll(collectValidityFindings(now, notBefore, notAfter, renewalAssessment))
            addAll(collectKeyUsageFindings(keyUsage))
            if (recognizedIssuer == RecognizedCertificateIssuer.UNKNOWN) {
                add(
                    CertificateHealthFinding(
                        code = CertificateHealthActionCode.UNRECOGNIZED_ISSUER,
                        severity = CertificateHealthTrafficLight.AMBER,
                        detail = "Issuer '$issuerDn' is not in the recognized Spanish QTSP list.",
                    ),
                )
            }
            addAll(collectClockSkewFindings(clockSkew))
        }

        val trafficLight = when {
            findings.any { it.severity == CertificateHealthTrafficLight.RED } -> CertificateHealthTrafficLight.RED
            findings.any { it.severity == CertificateHealthTrafficLight.AMBER } -> CertificateHealthTrafficLight.AMBER
            else -> CertificateHealthTrafficLight.GREEN
        }
        val renewalUrl = renewalAssessment.renewalUrl.takeIf {
            recognizedIssuer == RecognizedCertificateIssuer.FNMT_RCM &&
                renewalAssessment.status != FnmtRenewalWindowStatus.HEALTHY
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
        return ISSUER_KEYWORDS
            .firstOrNull { (_, keywords) -> keywords.any(normalized::contains) }
            ?.first
            ?: RecognizedCertificateIssuer.UNKNOWN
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

private fun collectValidityFindings(
    now: Instant,
    notBefore: Instant,
    notAfter: Instant,
    renewalAssessment: FnmtRenewalAssessment,
): List<CertificateHealthFinding> = buildList {
    if (notAfter.isBefore(notBefore)) {
        add(
            CertificateHealthFinding(
                code = CertificateHealthActionCode.VALIDITY_PERIOD_MALFORMED,
                severity = CertificateHealthTrafficLight.RED,
                detail = "Certificate notAfter ($notAfter) precedes notBefore ($notBefore).",
            ),
        )
    } else {
        if (now.isBefore(notBefore)) {
            add(
                CertificateHealthFinding(
                    code = CertificateHealthActionCode.CERTIFICATE_NOT_YET_VALID,
                    severity = CertificateHealthTrafficLight.RED,
                    detail = "Certificate is not valid until $notBefore.",
                ),
            )
        }
        when (renewalAssessment.status) {
            FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED -> add(
                CertificateHealthFinding(
                    code = CertificateHealthActionCode.CERTIFICATE_EXPIRED_OFFICE_VISIT,
                    severity = CertificateHealthTrafficLight.RED,
                    detail = "Certificate expired (${renewalAssessment.daysRemaining} days remaining); " +
                        "online renewal closed.",
                ),
            )
            FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> add(
                CertificateHealthFinding(
                    code = CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW,
                    severity = CertificateHealthTrafficLight.AMBER,
                    detail = "Certificate expires in ${renewalAssessment.daysRemaining} days; " +
                        "FNMT 60-day online renewal window is open.",
                ),
            )
            FnmtRenewalWindowStatus.HEALTHY -> Unit
        }
        if (renewalAssessment.overlapsTaxWindow &&
            renewalAssessment.status != FnmtRenewalWindowStatus.HEALTHY
        ) {
            val windows = renewalAssessment.overlappingTaxWindows.joinToString()
            add(
                CertificateHealthFinding(
                    code = CertificateHealthActionCode.RENEW_URGENT_TAX_WINDOW_OVERLAP,
                    severity = CertificateHealthTrafficLight.AMBER,
                    detail = "Renewal period overlaps Spanish quarterly tax window(s): $windows.",
                ),
            )
        }
    }
}

private fun collectKeyUsageFindings(keyUsage: KeyUsageAssessment): List<CertificateHealthFinding> =
    when {
        !keyUsage.extensionPresent -> listOf(
            CertificateHealthFinding(
                code = CertificateHealthActionCode.KEY_USAGE_MISSING,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "X.509 KeyUsage extension is absent.",
            ),
        )
        !keyUsage.canSign -> listOf(
            CertificateHealthFinding(
                code = CertificateHealthActionCode.KEY_USAGE_NOT_FOR_SIGNING,
                severity = CertificateHealthTrafficLight.RED,
                detail = "X.509 KeyUsage lacks both digitalSignature and nonRepudiation bits.",
            ),
        )
        else -> emptyList()
    }

private fun collectClockSkewFindings(clockSkew: ClockSkewAssessment): List<CertificateHealthFinding> =
    when {
        clockSkew.detected -> listOf(
            CertificateHealthFinding(
                code = CertificateHealthActionCode.CLOCK_SKEW_DETECTED,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "Device clock differs from reference time by ${clockSkew.skewSeconds} seconds.",
            ),
        )
        clockSkew.suspected -> listOf(
            CertificateHealthFinding(
                code = CertificateHealthActionCode.CLOCK_SKEW_SUSPECTED,
                severity = CertificateHealthTrafficLight.AMBER,
                detail = "Device clock appears skewed relative to certificate validity or plausible date.",
            ),
        )
        else -> emptyList()
    }
