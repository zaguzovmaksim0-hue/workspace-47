package dev.junta.firmamobile.cadesengine

import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_BYTES
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_CONTENT_BYTES
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation

/** Only decode a bounded, canonical envelope after every signer has passed OfflineCmsVerifier.
 * Keep the same snapshot for inspection and signing, even across a blocking key authorization. */
internal fun <T> withVerifiedCms(
    encoded: ByteArray,
    original: ByteArray?,
    rejected: (OfflineCmsResult) -> T,
    verified: (CMSSignedData, ByteArray) -> T,
): T {
    if (encoded.size > OFFLINE_CMS_MAX_BYTES || (original?.size ?: 0) > OFFLINE_CMS_MAX_CONTENT_BYTES) {
        return rejected(OfflineCmsResult(OfflineCmsStatus.LIMIT_EXCEEDED))
    }
    val input = encoded.copyOf()
    val detached = original?.copyOf()
    var attached: ByteArray? = null
    return try {
        val integrity = OfflineCmsVerifier.verify(input, detached)
        if (integrity.status != OfflineCmsStatus.VERIFIED) {
            rejected(integrity)
        } else {
            val cms = CMSSignedData(input)
            check(cms.signerInfos.size() == integrity.verifiedSigners)
            val content = cms.signedData().encapContentInfo.content
            attached = content?.let { ASN1OctetString.getInstance(it).octets }
            check((attached == null) != (detached == null))
            verified(cms, attached ?: checkNotNull(detached))
        }
    } catch (_: Exception) {
        rejected(OfflineCmsResult(OfflineCmsStatus.INVALID))
    } finally {
        attached?.fill(0)
        detached?.fill(0)
        input.fill(0)
    }
}

internal fun CMSSignedData.signedData(): SignedData = SignedData.getInstance(toASN1Structure().content)

internal fun SignerInformation.hasCertificateV2(): Boolean =
    signedAttributes?.getAll(PKCSObjectIdentifiers.id_aa_signingCertificateV2)?.size() == 1
