package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.KeystoreRsaSigning
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.security.SecureRandom
import java.security.Signature

enum class LocalSignatureError {
    INPUT_TOO_LARGE,
    OUTPUT_TOO_LARGE,
    UNSUPPORTED_KEY,
    SIGNATURE_FAILED,
}

sealed interface LocalSignatureResult {
    data class Success(val signature: LocalSignature) : LocalSignatureResult

    data class Failure(val error: LocalSignatureError) : LocalSignatureResult
}

interface LocalSignatureEngine {
    fun sign(
        input: ByteArray,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
    ): LocalSignatureResult
}

class JcaLocalSignatureEngine internal constructor(
    private val maxInputBytes: Int = MAX_INPUT_BYTES,
    private val maxOutputBytes: Int = MAX_OUTPUT_BYTES,
    private val secureRandom: SecureRandom = SecureRandom(),
    private val signatureObserver: SensitiveSignatureCopyObserver =
        SensitiveSignatureCopyObserver {},
) : LocalSignatureEngine {
    init {
        require(maxInputBytes > 0)
        require(maxOutputBytes > 0)
    }

    override fun sign(
        input: ByteArray,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
    ): LocalSignatureResult {
        if (input.size > maxInputBytes) {
            return LocalSignatureResult.Failure(LocalSignatureError.INPUT_TOO_LARGE)
        }

        if (!algorithm.acceptsCertificate(identity.certificate)) {
            return LocalSignatureResult.Failure(LocalSignatureError.UNSUPPORTED_KEY)
        }
        val inputCopy = input.copyOf()
        var generatedSignature: ByteArray? = null
        return try {
            val jcaAlgorithm = algorithm.jcaName()
            val placement = identity.keystorePlacement
            val signatureBytes = identity.withPrivateKey { privateKey ->
                if (!algorithm.acceptsPrivateKey(privateKey)) {
                    null
                } else if (placement != null && algorithm.ecAlgorithm() == null) {
                    KeystoreRsaSigning.sign(privateKey, algorithm, inputCopy, placement)
                } else {
                    signingSignature(privateKey, jcaAlgorithm).run {
                        initSign(privateKey, secureRandom)
                        update(inputCopy)
                        sign()
                    }
                }
            } ?: return LocalSignatureResult.Failure(LocalSignatureError.UNSUPPORTED_KEY)
            generatedSignature = signatureBytes
            if (signatureBytes.size > maxOutputBytes) {
                return LocalSignatureResult.Failure(LocalSignatureError.OUTPUT_TOO_LARGE)
            }
            if (!verify(algorithm, inputCopy, signatureBytes, identity)) {
                return LocalSignatureResult.Failure(LocalSignatureError.SIGNATURE_FAILED)
            }
            generatedSignature = null
            LocalSignatureResult.Success(
                LocalSignature(signatureBytes, signatureObserver),
            )
        } catch (_: Exception) {
            LocalSignatureResult.Failure(LocalSignatureError.SIGNATURE_FAILED)
        } finally {
            inputCopy.fill(0)
            generatedSignature?.fill(0)
        }
    }

    private fun verify(
        algorithm: SigningAlgorithm,
        input: ByteArray,
        signatureBytes: ByteArray,
        identity: UnlockedIdentity,
    ): Boolean = algorithm.ecAlgorithm()?.acceptsDerSignature(signatureBytes) != false &&
        Signature.getInstance(algorithm.jcaName()).run {
            initVerify(identity.certificate.publicKey)
            update(input)
            verify(signatureBytes)
        }

    companion object {
        const val MAX_INPUT_BYTES = 524_288
        const val MAX_OUTPUT_BYTES = 2_097_152
    }
}

internal fun SigningAlgorithm.jcaName(): String = when (this) {
    SigningAlgorithm.SHA1_WITH_RSA -> "SHA1withRSA"
    SigningAlgorithm.SHA256_WITH_RSA -> "SHA256withRSA"
    SigningAlgorithm.SHA256_WITH_ECDSA -> "SHA256withECDSA"
    SigningAlgorithm.SHA384_WITH_RSA -> "SHA384withRSA"
    SigningAlgorithm.SHA384_WITH_ECDSA -> "SHA384withECDSA"
    SigningAlgorithm.SHA512_WITH_RSA -> "SHA512withRSA"
    SigningAlgorithm.SHA512_WITH_ECDSA -> "SHA512withECDSA"
}
