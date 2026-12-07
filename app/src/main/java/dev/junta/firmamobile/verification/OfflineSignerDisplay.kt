package dev.junta.firmamobile.verification

import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.SignerInformation

private const val MAX_DISPLAY_CHARACTERS = 256

internal data class OfflineDocumentSignature(
    val signer: String,
    val claimedTime: String?,
    val verified: Boolean,
    val laterChanges: Boolean = false,
)

internal data class OfflineDocumentVerification(
    val signatures: List<OfflineDocumentSignature>,
    val unsignedChanges: Boolean = false,
    // True only when the entire revision chain verifies and ends in a DocTimeStamp.
    // The CMS signer's own revision coverage remains unchanged.
    val verifiedTrailingTimestampCoverage: Boolean = false,
)

/** Metadata is transient UI data only; never pass it to the session journal. */
internal fun offlineDisplayText(value: String): String = value.take(MAX_DISPLAY_CHARACTERS).filterNot {
    it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
}.trim()

/** Only bounded, untrusted certificate labels; never a verified identity or trusted timestamp. */
internal fun offlineSignerName(certificate: X509CertificateHolder): String =
    runCatching { offlineSubjectName(certificate.subject) }.getOrDefault("")

internal fun offlineSubjectName(subject: X500Name): String {
    val cn = subject.getRDNs(BCStyle.CN)
        .flatMap { it.typesAndValues.asList() }
        .filter { it.type == BCStyle.CN }
        .singleOrNull()?.value as? ASN1String
    return cn?.string?.let(::offlineDisplayText).orEmpty()
}

internal fun offlineCmsDisplaySignature(
    signer: SignerInformation, certificate: X509CertificateHolder, verified: Boolean,
): OfflineDocumentSignature {
    val time = runCatching {
        signer.signedAttributes?.get(CMSAttributes.signingTime)?.attrValues?.getObjectAt(0)
            ?.let(Time::getInstance)?.date?.toInstant()?.toString()
    }.getOrNull()
    return OfflineDocumentSignature(offlineSignerName(certificate), time, verified = verified)
}
