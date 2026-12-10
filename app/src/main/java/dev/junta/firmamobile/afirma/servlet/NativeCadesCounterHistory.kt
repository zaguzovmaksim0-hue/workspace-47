package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.BundledBouncyCastle
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder

/** Only counterSignature and verified signature timestamp unsigned attributes are supported.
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
        val siblings = signer.unsignedAttributes?.toASN1EncodableVector()?.let { all ->
            (0 until all.size()).map { Attribute.getInstance(all.get(it)) }
                .filter { it.attrType != CMSAttributes.counterSignature }
        }.orEmpty()
        val counters = if (children.isEmpty()) emptyList() else listOf(
            Attribute(CMSAttributes.counterSignature, DERSet(children.toTypedArray())),
        )
        val attributes = siblings + counters
        return SignerInfo(old.sid, old.digestAlgorithm, old.authenticatedAttributes,
            old.digestEncryptionAlgorithm, old.encryptedDigest,
            attributes.takeIf { it.isNotEmpty() }?.let { DERSet(it.toTypedArray()) }).also {
            require(it.version == old.version)
        }
    }

    private fun signedRecord(signer: SignerInformation): SignerInfo = signer.toASN1Structure().let {
        SignerInfo(it.sid, it.digestAlgorithm, it.authenticatedAttributes,
            it.digestEncryptionAlgorithm, it.encryptedDigest, null)
    }

    private fun children(signer: SignerInformation): List<SignerInformation> {
        val unsigned = signer.unsignedAttributes ?: return emptyList()
        val all = unsigned.toASN1EncodableVector()
        for (index in 0 until all.size()) {
            val attribute = Attribute.getInstance(all.get(index))
            require(attribute.attrType == CMSAttributes.counterSignature ||
                attribute.attrType == PKCSObjectIdentifiers.id_aa_signatureTimeStampToken)
        }
        validateTimestamps(unsigned.getAll(PKCSObjectIdentifiers.id_aa_signatureTimeStampToken), signer.signature)
        val counters = unsigned.getAll(CMSAttributes.counterSignature)
        var count = 0
        for (index in 0 until counters.size()) {
            val values = Attribute.getInstance(counters.get(index)).attrValues
            require(values.size() in 1..NativeCadesHistory.MAX_SIGNERS)
            count += values.size()
            require(count <= NativeCadesHistory.MAX_SIGNERS)
        }
        val children = signer.counterSignatures.signers.toList()
        require(children.size == count && children.all { it.isCounterSignature })
        return children
    }

    /** RFC 3161 imprint and TSA signature integrity, not TSA trust. */
    private fun validateTimestamps(attributes: org.bouncycastle.asn1.ASN1EncodableVector, signature: ByteArray) {
        for (index in 0 until attributes.size()) {
            val values = Attribute.getInstance(attributes.get(index)).attrValues
            require(values.size() > 0)
            for (value in 0 until values.size()) {
                val encoded = values.getObjectAt(value).toASN1Primitive().getEncoded(ASN1Encoding.DER)
                try {
                    require(NativePdfTimestampIntegrity.verify(encoded, signature, allowLegacySha1 = true))
                } finally { encoded.fill(0) }
            }
        }
    }

    private fun verifyChild(signer: SignerInformation, certificates: List<X509CertificateHolder>) {
        val certificate = certificates.filter(signer.sid::match).single()
        NativeCadesHistory.validateSignerAlgorithm(signer, certificate)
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
