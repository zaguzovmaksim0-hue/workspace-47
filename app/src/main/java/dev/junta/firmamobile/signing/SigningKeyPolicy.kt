package dev.junta.firmamobile.signing

import java.security.PrivateKey
import java.security.Provider
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.RSAPrivateKey
import org.bouncycastle.cert.X509CertificateHolder

internal fun SigningAlgorithm.ecAlgorithm(): SoftwareEcSignatureAlgorithm? = when (this) {
    SigningAlgorithm.SHA256_WITH_ECDSA -> SoftwareEcSignatureAlgorithm.P256_SHA256
    SigningAlgorithm.SHA384_WITH_ECDSA -> SoftwareEcSignatureAlgorithm.P384_SHA384
    SigningAlgorithm.SHA512_WITH_ECDSA -> SoftwareEcSignatureAlgorithm.P521_SHA512
    else -> null
}

internal fun SigningAlgorithm.acceptsCertificate(certificate: X509Certificate): Boolean = runCatching {
    val ec = ecAlgorithm()
    if (ec == null) {
        certificate.publicKey.algorithm.equals("RSA", true)
    } else {
        SoftwareEcCurvePolicy.publicSpec(certificate, SoftwareEcCurvePolicy.parameters(ec)) != null &&
            ec.hasNamedDomain(certificate)
    }
}.getOrDefault(false)

private fun SoftwareEcSignatureAlgorithm.hasNamedDomain(certificate: X509Certificate): Boolean {
    val encoded = certificate.encoded
    if (encoded.size !in 1..SoftwareEcCadesLimits.MAX_CERTIFICATE_BYTES) return false
    val snapshot = encoded.copyOf()
    return try {
        SoftwareEcCadesDerGate.requireBoundedTree(snapshot)
        matchesNamedKey(X509CertificateHolder(snapshot).subjectPublicKeyInfo.algorithm)
    } finally {
        snapshot.fill(0)
    }
}

internal fun SigningAlgorithm.acceptsPrivateKey(key: PrivateKey): Boolean = runCatching {
    val ec = ecAlgorithm()
    if (ec == null) {
        key.algorithm.equals("RSA", true)
    } else {
        SoftwareEcCurvePolicy.acceptsHandle(key, SoftwareEcCurvePolicy.parameters(ec))
    }
}.getOrDefault(false)

/** Software RSAPrivateKey (including non-exportable wrappers exposing modulus/exponent) and
 * software EC keys use bundled BC without reading key.encoded; opaque hardware handles
 * (!is RSAPrivateKey, or EC without software format) use delayed JCA provider selection. */
internal fun signingSignature(
    key: PrivateKey,
    algorithm: String,
    softwareProvider: Provider = BundledBouncyCastle.provider,
): Signature =
    if (key is RSAPrivateKey || (key is ECPrivateKey && key.format != null)) {
        Signature.getInstance(algorithm, softwareProvider)
    } else Signature.getInstance(algorithm)

private const val IDENTITY_NONCE_BYTES = 32
private val identityProofLabel = "FirmaMobile identity proof v1:".toByteArray(Charsets.US_ASCII)

/** Identity proof is over a fresh random challenge, never the requested document.
 * The same proof is used for opaque keys whose public point cannot be derived. */
internal fun SigningAlgorithm.provesEcIdentity(key: PrivateKey, certificate: X509Certificate): Boolean {
    val ec = ecAlgorithm()
    if (ec == null || !acceptsPrivateKey(key) || !acceptsCertificate(certificate)) return false
    val challenge = ByteArray(identityProofLabel.size + IDENTITY_NONCE_BYTES)
    var proof: ByteArray? = null
    return try {
        val random = SecureRandom()
        random.nextBytes(challenge)
        identityProofLabel.copyInto(challenge)
        val generated = signingSignature(key, jcaName()).run {
            initSign(key, random)
            update(challenge)
            sign()
        }
        proof = generated
        ec.acceptsDerSignature(generated) && Signature.getInstance(jcaName()).run {
            initVerify(certificate.publicKey)
            update(challenge)
            verify(generated)
        }
    } catch (_: Exception) {
        false
    } finally {
        challenge.fill(0)
        proof?.fill(0)
    }
}
