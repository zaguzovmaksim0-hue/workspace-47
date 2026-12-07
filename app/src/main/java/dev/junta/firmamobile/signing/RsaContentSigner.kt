package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.KeystoreRsaSigning
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.io.IOException
import java.io.OutputStream
import java.security.Provider
import java.security.SecureRandom
import java.security.Signature
import java.security.SignatureException
import java.security.cert.X509Certificate
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.operator.ContentSigner
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder

/** A one-shot CMS signer. The actual operation, not just setup, is gated by the identity. */
internal fun UnlockedIdentity.rsaContentSigner(
    algorithm: SigningAlgorithm,
    provider: Provider,
    secureRandom: SecureRandom,
): ContentSigner? {
    if (!algorithm.acceptsCertificate(certificate) || !withPrivateKey(algorithm::acceptsPrivateKey)) return null
    return PairedCmsContentSigner(algorithm, certificate) { attributes ->
        withPrivateKey { key ->
            val placement = keystorePlacement
            if (placement != null && algorithm.ecAlgorithm() == null) {
                // One hardware operation; StrongBox may require the explicit DigestInfo route.
                KeystoreRsaSigning.sign(key, algorithm, attributes, placement)
            } else {
                // Do not export opaque keys, select a second provider or retry a refusal.
                signingSignature(key, algorithm.jcaName(), provider).run {
                    initSign(key, secureRandom)
                    update(attributes)
                    sign()
                }
            }
        }
    }
}

private class PairedCmsContentSigner(
    private val algorithm: SigningAlgorithm,
    private val certificate: X509Certificate,
    private val sign: (ByteArray) -> ByteArray,
) : ContentSigner {
    private val attributes = CmsSigningAttributes()

    override fun getAlgorithmIdentifier(): AlgorithmIdentifier =
        DefaultSignatureAlgorithmIdentifierFinder().find(algorithm.jcaName())

    override fun getOutputStream(): OutputStream = attributes

    override fun getSignature(): ByteArray = attributes.consume { data ->
        var unpublished: ByteArray? = null
        try {
            val value = sign(data)
            unpublished = value
            check(algorithm.ecAlgorithm()?.acceptsDerSignature(value) != false)
            check(Signature.getInstance(algorithm.jcaName()).run {
                initVerify(certificate.publicKey)
                update(data)
                verify(value)
            })
            unpublished = null
            value
        } catch (_: Exception) {
            throw SignatureException("CMS signing failed")
        } finally {
            unpublished?.fill(0)
        }
    }
}

/** Only generated CMS signed attributes are buffered here, not the document.
 * The largest optional policy qualifier is 2 KiB. No growing stream retains old copies. */
internal class CmsSigningAttributes : OutputStream() {
    private var storage: ByteArray? = ByteArray(CAPACITY)
    private var size = 0

    @Synchronized
    override fun write(value: Int) {
        val buffer = reserve(1)
        buffer[size++] = value.toByte()
    }

    @Synchronized
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (offset !in 0..bytes.size || length !in 0..(bytes.size - offset)) {
            discard()
            throw IndexOutOfBoundsException("Invalid CMS attribute slice")
        }
        bytes.copyInto(reserve(length), size, offset, offset + length)
        size += length
    }

    fun <T> consume(action: (ByteArray) -> T): T {
        val exact = take()
        return try { action(exact) } finally { exact.fill(0) }
    }

    @Synchronized
    private fun take(): ByteArray {
        val buffer = checkNotNull(storage)
        storage = null
        return try { buffer.copyOf(size) } finally { buffer.fill(0) }
    }

    private fun reserve(count: Int): ByteArray {
        val buffer = checkNotNull(storage)
        if (count > buffer.size - size) {
            discard()
            throw IOException("CMS signed attributes exceed the size limit")
        }
        return buffer
    }

    private fun discard() {
        storage?.fill(0)
        storage = null
    }

    private companion object {
        const val CAPACITY = 16_384
    }
}
