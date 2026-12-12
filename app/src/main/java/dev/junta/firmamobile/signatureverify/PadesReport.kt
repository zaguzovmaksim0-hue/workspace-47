package dev.junta.firmamobile.signatureverify

import dev.junta.firmamobile.signing.SigningAlgorithm
import java.time.Instant
import java.util.Collections

/** Coverage of bytes, not an ETSI conformance decision, legal opinion or certificate validation. */
internal enum class PdfIntegrity {
    COVERED_BY_SIGNATURE,
    COVERED_BY_DOCUMENT_TIMESTAMP,
    CHANGES_AFTER_SIGNING,
    NO_SIGNATURES,
    NOT_VERIFIED,
    UNSUPPORTED,
    LIMIT_EXCEEDED,
}

internal enum class TrustAssessment { NOT_CHECKED }
internal enum class RevisionStatus { VERIFIED, NOT_VERIFIED, UNSUPPORTED }

internal class PadesReport(
    val integrity: PdfIntegrity,
    rows: List<SignatureRevision> = emptyList(),
    val unsignedChanges: Boolean = false,
) {
    val signatures: List<SignatureRevision> = Collections.unmodifiableList(rows.toList())
    val certificateTrust = TrustAssessment.NOT_CHECKED
    val revocation = TrustAssessment.NOT_CHECKED
    val timestampTrust = TrustAssessment.NOT_CHECKED

    override fun toString(): String = "PadesReport($integrity, redacted)"
}

/** A verified revision does not by itself establish coverage of any newer revision. */
internal class SignatureRevision(
    val status: RevisionStatus,
    val revisionEnd: Int,
    val hasLaterBytes: Boolean,
    val algorithm: SigningAlgorithm? = null,
    val certificateClaims: CertificateClaims? = null,
    val dates: SigningDateClaims? = null,
) {
    override fun toString(): String = "SignatureRevision($status, redacted)"
}

/** Both are claims by the signer, not times attested by an independently trusted TSA.
 * Preserve conflicting claims instead of silently choosing a date or guessing a time zone. */
internal class SigningDateClaims(val pdfClaim: Instant?, val cmsClaim: Instant?) {
    val conflict: Boolean get() = pdfClaim != null && cmsClaim != null && pdfClaim != cmsClaim

    override fun toString(): String = "SigningDateClaims(redacted)"
}

/** For transient local display only. These are the embedded certificate's subject claims,
 * not a verified identity. Organization NIF (historically CIF) is never a personal NIF. */
internal class CertificateClaims(
    val commonName: String?,
    val personNif: String?,
    val organizationNif: String?,
) {
    override fun toString(): String = "CertificateClaims(redacted)"
}
