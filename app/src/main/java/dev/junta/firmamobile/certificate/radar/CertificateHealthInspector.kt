package dev.junta.firmamobile.certificate.radar

import java.security.cert.X509Certificate
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.security.auth.x500.X500Principal

/**
 * Traffic-light summary for local X.509 metadata health advisory.
 *
 * [GREEN] means only that local metadata checks (validity period, KeyUsage, heuristic issuer
 * name recognition, and clock skew) passed. Cryptographic trust chain (PKIX) and revocation
 * (OCSP/CRL) status are [CryptographicVerificationStatus.NOT_CHECKED_LOCALLY] and are never
 * implied by [GREEN].
 */
enum class CertificateHealthTrafficLight {
    GREEN,
    AMBER,
    RED,
}

/**
 * Explicit verification state for cryptographic checks excluded from local metadata inspection.
 */
enum class CryptographicVerificationStatus {
    /** Not evaluated locally; callers must not treat local GREEN health as PKIX-trusted or unrevoked. */
    NOT_CHECKED_LOCALLY,
}

/**
 * Explicit record of cryptographic checks NOT performed by [CertificateHealthInspector].
 */
data class LocalVerificationScope(
    val trustChainStatus: CryptographicVerificationStatus =
        CryptographicVerificationStatus.NOT_CHECKED_LOCALLY,
    val revocationStatus: CryptographicVerificationStatus =
        CryptographicVerificationStatus.NOT_CHECKED_LOCALLY,
    val advisoryOnly: Boolean = true,
) {
    /** Always `false`: local inspection never performs PKIX chain or OCSP/CRL verification. */
    val isCryptographicallyVerified: Boolean
        get() = false
}

/** Heuristically recognized Spanish qualified trust service providers and public CAs by DN name. */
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
    CERTIFICATE_EXPIRING_SOON,
    RENEW_URGENT_TAX_WINDOW_OVERLAP,
    CERTIFICATE_EXPIRED,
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

/**
 * Structured local health advisory report for an X.509 signing certificate.
 *
 * Local health is advisory only: [verificationScope] explicitly records that trust chain (PKIX)
 * and revocation (OCSP/CRL) are [CryptographicVerificationStatus.NOT_CHECKED_LOCALLY].
 * [renewalAssessment] and [renewalUrl] are populated only for applicable FNMT citizen profiles.
 */
data class CertificateHealthReport(
    val trafficLight: CertificateHealthTrafficLight,
    val recognizedIssuer: RecognizedCertificateIssuer,
    val issuerDistinguishedName: String,
    val subjectDistinguishedName: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val isExpired: Boolean,
    val daysRemaining: Long,
    val renewalAssessment: FnmtRenewalAssessment?,
    val keyUsage: KeyUsageAssessment,
    val clockSkew: ClockSkewAssessment,
    val verificationScope: LocalVerificationScope = LocalVerificationScope(),
    val findings: List<CertificateHealthFinding>,
    val renewalUrl: String?,
) {
    val actionCodes: Set<CertificateHealthActionCode>
        get() = findings.mapTo(linkedSetOf()) { it.code }
}

