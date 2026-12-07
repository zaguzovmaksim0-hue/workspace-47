package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.KeystorePlacement
import dev.junta.firmamobile.certificate.KeystoreRsaSigning
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.PrivateKey
import java.security.Provider
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.operator.ContentSigner
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/** CMS signer for a compatible identity; unsupported keys fail closed. */
internal fun UnlockedIdentity.rsaContentSigner(
    algorithm: SigningAlgorithm,
    provider: Provider,
    secureRandom: SecureRandom,
): ContentSigner? {
    if (!algorithm.acceptsCertificate(certificate)) return null
    val placement = keystorePlacement
    return withPrivateKey { privateKey ->
        when {
            !algorithm.acceptsPrivateKey(privateKey) -> null
            algorithm.ecAlgorithm() != null -> VerifiedEcContentSigner(privateKey, certificate, algorithm, secureRandom)
            // StrongBox may lack the requested digest; KeystoreRsaSigning picks
            // the DigestInfo route once, without a retry (ADR 0005).
            placement != null -> KeystoreContentSigner(privateKey, algorithm, placement)
            else -> JcaContentSignerBuilder(algorithm.jcaName())
                .apply {
                    // Software keys use the isolated bundled provider.
                    // Opaque KeyChain/Keystore handles must stay with
                    // their JCA provider; never export or retry them.
                    if (privateKey is RSAPrivateKey) setProvider(provider)
                }
                .setSecureRandom(secureRandom)
                .build(privateKey)
        }
    }
}

private class KeystoreContentSigner(
    private val key: PrivateKey,
    private val algorithm: SigningAlgorithm,
    private val placement: KeystorePlacement,
) : ContentSigner {
    private val signedAttributes = ByteArrayOutputStream()

    override fun getAlgorithmIdentifier(): AlgorithmIdentifier =
        DefaultSignatureAlgorithmIdentifierFinder().find(algorithm.jcaName())

    override fun getOutputStream(): OutputStream = signedAttributes

    override fun getSignature(): ByteArray {
        val data = signedAttributes.toByteArray()
        signedAttributes.reset()
        return try {
            KeystoreRsaSigning.sign(key, algorithm, data, placement)
        } finally {
            data.fill(0)
        }
    }
}

/** CMS signed attributes are signed once by the key's own provider and verified
 * against the paired certificate before the signature is returned to CMS. */
private class VerifiedEcContentSigner(
    private val key: PrivateKey,
    private val certificate: X509Certificate,
    private val algorithm: SigningAlgorithm,
    private val random: SecureRandom,
) : ContentSigner {
    private val attributes = ByteArrayOutputStream()

    override fun getAlgorithmIdentifier(): AlgorithmIdentifier =
        DefaultSignatureAlgorithmIdentifierFinder().find(algorithm.jcaName())

    override fun getOutputStream(): OutputStream = attributes

    override fun getSignature(): ByteArray {
        val data = attributes.toByteArray()
        attributes.reset()
        var signature: ByteArray? = null
        return try {
            val value = signingSignature(key, algorithm.jcaName()).run {
                initSign(key, random)
                update(data)
                sign()
            }
            signature = value
            check(Signature.getInstance(algorithm.jcaName()).run {
                initVerify(certificate.publicKey)
                update(data)
                verify(value)
            })
            signature = null
            value
        } finally {
            data.fill(0)
            signature?.fill(0)
        }
    }
}
