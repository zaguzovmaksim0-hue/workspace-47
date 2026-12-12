package dev.junta.firmamobile.cadesengine

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.isValidSignerLeafCertificate
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_BYTES
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.security.cert.X509Certificate
import java.time.Instant
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerId

/** Internal, synchronous view. Only the verified history path supplies a previous envelope. */
internal class CadesApproval(
    val content: ByteArray,
    private val packaging: CadesPackaging,
    private val previous: CMSSignedData? = null,
) {
    private val priorSigners = previous?.signerInfos?.signers.orEmpty()
    private val priorCertificates = previous?.certificates?.getMatches(null).orEmpty()

    fun refusal(
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
        now: Instant,
    ): CadesFailure? = when {
        priorSigners.size >= MAX_SIGNERS || identity.chain.size > MAX_CERTIFICATES -> CadesFailure.LIMIT_EXCEEDED
        !eligible(identity.certificate, algorithm, now) -> CadesFailure.CERTIFICATE_OR_ALGORITHM
        else -> certificateRefusal(identity)
    }

    private fun eligible(certificate: X509Certificate, algorithm: SigningAlgorithm, now: Instant): Boolean =
        algorithm != SigningAlgorithm.SHA1_WITH_RSA &&
            now in certificate.notBefore.toInstant()..certificate.notAfter.toInstant() &&
            isValidSignerLeafCertificate(certificate) && algorithm.acceptsCertificate(certificate)

    private fun certificateRefusal(identity: UnlockedIdentity): CadesFailure? {
        val leaf = JcaX509CertificateHolder(identity.certificate)
        val selector = SignerId(leaf.issuer, leaf.serialNumber)
        val additions = identity.chain.map(::JcaX509CertificateHolder) + leaf
        val combined = (priorCertificates + additions).distinct()
        return when {
            combined.size > MAX_CERTIFICATES -> CadesFailure.LIMIT_EXCEEDED
            combined.count(selector::match) != 1 -> CadesFailure.CERTIFICATE_OR_ALGORITHM
            priorSigners.any { signer -> combined.count(signer.sid::match) != 1 } ->
                CadesFailure.CERTIFICATE_OR_ALGORITHM
            priorSigners.any { it.sid.match(leaf) } -> CadesFailure.ALREADY_SIGNED
            else -> null
        }
    }

    /** RFC 5652 §5.2: id-data has the same signed bytes whether or not eContent is present. */
    fun seal(fresh: ByteArray, leaf: X509Certificate): CadesWrite {
        val generated = CMSSignedData(fresh)
        val signer = generated.signerInfos.signers.single()
        check(signer.hasCertificateV2() && signer.sid.match(JcaX509CertificateHolder(leaf)))
        check(generated.signedContent == null)
        val merged = assemble(generated.signedData())
        val output = ContentInfo(CMSObjectIdentifiers.signedData, merged).getEncoded(ASN1Encoding.DER)
        var published = false
        return try {
            val refusal = publicationRefusal(output)
            if (refusal == null) {
                CadesWrite.Signed(LocalSignature(output)).also { published = true }
            } else {
                CadesWrite.Refused(refusal)
            }
        } finally {
            if (!published) output.fill(0)
        }
    }

    private fun publicationRefusal(output: ByteArray): CadesFailure? {
        if (output.size > OFFLINE_CMS_MAX_BYTES) return CadesFailure.LIMIT_EXCEEDED
        val detached = content.takeIf { packaging == CadesPackaging.DETACHED }
        val result = OfflineCmsVerifier.verify(output, detached)
        return when {
            result.status == OfflineCmsStatus.LIMIT_EXCEEDED -> CadesFailure.LIMIT_EXCEEDED
            result.status != OfflineCmsStatus.VERIFIED -> CadesFailure.SIGNATURE_FAILED
            result.verifiedSigners != priorSigners.size + 1 -> CadesFailure.SIGNATURE_FAILED
            else -> null
        }
    }

    private fun assemble(fresh: SignedData): SignedData {
        val old = previous?.signedData()
        val encapsulated = old?.encapContentInfo ?: when (packaging) {
            CadesPackaging.DETACHED -> fresh.encapContentInfo
            CadesPackaging.ATTACHED -> ContentInfo(CMSObjectIdentifiers.data, DEROctetString(content))
        }
        // Keep every previous SignerInfo byte-for-byte, not a counter-signature. Prefer the
        // original digest declaration if NULL and absent parameters represent the same SHA-2 OID.
        val digests = old?.digestAlgorithms.elements() + fresh.digestAlgorithms.elements()
        val certificates = old?.certificates.elements() + fresh.certificates.elements()
        val approvals = old?.signerInfos.elements() + fresh.signerInfos.elements()
        return SignedData(
            DERSet(digests.distinctBy { AlgorithmIdentifier.getInstance(it).algorithm }.toTypedArray()),
            encapsulated,
            DERSet(certificates.distinct().toTypedArray()),
            old?.crLs,
            DERSet(approvals.toTypedArray()),
        )
    }

    private fun ASN1Set?.elements(): List<ASN1Encodable> =
        if (this == null) emptyList() else List(size(), ::getObjectAt)

    private companion object {
        const val MAX_SIGNERS = 8
        const val MAX_CERTIFICATES = 32
    }
}
