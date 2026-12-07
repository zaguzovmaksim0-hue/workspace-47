package dev.junta.firmamobile.signing

import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.RSAPrivateKey
import java.security.cert.X509Certificate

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
        SoftwareEcCurvePolicy.publicSpec(certificate, SoftwareEcCurvePolicy.parameters(ec)) != null
    }
}.getOrDefault(false)

internal fun SigningAlgorithm.acceptsPrivateKey(key: PrivateKey): Boolean = runCatching {
    val ec = ecAlgorithm()
    if (ec == null) {
        key.algorithm.equals("RSA", true)
    } else {
        SoftwareEcCurvePolicy.acceptsHandle(key, SoftwareEcCurvePolicy.parameters(ec))
    }
}.getOrDefault(false)

/** Opaque EC keys stay with JCA delayed provider selection. Never export or retry. */
internal fun signingSignature(key: PrivateKey, algorithm: String): Signature =
    if (key is RSAPrivateKey || key is ECPrivateKey && key.format != null) {
        Signature.getInstance(algorithm, BundledBouncyCastle.provider)
    } else Signature.getInstance(algorithm)

private const val IDENTITY_NONCE_BYTES = 32

/** Identity proof is over a fresh random challenge, never the requested document.
 * The same proof is used for opaque keys whose public point cannot be derived. */
internal fun SigningAlgorithm.provesEcIdentity(key: PrivateKey, certificate: X509Certificate): Boolean {
    val random = SecureRandom()
    val nonce = ByteArray(IDENTITY_NONCE_BYTES).also(random::nextBytes)
    val challenge = "FirmaMobile identity proof v1:".toByteArray(Charsets.US_ASCII) + nonce
    nonce.fill(0)
    var proof: ByteArray? = null
    return try {
        val generated = signingSignature(key, jcaName()).run {
            initSign(key, random)
            update(challenge)
            sign()
        }
        proof = generated
        Signature.getInstance(jcaName()).run {
            initVerify(certificate.publicKey)
            update(challenge)
            verify(generated)
        }
    } finally {
        challenge.fill(0)
        proof?.fill(0)
    }
}