/**
 * Pure Kotlin X.509 local certificate health inspector.
 *
 * Evaluates local X.509 metadata only: exact `Instant` validity period, calendar-day FNMT 60-day
 * renewal advisory (only for applicable FNMT citizen profiles), X.509 KeyUsage (`digitalSignature`
 * and `nonRepudiation`), heuristic Spanish QTSP issuer name recognition, and device clock skew.
 * Does NOT perform PKIX trust chain validation or OCSP/CRL revocation checks.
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
    private val FNMT_CITIZEN_PROFILE_KEYWORDS: List<String> = listOf(
        "AC FNMT USUARIOS",
        "FNMT CLASE 2",
        "PERSONA FISICA",
    )
    private val FNMT_EXCLUDED_PROFILE_KEYWORDS: List<String> = listOf(
        "REPRESENTACION",
        "REPRESENTANTE",
        "PERSONA JURIDICA",
        "PERSONALIDAD JURIDICA",
        "ADMINISTRACION PUBLICA",
        "SECTOR PUBLICO",
        "COMPONENTE",
        "SELLO",
    )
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
        val isMalformed = notAfter.isBefore(notBefore)
        val isNotYetValid = !isMalformed && now.isBefore(notBefore)
        val isExpired = !isMalformed && now.isAfter(notAfter)
        val daysRemaining = FnmtRenewalWindowPolicy.daysRemaining(notAfter = notAfter, now = now, zoneId = zoneId)
        val eligibleForFnmt = isApplicableFnmtCitizenProfile(
            recognizedIssuer = recognizedIssuer,
            issuerDistinguishedName = issuerDn,
            subjectDistinguishedName = subjectDn,
        ) && !isMalformed && !isNotYetValid
        val renewalAssessment = if (eligibleForFnmt) FnmtRenewalWindowPolicy.evaluate(notAfter, now, zoneId) else null
        val keyUsage = inspectKeyUsage(certificate.keyUsage)
        val clockSkew = inspectClockSkew(now, notBefore, referenceTime, maxAllowedClockSkew)
        val findings = buildList {
            addAll(collectValidityFindings(now, notBefore, notAfter, zoneId, renewalAssessment))
            addAll(collectKeyUsageFindings(keyUsage))
            if (recognizedIssuer == RecognizedCertificateIssuer.UNKNOWN) {
                val msg = "Issuer '$issuerDn' did not match the heuristic Spanish QTSP name list " +
                    "(name-based advisory, not a cryptographic trust check)."
                val code = CertificateHealthActionCode.UNRECOGNIZED_ISSUER
                add(CertificateHealthFinding(code, CertificateHealthTrafficLight.AMBER, msg))
            }
            addAll(collectClockSkewFindings(clockSkew))
        }
        val trafficLight = when {
            findings.any { it.severity == CertificateHealthTrafficLight.RED } -> CertificateHealthTrafficLight.RED
            findings.any { it.severity == CertificateHealthTrafficLight.AMBER } -> CertificateHealthTrafficLight.AMBER
            else -> CertificateHealthTrafficLight.GREEN
        }
        return CertificateHealthReport(
            trafficLight = trafficLight,
            recognizedIssuer = recognizedIssuer,
            issuerDistinguishedName = issuerDn,
            subjectDistinguishedName = subjectDn,
            notBefore = notBefore,
            notAfter = notAfter,
            isExpired = isExpired,
            daysRemaining = daysRemaining,
            renewalAssessment = renewalAssessment,
            keyUsage = keyUsage,
            clockSkew = clockSkew,
            verificationScope = LocalVerificationScope(),
            findings = findings,
            renewalUrl = renewalAssessment?.renewalUrl?.takeIf { !isExpired && !isNotYetValid },
        )
    }

    /**
     * Heuristically recognizes major Spanish public/qualified issuers from an X.500 issuer
     * distinguished name. String matching is advisory only and does NOT verify cryptographic
     * PKIX trust or revocation status.
     */
    fun recognizeIssuer(issuerDistinguishedName: String): RecognizedCertificateIssuer {
        val normalized = normalizeForMatching(issuerDistinguishedName)
        return ISSUER_KEYWORDS
            .firstOrNull { (_, keywords) -> keywords.any(normalized::contains) }
            ?.first
            ?: RecognizedCertificateIssuer.UNKNOWN
    }

    /**
     * Heuristic predicate returning `true` only when [recognizedIssuer] is
     * [RecognizedCertificateIssuer.FNMT_RCM] and [issuerDistinguishedName] (cross-checked
     * against [subjectDistinguishedName]) matches an applicable FNMT citizen (`persona física`)
     * profile while excluding representative, legal-entity, public-sector, component, and seal
     * profiles.
     *
     * Name matching is advisory only and does NOT verify cryptographic PKIX trust.
     */
    fun isApplicableFnmtCitizenProfile(
        recognizedIssuer: RecognizedCertificateIssuer,
        issuerDistinguishedName: String,
        subjectDistinguishedName: String = "",
    ): Boolean {
        if (recognizedIssuer != RecognizedCertificateIssuer.FNMT_RCM) {
            return false
        }
        val normalizedIssuer = normalizeForMatching(issuerDistinguishedName)
        val normalizedSubject = normalizeForMatching(subjectDistinguishedName)
        val combined = "$normalizedIssuer $normalizedSubject"
        val matchesCitizen = FNMT_CITIZEN_PROFILE_KEYWORDS.any(normalizedIssuer::contains)
        val matchesExcluded = FNMT_EXCLUDED_PROFILE_KEYWORDS.any(combined::contains)
        return matchesCitizen && !matchesExcluded
    }

    /** Backward-compatible alias for [isApplicableFnmtCitizenProfile]. */
    fun isApplicableFnmtProfile(
        recognizedIssuer: RecognizedCertificateIssuer,
        issuerDistinguishedName: String,
    ): Boolean = isApplicableFnmtCitizenProfile(
        recognizedIssuer = recognizedIssuer,
        issuerDistinguishedName = issuerDistinguishedName,
    )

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
    zoneId: ZoneId,
    fnmtRenewal: FnmtRenewalAssessment?,
): List<CertificateHealthFinding> = when {
    notAfter.isBefore(notBefore) -> listOf(
        CertificateHealthFinding(
            code = CertificateHealthActionCode.VALIDITY_PERIOD_MALFORMED,
            severity = CertificateHealthTrafficLight.RED,
            detail = "Certificate notAfter ($notAfter) precedes notBefore ($notBefore).",
        ),
    )
    now.isBefore(notBefore) -> listOf(
        CertificateHealthFinding(
            code = CertificateHealthActionCode.CERTIFICATE_NOT_YET_VALID,
            severity = CertificateHealthTrafficLight.RED,
            detail = "Certificate is not valid until $notBefore.",
        ),
    )
    else -> collectExpiryFindings(now, notAfter, zoneId, fnmtRenewal)
}

