package dev.junta.firmamobile.signing

import java.security.MessageDigest
import java.security.cert.X509Certificate
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter

internal class SoftwareEcCadesPolicy(algorithm: SoftwareEcSignatureAlgorithm) {
    val digestName: String = when (algorithm) {
        SoftwareEcSignatureAlgorithm.P256_SHA256 -> "SHA-256"
        SoftwareEcSignatureAlgorithm.P384_SHA384 -> "SHA-384"
        SoftwareEcSignatureAlgorithm.P521_SHA512 -> "SHA-512"
    }
    val digestAlgorithm = AlgorithmIdentifier(when (algorithm) {
        SoftwareEcSignatureAlgorithm.P256_SHA256 -> NISTObjectIdentifiers.id_sha256
        SoftwareEcSignatureAlgorithm.P384_SHA384 -> NISTObjectIdentifiers.id_sha384
        SoftwareEcSignatureAlgorithm.P521_SHA512 -> NISTObjectIdentifiers.id_sha512
    })
    val signatureAlgorithm = AlgorithmIdentifier(when (algorithm) {
        SoftwareEcSignatureAlgorithm.P256_SHA256 -> X9ObjectIdentifiers.ecdsa_with_SHA256
        SoftwareEcSignatureAlgorithm.P384_SHA384 -> X9ObjectIdentifiers.ecdsa_with_SHA384
        SoftwareEcSignatureAlgorithm.P521_SHA512 -> X9ObjectIdentifiers.ecdsa_with_SHA512
    })

    fun digest(bytes: ByteArray, buffers: SoftwareEcCadesBuffers): ByteArray =
        buffers.own(MessageDigest.getInstance(digestName, BundledBouncyCastle.provider).digest(bytes))

    fun certificate(
        source: X509Certificate,
        algorithm: SoftwareEcSignatureAlgorithm,
        limits: SoftwareEcCadesLimits,
        buffers: SoftwareEcCadesBuffers,
    ): Certificate {
        val expected = SoftwareEcCurvePolicy.parameters(algorithm)
        val original = SoftwareEcCurvePolicy.publicSpec(source, expected)
            ?: unsupportedKey()
        val encoded = ownedEncoding(source, limits.maxCertificateBytes, buffers)
        SoftwareEcCadesDerGate.requireBoundedTree(encoded)
        val holder = X509CertificateHolder(encoded)
        if (!algorithm.matchesNamedKey(holder.subjectPublicKeyInfo.algorithm)) {
            unsupportedKey()
        }
        val canonical = buffers.encode(holder.toASN1Structure(), limits.maxCertificateBytes,
            SoftwareEcCadesError.CERTIFICATE_TOO_LARGE)
        require(encoded.contentEquals(canonical))
        val snapshot = JcaX509CertificateConverter().setProvider(BundledBouncyCastle.provider).getCertificate(holder)
        val parsed = SoftwareEcCurvePolicy.publicSpec(snapshot, expected)
        if (parsed == null || parsed.w != original.w) {
            unsupportedKey()
        }
        return Certificate(holder, snapshot, encoded)
    }

    private fun unsupportedKey(): Nothing = throw SoftwareEcCadesFailure(SoftwareEcCadesError.UNSUPPORTED_KEY)

    private fun ownedEncoding(source: X509Certificate, maxBytes: Int, buffers: SoftwareEcCadesBuffers): ByteArray {
        val sourceEncoding = source.encoded
        if (sourceEncoding.size > maxBytes) {
            throw SoftwareEcCadesFailure(SoftwareEcCadesError.CERTIFICATE_TOO_LARGE)
        }
        return buffers.own(sourceEncoding.copyOf())
    }

    class Certificate(val holder: X509CertificateHolder, val snapshot: X509Certificate, val encoded: ByteArray)
}

/** Compare the curve identifier in the certificate itself, not just provider-normalized math. */
internal fun SoftwareEcSignatureAlgorithm.matchesNamedKey(identifier: AlgorithmIdentifier): Boolean {
    val namedCurve = when (this) {
        SoftwareEcSignatureAlgorithm.P256_SHA256 -> X9ObjectIdentifiers.prime256v1
        SoftwareEcSignatureAlgorithm.P384_SHA384 -> SECObjectIdentifiers.secp384r1
        SoftwareEcSignatureAlgorithm.P521_SHA512 -> SECObjectIdentifiers.secp521r1
    }
    return identifier.algorithm == X9ObjectIdentifiers.id_ecPublicKey && identifier.parameters == namedCurve
}
