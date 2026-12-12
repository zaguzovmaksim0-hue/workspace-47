package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativeXmlEcdsaEncoding
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.SoftwareEcCadesDerGate
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.isValidRsaPublicKey
import dev.junta.firmamobile.signing.jcaName
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.SignatureException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import org.w3c.dom.Element

private const val MAX_CERTIFICATES = 8
private const val MAX_CERT_BYTES = 65_536
private const val MAX_SIGNATURE_BYTES = 1024
private const val MAX_EXPONENT_BYTES = 8

internal class VerificationKey private constructor(
    private val publicKey: PublicKey,
    val certificate: X509Certificate?,
) {
    fun verify(info: Element, signature: Element, budget: CanonicalBudget): XmlCheck {
        val method = methodFor(info.only(DS, "SignatureMethod").algorithm())
        val compatible = certificate?.let { method.acceptsCertificate(it) } ?: method.name.endsWith("_RSA")
        ensure(compatible, XmlCheck.UNSUPPORTED_KEY)
        val verifier = Signature.getInstance(method.jcaName())
        verifier.initVerify(publicKey)
        budget.stream(info, info.only(DS, "CanonicalizationMethod").algorithm(), verifier::update)
        val xml = signature.only(DS, "SignatureValue").binary(MAX_SIGNATURE_BYTES)
        val encoded = NativeXmlEcdsaEncoding.toDer(xml, method)
        val match = try {
            verifier.verify(encoded)
        } catch (_: SignatureException) {
            false
        }
        return if (match) XmlCheck.MATCH else XmlCheck.MISMATCH
    }

    companion object {
        /** XAdES certificate binding is checked separately; a bare RSA KeyValue is not an identity. */
        fun read(keyInfo: Element): VerificationKey {
            val data = keyInfo.optional(DS, "X509Data")
            val value = keyInfo.optional(DS, "KeyValue")
            ensure(keyInfo.elements().all { it === data || it === value }, XmlCheck.UNSUPPORTED_KEY)
            val cert = data?.let(::readCertificate)
            val rsa = value?.let(::readRsa)
            val selected = cert?.publicKey ?: rsa ?: throw InspectionFailure(XmlCheck.UNSUPPORTED_KEY)
            require(rsa == null || selected == rsa)
            return VerificationKey(selected, cert)
        }

        private fun readCertificate(data: Element): X509Certificate {
            val encoded = data.elements().filter { it.isTag(DS, "X509Certificate") }
            ensure(encoded.size in 1..MAX_CERTIFICATES, XmlCheck.UNSUPPORTED_KEY)
            val der = encoded.first().binary(MAX_CERT_BYTES)
            SoftwareEcCadesDerGate.requireBoundedTree(der)
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(der.inputStream()) as X509Certificate
            require(cert.encoded.contentEquals(der))
            return cert
        }

        private fun readRsa(value: Element): RSAPublicKey {
            val rsa = value.elements().single()
            ensure(rsa.isTag(DS, "RSAKeyValue"), XmlCheck.UNSUPPORTED_KEY)
            val modulus = BigInteger(1, rsa.only(DS, "Modulus").binary(MAX_SIGNATURE_BYTES))
            val exponent = BigInteger(1, rsa.only(DS, "Exponent").binary(MAX_EXPONENT_BYTES))
            val spec = RSAPublicKeySpec(modulus, exponent)
            val key = KeyFactory.getInstance("RSA").generatePublic(spec) as RSAPublicKey
            ensure(isValidRsaPublicKey(key), XmlCheck.UNSUPPORTED_KEY)
            return key
        }
    }
}

private fun methodFor(uri: String): SigningAlgorithm = when (uri) {
    MORE + "rsa-sha256" -> SigningAlgorithm.SHA256_WITH_RSA
    MORE + "rsa-sha384" -> SigningAlgorithm.SHA384_WITH_RSA
    MORE + "rsa-sha512" -> SigningAlgorithm.SHA512_WITH_RSA
    MORE + "ecdsa-sha256" -> SigningAlgorithm.SHA256_WITH_ECDSA
    MORE + "ecdsa-sha384" -> SigningAlgorithm.SHA384_WITH_ECDSA
    MORE + "ecdsa-sha512" -> SigningAlgorithm.SHA512_WITH_ECDSA
    else -> throw InspectionFailure(XmlCheck.UNSUPPORTED_ALGORITHM)
}
