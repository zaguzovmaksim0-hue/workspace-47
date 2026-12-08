package dev.junta.firmamobile.verification

import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.X509CertificateHolder

/** RFC 2634 §5.4: only the first reference identifies the signer. Later references
 * constrain authorization certificates, which need not be embedded. The offline
 * verifier checks integrity, not a certification path or those authorizations. */
internal object OfflineCmsLegacyCertificatePolicy {
    private const val HASH_BYTES = 20
    private const val LIST_BUDGET = 32

    fun validate(value: ASN1Encodable, certificate: X509CertificateHolder) {
        val binding = value.toASN1Primitive() as? ASN1Sequence ?: throw OfflineCmsUnsupportedProfileException()
        require(binding.size() in 1..2)
        val entries = boundedSequence(binding.getObjectAt(0))
        require(entries.size() > 0)
        for (index in 0 until entries.size()) {
            val reference = ASN1Sequence.getInstance(entries.getObjectAt(index))
            require(reference.size() in 1..2)
            val hash = ASN1OctetString.getInstance(reference.getObjectAt(0)).octets
            require(hash.size == HASH_BYTES)
            val issuer = if (reference.size() == 2) issuerSerial(reference.getObjectAt(1)) else null
            if (index == 0) OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(hash, issuer, certificate)
        }
        if (binding.size() == 2) validatePolicyList(binding.getObjectAt(1))
    }

    private fun issuerSerial(value: ASN1Encodable): ASN1Sequence {
        val fields = ASN1Sequence.getInstance(value)
        require(fields.size() == 2)
        val names = boundedSequence(fields.getObjectAt(0))
        require(names.size() > 0)
        GeneralNames.getInstance(names)
        require(ASN1Integer.getInstance(fields.getObjectAt(1)).value.signum() > 0)
        return fields
    }

    private fun validatePolicyList(value: ASN1Encodable) {
        val policies = boundedSequence(value)
        for (policy in policies) {
            val fields = ASN1Sequence.getInstance(policy)
            require(fields.size() in 1..2)
            ASN1ObjectIdentifier.getInstance(fields.getObjectAt(0))
            if (fields.size() == 2) {
                val qualifiers = boundedSequence(fields.getObjectAt(1))
                require(qualifiers.size() > 0)
                for (raw in qualifiers) {
                    val qualifier = ASN1Sequence.getInstance(raw)
                    require(qualifier.size() == 2)
                    ASN1ObjectIdentifier.getInstance(qualifier.getObjectAt(0))
                }
            }
        }
    }

    private fun boundedSequence(value: ASN1Encodable): ASN1Sequence =
        ASN1Sequence.getInstance(value).also {
            if (it.size() > LIST_BUDGET) throw OfflineCmsUnsupportedProfileException()
        }
}
