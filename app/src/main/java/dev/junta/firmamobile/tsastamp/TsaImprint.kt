package dev.junta.firmamobile.tsastamp

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.tsp.TimeStampRequestGenerator

private const val SHA256_BYTES = 32
private const val SHA384_BYTES = 48
private const val SHA512_BYTES = 64

internal enum class TsaHash(val jcaName: String, val oid: ASN1ObjectIdentifier, val byteCount: Int) {
    SHA256("SHA-256", NISTObjectIdentifiers.id_sha256, SHA256_BYTES),
    SHA384("SHA-384", NISTObjectIdentifiers.id_sha384, SHA384_BYTES),
    SHA512("SHA-512", NISTObjectIdentifiers.id_sha512, SHA512_BYTES),
}

/**
 * Immutable RFC 3161 §2.4.1 message imprint. Hash the exact bytes to be stamped, e.g. the signature
 * octets for a signature time-stamp. No document bytes are retained or included in the DER request.
 * Hashing and cryptographic operations belong on a worker thread. This module performs no transport.
 */
internal class TsaImprint private constructor(val hash: TsaHash, private val digest: ByteArray) {
    fun request(policyOid: String? = null): Request = Request(this, policyOid)

    /** For previously stored tokens only. This does not verify a challenge or establish freshness. */
    fun verifyArchivedToken(token: ByteArray): TsaCheck = TsaVerifier(this).token(token)

    internal fun matches(oid: ASN1ObjectIdentifier, candidate: ByteArray): Boolean =
        oid == hash.oid && MessageDigest.isEqual(digest, candidate)

    /** A new request gets a new nonce, but re-reading its DER does not change the pending challenge. */
    class Request internal constructor(private val imprint: TsaImprint, private val policyOid: String?) {
        // Fix the top bit above (not instead of) 128 random bits: always positive, never zero.
        private val nonce = BigInteger(NONCE_BITS, random).setBit(NONCE_BITS)
        private val der = TimeStampRequestGenerator().apply {
            setCertReq(true)
            policyOid?.let {
                require(it.length in 1..MAX_POLICY_CHARS)
                setReqPolicy(ASN1ObjectIdentifier(it))
            }
        }.generate(imprint.hash.oid, imprint.digest, nonce).encoded

        val encoded: ByteArray get() = der.copyOf()

        /** Check a bare CMS TimeStampToken against this exact request, including its nonce. */
        fun verifyToken(token: ByteArray): TsaCheck = TsaVerifier(imprint, nonce, policyOid).token(token)

        /** Check a TimeStampResp (application/timestamp-reply), including PKIStatusInfo. */
        fun verifyResponse(response: ByteArray): TsaCheck = TsaVerifier(imprint, nonce, policyOid).response(response)
    }

    companion object {
        private const val NONCE_BITS = 128
        private const val MAX_POLICY_CHARS = 128
        private val random by lazy { SecureRandom() }

        fun of(data: ByteArray, hash: TsaHash = TsaHash.SHA256): TsaImprint =
            TsaImprint(hash, MessageDigest.getInstance(hash.jcaName, BundledBouncyCastle.provider).digest(data))

        /** For callers that already streamed a large document through a digest. Never hashes it twice. */
        fun fromDigest(hash: TsaHash, digest: ByteArray): TsaImprint {
            require(digest.size == hash.byteCount)
            return TsaImprint(hash, digest.copyOf())
        }
    }
}
