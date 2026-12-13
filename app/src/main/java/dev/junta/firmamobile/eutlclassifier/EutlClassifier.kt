package dev.junta.firmamobile.eutlclassifier

import java.security.cert.CertificateParsingException
import java.security.cert.X509Certificate
import java.time.Instant
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId

private val legacyEkus = setOf(KeyPurposeId.id_kp_clientAuth.id, KeyPurposeId.id_kp_emailProtection.id)

/**
 * Evidence at an externally supplied instant. Even the strongest profile is only a candidate:
 * this does not authenticate that instant, validate a document/token, establish AdES, build a
 * PKIX path, check revocation, or certify the legal effects of a signature, seal or time stamp.
 * See eIDAS (EU) 910/2014, Arts. 3, 22, 26, 32, 36, 40 and 42.
 */
internal enum class Profile {
    UNDETERMINED, SIGNATURE_QC_ONLY, SEAL_QC_ONLY, QES_CANDIDATE, QSEAL_CANDIDATE, QTSA_CANDIDATE,
}

internal data class EutlAssessment(
    val claims: QcClaims,
    val inValidityWindow: Boolean,
    val atSigning: ServiceObservation,
    /** NotBefore is a conservative second checkpoint, not proof of the actual issuance time. */
    val atValidityStart: ServiceObservation?,
) {
    val profile: Profile
        get() = when {
            !inValidityWindow || claims.issue != null -> Profile.UNDETERMINED
            atSigning.status != ServiceStatus.GRANTED -> Profile.UNDETERMINED
            claims.purpose == Purpose.TIME_STAMP -> Profile.QTSA_CANDIDATE
            !claims.compliant || atValidityStart?.status != ServiceStatus.GRANTED -> Profile.UNDETERMINED
            else -> signingProfile(atSigning.device.supported && atValidityStart.device.supported)
        }

    private fun signingProfile(device: Boolean): Profile = when (claims.purpose) {
        Purpose.SIGNATURE -> if (device) Profile.QES_CANDIDATE else Profile.SIGNATURE_QC_ONLY
        Purpose.SEAL -> if (device) Profile.QSEAL_CANDIDATE else Profile.SEAL_QC_ONLY
        else -> Profile.UNDETERMINED
    }
}

/** With no authenticated source, certificate declarations remain visible but untrusted. */
internal class EutlClassifier(private val source: VerifiedServiceSource = VerifiedServiceSource { null }) {
    fun classify(certificate: X509Certificate, at: Instant): EutlAssessment {
        val claims = readClaims(certificate)
        val first = certificate.notBefore.toInstant()
        val last = certificate.notAfter.toInstant()
        val service = ServiceTimeline.bind(certificate, claims, source.resolve(certificate))
        return EutlAssessment(
            claims,
            at in first..last,
            service.observe(at),
            if (claims.purpose == Purpose.TIME_STAMP) null else service.observe(first),
        )
    }

    private fun readClaims(certificate: X509Certificate): QcClaims = try {
        val extension = Extension.qCStatements.id
        val critical = certificate.criticalExtensionOIDs.orEmpty()
        val qc = QcStatementReader.read(certificate.getExtensionValue(extension))
        val usage = certificate.keyUsage
        val extended = certificate.extendedKeyUsage
        when {
            extension in critical -> QcClaims(issue = QcIssue.CRITICAL_STATEMENT)
            qc.issue != null -> qc
            certificate.basicConstraints >= 0 || !usage.canSign() -> qc.copy(issue = QcIssue.INCOMPATIBLE_USAGE)
            certificate.hasUnsupportedCriticalExtension() -> qc.copy(issue = QcIssue.INCOMPATIBLE_USAGE)
            extended == null -> qc
            KeyPurposeId.id_kp_timeStamping.id in extended ->
                timestampClaims(qc, extended.size, Extension.extendedKeyUsage.id in critical)
            KeyPurposeId.id_kp_documentSigning.id in extended -> qc
            qc.legacyProfile(extended, usage) -> qc.copy(restrictedEku = true)
            else -> qc.copy(issue = QcIssue.INCOMPATIBLE_USAGE)
        }
    } catch (_: CertificateParsingException) {
        QcClaims(issue = QcIssue.MALFORMED)
    }

    // Evaluate the qualified-certificate profile only. Legacy EKUs are NOT permission to sign
    // arbitrary documents (RFC 5280 §4.2.1.12). Never let client authentication alone suffice.
    private fun QcClaims.legacyProfile(extended: List<String>, usage: BooleanArray?): Boolean {
        val commitment = usage?.getOrNull(1) == true && purpose in setOf(Purpose.SIGNATURE, Purpose.SEAL)
        return compliant && commitment && extended.isNotEmpty() && legacyEkus.containsAll(extended)
    }

    // RFC 3161 §2.3: a critical, exclusive time-stamping EKU, not a QcType.
    private fun timestampClaims(qc: QcClaims, count: Int, critical: Boolean): QcClaims =
        if (critical && count == 1 && qc == QcClaims()) {
            QcClaims(Purpose.TIME_STAMP)
        } else {
            qc.copy(issue = QcIssue.INCOMPATIBLE_USAGE)
        }

    private fun BooleanArray?.canSign(): Boolean =
        this != null && (getOrNull(0) == true || getOrNull(1) == true)
}
