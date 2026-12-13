package dev.junta.firmamobile.cosign

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.UUID

/** Opaque local identifiers. The same person acting for a different profile is not interchangeable. */
internal data class CosignActor(val person: UUID, val profile: UUID) {
    init {
        require(person != UUID(0, 0) && profile != UUID(0, 0))
    }

    override fun toString() = "CosignActor(redacted)"
}

internal enum class CosignRole { SPOUSE, DIRECTOR, ADVISER, OTHER }

/**
 * The caller must independently establish who controls the pinned receipt key and for which profile.
 * Verification proves possession of that key, not authority to represent a person or company.
 */
internal class CosignSigner(val actor: CosignActor, val role: CosignRole, receiptKey: PublicKey) {
    private val key = pin(receiptKey)
    internal val modulus: BigInteger get() = key.modulus
    internal val fingerprint = sha256(key.encoded).toHexString()

    internal fun checkReceipt(payload: ByteArray, signature: ByteArray): ByteArray? {
        val expectedSize = (modulus.bitLength() + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS
        if (signature.size != expectedSize) return null
        val copy = signature.copyOf()
        return try {
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(key)
            verifier.update(payload)
            if (verifier.verify(copy)) sha256(copy) else null
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private companion object {
        const val MIN_RSA_BITS = 2048
        const val MAX_RSA_BITS = 8192
        const val MAX_EXPONENT_BITS = 31

        /** Retain only an independently constructed public key, never the caller's key object. */
        fun pin(source: PublicKey): RSAPublicKey {
            require(source is RSAPublicKey && source.algorithm == "RSA")
            val modulus = source.modulus
            val exponent = source.publicExponent
            require(modulus.bitLength() in MIN_RSA_BITS..MAX_RSA_BITS && modulus.signum() > 0 && modulus.testBit(0))
            require(exponent >= RSAKeyGenParameterSpec.F4 && exponent.bitLength() <= MAX_EXPONENT_BITS)
            require(exponent.testBit(0))
            return KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent)) as RSAPublicKey
        }
    }
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