private fun collectExpiryFindings(
    now: Instant,
    notAfter: Instant,
    zoneId: ZoneId,
    fnmtRenewal: FnmtRenewalAssessment?,
): List<CertificateHealthFinding> = buildList {
    val assessment = fnmtRenewal ?: FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = zoneId)
    val isFnmtCitizen = fnmtRenewal != null
    when {
        assessment.isExpired -> {
            val detail = if (isFnmtCitizen) {
                "Certificate expired (${assessment.daysRemaining} calendar days); FNMT Persona Física " +
                    "online renewal is closed. Re-issuance depends on FNMT rules (video-ID, DNIe, or " +
                    "accreditation office; heuristic name match, not cryptographic trust)."
            } else {
                "Certificate expired (${assessment.daysRemaining} calendar days); check re-issuance rules " +
                    "with your issuing authority (heuristic issuer match, not cryptographic trust)."
            }
            add(
                CertificateHealthFinding(
                    CertificateHealthActionCode.CERTIFICATE_EXPIRED,
                    CertificateHealthTrafficLight.RED,
                    detail,
                ),
            )
        }
        assessment.status == FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> {
            val code = if (isFnmtCitizen) {
                CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW
            } else {
                CertificateHealthActionCode.CERTIFICATE_EXPIRING_SOON
            }
            val detail = if (isFnmtCitizen) {
                "Certificate expires in ${assessment.daysRemaining} calendar day(s); within FNMT " +
                    "Persona Física 60-day advisory window (heuristic name match, not cryptographic " +
                    "trust; online renewal eligibility depends on FNMT rules)."
            } else {
                "Certificate expires in ${assessment.daysRemaining} calendar day(s); check renewal rules " +
                    "with your issuing authority (heuristic issuer match, not cryptographic trust)."
            }
            add(CertificateHealthFinding(code, CertificateHealthTrafficLight.AMBER, detail))
        }
    }
    if (assessment.overlapsTaxWindow && assessment.status != FnmtRenewalWindowStatus.HEALTHY) {
        val windows = assessment.overlappingTaxWindows.joinToString()
        val detail = "Expiry/renewal period overlaps approximate seasonal AEAT tax campaign indicator(s): " +
            "$windows (not official statutory deadlines; dates vary by form, weekends/holidays, and domiciliation)."
        add(
            CertificateHealthFinding(
                CertificateHealthActionCode.RENEW_URGENT_TAX_WINDOW_OVERLAP,
                CertificateHealthTrafficLight.AMBER,
                detail,
            ),
        )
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
