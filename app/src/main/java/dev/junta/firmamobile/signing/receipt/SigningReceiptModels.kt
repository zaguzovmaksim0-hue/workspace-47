package dev.junta.firmamobile.signing.receipt

import android.content.Context
import dev.junta.firmamobile.R

private const val REDACTED = "[REDACTED]"
private const val DIGEST_PREFIX_LENGTH = 8

/**
 * Immutable metadata describing a completed electronic signature operation,
 * used to render a human-readable and auditable signing receipt
 * (*Justificante de firma electrónica*).
 */
data class SigningReceiptData(
    val documentName: String,
    val signedFileName: String,
    val sha256Hex: String,
    val signerCommonName: String,
    val signerIdentifier: String,
    val issuerName: String,
    val certificateSerialHex: String,
    val signedAtUtcIso: String,
    val signatureFormat: String,
    val originDomain: String? = null,
    val verificationSummary: String? = null,
) {
    override fun toString(): String {
        val normalizedHex = runCatching { SigningReceiptFormatter.normalizeSha256Hex(sha256Hex) }.getOrNull()
        val digestPrefix = normalizedHex?.take(DIGEST_PREFIX_LENGTH) ?: REDACTED
        val safeTimestamp = runCatching { SigningReceiptValidator.validateUtcTimestamp(signedAtUtcIso) }
            .getOrDefault(REDACTED)
        val safeFormat = signatureFormat.trim()
            .takeIf { it.matches(SAFE_FORMAT_REGEX) }
            ?: REDACTED
        return "SigningReceiptData(" +
            "documentName=$REDACTED, " +
            "signedFileName=$REDACTED, " +
            "sha256Prefix=$digestPrefix, " +
            "signerCommonName=$REDACTED, " +
            "signerIdentifier=$REDACTED, " +
            "issuerName=$REDACTED, " +
            "certificateSerialHex=$REDACTED, " +
            "signedAtUtcIso=$safeTimestamp, " +
            "signatureFormat=$safeFormat, " +
            "originDomain=$REDACTED, " +
            "verificationSummary=$REDACTED)"
    }

    private companion object {
        val SAFE_FORMAT_REGEX = Regex("^[A-Za-z0-9._-]{1,24}$")
    }
}

/**
 * Validated, normalized core fields extracted from [SigningReceiptData].
 */
data class ValidatedReceiptData(
    val sha256Hex: String,
    val signedAtUtcIso: String,
    val originDomain: String?,
)

data class SigningReceiptLabels(
    val title: String,
    val subtitle: String,
    val sectionDocument: String,
    val sectionSigner: String,
    val sectionChecksum: String,
    val sectionVerification: String,
    val documentName: String,
    val signedFileName: String,
    val signatureFormat: String,
    val signedAtUtc: String,
    val originDomain: String,
    val localOriginFallback: String,
    val signerCommonName: String,
    val signerIdentifier: String,
    val issuerName: String,
    val certificateSerial: String,
    val sha256Label: String,
    val verificationSummary: String,
    val verificationDefault: String,
    val auditPayloadLabel: String,
    val footerNote: String,
    val pageIndicator: String,
    val emptyValue: String = "—",
)

internal fun receiptLabels(context: Context) = SigningReceiptLabels(
    title = context.getString(R.string.dv_rec_title),
    subtitle = context.getString(R.string.dv_rec_subtitle),
    sectionDocument = context.getString(R.string.dv_rec_section_document),
    sectionSigner = context.getString(R.string.dv_rec_section_signer),
    sectionChecksum = context.getString(R.string.dv_rec_section_checksum),
    sectionVerification = context.getString(R.string.dv_rec_section_verification),
    documentName = context.getString(R.string.dv_rec_document_name),
    signedFileName = context.getString(R.string.dv_rec_signed_file_name),
    signatureFormat = context.getString(R.string.dv_rec_signature_format),
    signedAtUtc = context.getString(R.string.dv_rec_signed_at_utc),
    originDomain = context.getString(R.string.dv_rec_origin_domain),
    localOriginFallback = context.getString(R.string.dv_rec_local_origin_fallback),
    signerCommonName = context.getString(R.string.dv_rec_signer_common_name),
    signerIdentifier = context.getString(R.string.dv_rec_signer_identifier),
    issuerName = context.getString(R.string.dv_rec_issuer_name),
    certificateSerial = context.getString(R.string.dv_rec_certificate_serial),
    sha256Label = context.getString(R.string.dv_rec_sha256_label),
    verificationSummary = context.getString(R.string.dv_rec_verification_summary),
    verificationDefault = context.getString(R.string.dv_rec_verification_default),
    auditPayloadLabel = context.getString(R.string.dv_rec_audit_payload_label),
    footerNote = context.getString(R.string.dv_rec_footer_note),
    pageIndicator = context.getString(R.string.dv_rec_page_indicator),
)
