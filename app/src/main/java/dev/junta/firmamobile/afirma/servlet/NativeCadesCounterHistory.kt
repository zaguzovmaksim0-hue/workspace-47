package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.BundledBouncyCastle
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder

/** Only ordinary CMS counterSignature unsigned attributes are supported.
 * Each child signs the parent's signature octets, not the document digest. */
internal object NativeCadesCounterHistory {
    private const val MAX_SIGNED_ATTRIBUTES = 32

    data class Counts(val total: Int, val leaves: Int)

    fun verify(roots: Collection<SignerInformation>, certificates: List<X509CertificateHolder>): Counts {
        val records = mutableSetOf<String>()
        val pending = ArrayDeque(roots)
        var leaves = 0
        while (pending.isNotEmpty()) {
            val signer = pending.removeFirst()
            require(records.size < NativeCadesHistory.MAX_SIGNERS)
            require(records.add(NativeCadesHistory.digest(signedRecord(signer).getEncoded(ASN1Encoding.DER))))
            if (signer.isCounterSignature) verifyChild(signer, certificates)
            val children = children(signer)
            if (children.isEmpty()) leaves++
            require(records.size + pending.size + children.size <= NativeCadesHistory.MAX_SIGNERS)
            pending.addAll(children)
        }
        return Counts(records.size, leaves)
    }

    /** Reconstruct only the unsigned attribute set; no signed field may change. */
    fun withChildren(signer: SignerInformation, children: List<SignerInfo>): SignerInfo {
        val old = signer.toASN1Structure()
        val unsigned = if (children.isEmpty()) null else org.bouncycastle.asn1.DERSet(
            Attribute(CMSAttributes.counterSignature, org.bouncycastle.asn1.DERSet(children.toTypedArray())),
        )
        return SignerInfo(old.sid, old.digestAlgorithm, old.authenticatedAttributes,
            old.digestEncryptionAlgorithm, old.encryptedDigest, unsigned).also {
            require(it.version == old.version)
        }
    }

    private fun signedRecord(signer: SignerInformation): SignerInfo = withChildren(signer, emptyList())

    private fun children(signer: SignerInformation): List<SignerInformation> {
        val unsigned = signer.unsignedAttributes ?: return emptyList()
        require(unsigned.size() == 1)
        val counter = requireNotNull(unsigned[CMSAttributes.counterSignature])
        require(counter.attrValues.size() in 1..NativeCadesHistory.MAX_SIGNERS)
        val children = signer.counterSignatures.signers.toList()
        require(children.size == counter.attrValues.size() && children.all { it.isCounterSignature })
        return children
    }

    private fun verifyChild(signer: SignerInformation, certificates: List<X509CertificateHolder>) {
        require(NativeCadesHistory.simpleParameters(signer.digestAlgorithmID))
        require(NativeCadesHistory.simpleParameters(signer.toASN1Structure().digestEncryptionAlgorithm))
        require(NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID) != null)
        val certificate = certificates.filter(signer.sid::match).single()
        val attributes = requireNotNull(signer.signedAttributes)
        val vector = attributes.toASN1EncodableVector()
        require(vector.size() in 2..MAX_SIGNED_ATTRIBUTES)
        val oids = (0 until vector.size()).map { Attribute.getInstance(vector.get(it)).attrType.id }
        require(oids.size == oids.toSet().size && attributes[CMSAttributes.contentType] == null)
        val digest = requireNotNull(attributes[CMSAttributes.messageDigest])
        require(digest.attrValues.size() == 1)
        require(ASN1OctetString.getInstance(digest.attrValues.getObjectAt(0)).octets.size ==
            NativeCadesHistory.digestLength(signer.digestAlgOID))
        require(NativeCadesHistory.matchesCertificateReference(signer, certificate))
        val verifier = JcaSimpleSignerInfoVerifierBuilder().setProvider(BundledBouncyCastle.provider).build(certificate)
        require(signer.verify(verifier))
    }
}
