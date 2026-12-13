package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativeXmlEcdsaEncoding
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.SoftwareEcCadesDerGate
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.isValidRsaPublicKey
import dev.junta.firmamobile.signing.isValidSignerLeafCertificate
import dev.junta.firmamobile.signing.jcaName
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.SignatureException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.util.BigIntegers
import org.w3c.dom.Element

private const val MAX_CERTIFICATES = 8
private const val MAX_CERT_BYTES = 65_536
private const val MAX_SIGNATURE_BYTES = 1024
private const val MAX_EXPONENT_BYTES = 8
private const val DSIG11 = "http://www.w3.org/2009/xmldsig11#"
private const val UNCOMPRESSED_POINT: Byte = 0x04

internal class CheckedKey(val check: XmlCheck, val certificate: X509Certificate?)

private class Candidate(val key: PublicKey, val certificate: X509Certificate? = null)

/** X509Data has no signer-first guarantee. Stream SignedInfo just once across bounded candidate keys. */
internal fun verifySignedInfo(info: Element, keyInfo: Element, value: Element, budget: CanonicalBudget): CheckedKey {
    val method = methodFor(info.only(DS, "SignatureMethod").algorithm())
    val candidates = candidatesFor(keyInfo, method)
    val xml = value.binary(MAX_SIGNATURE_BYTES)
    val encoded = NativeXmlEcdsaEncoding.toDer(xml, method)
    val verifiers = candidates.associateWith { candidate ->
        Signature.getInstance(method.jcaName()).apply { initVerify(candidate.key) }
    }
    budget.stream(info, info.only(DS, "CanonicalizationMethod").algorithm()) { bytes, offset, length ->
        verifiers.values.forEach { it.update(bytes, offset, length) }
    }
    val matches = verifiers.filterValues { it.matches(encoded) }.keys
    ensure(matches.size <= 1, XmlCheck.UNSUPPORTED_KEY)
    val match = matches.singleOrNull()
    return if (match == null) {
        CheckedKey(XmlCheck.MISMATCH, candidates.singleOrNull()?.certificate)
    } else {
        CheckedKey(XmlCheck.MATCH, match.certificate)
    }
}

private fun Signature.matches(encoded: ByteArray): Boolean = try {
    verify(encoded)
} catch (_: SignatureException) {
    false
}

/** KeyValue is a constraint on X509Data, never a fallback if the listed certificates fail. */
private fun candidatesFor(keyInfo: Element, method: SigningAlgorithm): List<Candidate> {
    val data = keyInfo.elements().filter { it.isTag(DS, "X509Data") }
    val value = keyInfo.optional(DS, "KeyValue")
    ensure(keyInfo.elements().all { it.isTag(DS, "X509Data") || it === value }, XmlCheck.UNSUPPORTED_KEY)
    val declared = value?.elements()?.single()
    val rsa = declared?.takeIf { it.isTag(DS, "RSAKeyValue") }?.let(::readRsa)
    if (data.isEmpty()) {
        ensure(method.name.endsWith("_RSA"), XmlCheck.UNSUPPORTED_KEY)
        return listOf(Candidate(rsa ?: throw InspectionFailure(XmlCheck.UNSUPPORTED_KEY)))
    }
    val encoded = data.flatMap { it.elements() }.filter { it.isTag(DS, "X509Certificate") }
    ensure(encoded.size in 1..MAX_CERTIFICATES, XmlCheck.UNSUPPORTED_KEY)
    val leaves = encoded.map(::readCertificate).distinct()
        .filter(::isValidSignerLeafCertificate)
        .filter(method::acceptsCertificate)
        .filter { declared == null || matchesDeclaration(it.publicKey, declared, rsa) }
    ensure(leaves.isNotEmpty(), XmlCheck.UNSUPPORTED_KEY)
    return leaves.map { Candidate(it.publicKey, it) }
}

private fun readCertificate(element: Element): X509Certificate {
    val der = element.binary(MAX_CERT_BYTES)
    SoftwareEcCadesDerGate.requireBoundedTree(der)
    val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    require(cert.encoded.contentEquals(der))
    return cert
}

private fun readRsa(rsa: Element): RSAPublicKey {
    val modulus = BigInteger(1, rsa.only(DS, "Modulus").binary(MAX_SIGNATURE_BYTES))
    val exponent = BigInteger(1, rsa.only(DS, "Exponent").binary(MAX_EXPONENT_BYTES))
    val spec = RSAPublicKeySpec(modulus, exponent)
    val key = KeyFactory.getInstance("RSA").generatePublic(spec) as RSAPublicKey
    ensure(isValidRsaPublicKey(key), XmlCheck.UNSUPPORTED_KEY)
    return key
}

private fun matchesDeclaration(key: PublicKey, declaration: Element, rsa: RSAPublicKey?): Boolean = when {
    rsa != null -> key == rsa
    key is ECPublicKey && declaration.isTag(DSIG11, "ECKeyValue") -> matchesEcPoint(key, declaration)
    else -> false
}

/** XMLDSig 1.1 §4.5.2.3: the point is 04 || X || Y with fixed-width coordinates. */
private fun matchesEcPoint(key: ECPublicKey, declaration: Element): Boolean {
    val curve = declaration.only(DSIG11, "NamedCurve")
    val point = declaration.only(DSIG11, "PublicKey")
    require(declaration.elements() == listOf(curve, point))
    require(curve.elements().isEmpty() && curve.textContent.isBlank())
    val params = SubjectPublicKeyInfo.getInstance(key.encoded).algorithm.parameters
    val uri = "urn:oid:" + ASN1ObjectIdentifier.getInstance(params).id
    val width = (key.params.curve.field.fieldSize + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS
    val expected = byteArrayOf(UNCOMPRESSED_POINT) +
        BigIntegers.asUnsignedByteArray(width, key.w.affineX) + BigIntegers.asUnsignedByteArray(width, key.w.affineY)
    return curve.getAttribute("URI") == uri && point.binary(MAX_SIGNATURE_BYTES).contentEquals(expected)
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
