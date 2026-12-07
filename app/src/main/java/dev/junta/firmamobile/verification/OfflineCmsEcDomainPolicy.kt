package dev.junta.firmamobile.verification

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.cms.IssuerAndSerialNumber
import org.bouncycastle.asn1.cms.SignerIdentifier
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.SignerId

private enum class OfflineCmsCurve(
    val digest: ASN1ObjectIdentifier,
    val signature: ASN1ObjectIdentifier,
    val oid: ASN1ObjectIdentifier,
) {
    P256(NISTObjectIdentifiers.id_sha256, X9ObjectIdentifiers.ecdsa_with_SHA256, X9ObjectIdentifiers.prime256v1),
    P384(NISTObjectIdentifiers.id_sha384, X9ObjectIdentifiers.ecdsa_with_SHA384, SECObjectIdentifiers.secp384r1),
    P521(NISTObjectIdentifiers.id_sha512, X9ObjectIdentifiers.ecdsa_with_SHA512, SECObjectIdentifiers.secp521r1),
}

internal object OfflineCmsEcDomainPolicy {
    // RFC 5480: check the original SPKI before a provider can normalize explicit parameters.
    // The CMS identifier, not the position of a certificate in the bag, selects the signer.
    fun validateDeclaredSignerDomains(signers: ASN1Set, certificates: List<X509CertificateHolder>) {
        for (raw in signers) {
            val signer = SignerInfo.getInstance(raw)
            val curve = curveFor(signer.digestAlgorithm.algorithm.id, signer.digestEncryptionAlgorithm.algorithm.id)
                ?: continue
            val selector = certificateSelector(signer.sid)
            // The verification stage already rejects missing or ambiguous signer certificates.
            val key = certificates.singleOrNull(selector::match)?.subjectPublicKeyInfo?.algorithm
            if (key != null &&
                (key.algorithm != X9ObjectIdentifiers.id_ecPublicKey || key.parameters?.toASN1Primitive() != curve.oid)
            ) {
                throw OfflineCmsUnsupportedProfileException()
            }
        }
    }

    fun validatePublicKey(digestOid: String, signatureOid: String, publicKey: PublicKey) {
        val curve = curveFor(digestOid, signatureOid) ?: throw OfflineCmsUnsupportedProfileException()
        val ecKey = publicKey as? ECPublicKey
        if (ecKey == null || !sameEcDomain(ecKey.getParams(), namedCurveParameters(curve.oid.id))) {
            throw OfflineCmsUnsupportedProfileException()
        }
    }

    private fun certificateSelector(sid: SignerIdentifier): SignerId {
        return if (sid.isTagged) {
            SignerId(ASN1OctetString.getInstance(sid.id).octets)
        } else {
            val issuerSerial = IssuerAndSerialNumber.getInstance(sid.id)
            SignerId(issuerSerial.name, issuerSerial.serialNumber.value)
        }
    }

    private fun curveFor(digestOid: String, signatureOid: String): OfflineCmsCurve? =
        OfflineCmsCurve.entries.firstOrNull { it.digest.id == digestOid && it.signature.id == signatureOid }

    private fun namedCurveParameters(name: String): ECParameterSpec {
        return try {
            val parameters = AlgorithmParameters.getInstance("EC", BundledBouncyCastle.provider)
            parameters.init(ECGenParameterSpec(name))
            parameters.getParameterSpec(ECParameterSpec::class.java)
        } catch (expected: GeneralSecurityException) {
            throw OfflineCmsUnsupportedProfileException()
        }
    }

    private fun sameEcDomain(actual: ECParameterSpec?, expected: ECParameterSpec): Boolean {
        return actual != null && actual.getCurve() == expected.getCurve() &&
            actual.getGenerator() == expected.getGenerator() &&
            actual.getOrder() == expected.getOrder() &&
            actual.getCofactor() == expected.getCofactor()
    }
}
