package dev.junta.firmamobile.cadesengine

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.BouncyCastleCadesSigner
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.LocalSignatureError
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_CONTENT_BYTES
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import java.time.Clock

internal enum class CadesPackaging { ATTACHED, DETACHED }

/**
 * All-or-nothing integrity. A plain CMS signer may not bind its certificate with ESSCertIDv2;
 * adding a CAdES signer never upgrades the original. No chain, revocation, time or legal trust.
 */
internal data class CadesVerification(
    val integrity: OfflineCmsResult,
    val packaging: CadesPackaging? = null,
    val signingCertificateV2Count: Int = 0,
)

internal enum class CadesFailure {
    ORIGINAL_REQUIRED,
    INVALID,
    UNSUPPORTED,
    LIMIT_EXCEEDED,
    ALREADY_SIGNED,
    CERTIFICATE_OR_ALGORITHM,
    SIGNATURE_FAILED,
}

internal sealed interface CadesWrite {
    /** The recipient owns the closeable DER output. No reference to the caller's document is retained. */
    class Signed(val signature: LocalSignature) : CadesWrite
    data class Refused(val reason: CadesFailure) : CadesWrite
}

/**
 * Blocking local operation on document bytes, not a digest or a portal request. Call only after
 * consent, off the UI thread. The app's existing key gate and one-shot signing primitive are used.
 */
internal class CadesEngine(private val clock: Clock = Clock.systemUTC()) {
    fun verify(encoded: ByteArray, detachedContent: ByteArray? = null): CadesVerification =
        withVerifiedCms(encoded, detachedContent, { CadesVerification(it) }) { cms, _ ->
            val bound = cms.signerInfos.signers.count { it.hasCertificateV2() }
            CadesVerification(
                OfflineCmsResult(OfflineCmsStatus.VERIFIED, cms.signerInfos.size()),
                if (detachedContent == null) CadesPackaging.ATTACHED else CadesPackaging.DETACHED,
                bound,
            )
        }

    fun sign(
        content: ByteArray,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
        packaging: CadesPackaging,
    ): CadesWrite {
        if (content.size > OFFLINE_CMS_MAX_CONTENT_BYTES) return CadesWrite.Refused(CadesFailure.LIMIT_EXCEEDED)
        val snapshot = content.copyOf()
        return try {
            write(CadesApproval(snapshot, packaging), identity, algorithm)
        } finally {
            snapshot.fill(0)
        }
    }

    /** Each approval signs the verified file. Never infer an absent original from a previous digest. */
    fun cosign(
        encoded: ByteArray,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
        detachedContent: ByteArray? = null,
    ): CadesWrite =
        withVerifiedCms(encoded, detachedContent, ::rejectHistory) { previous, content ->
            val packaging = if (detachedContent == null) CadesPackaging.ATTACHED else CadesPackaging.DETACHED
            write(CadesApproval(content, packaging, previous), identity, algorithm)
        }

    private fun write(
        approval: CadesApproval,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
    ): CadesWrite {
        return try {
            val frozen = Clock.fixed(clock.instant(), clock.zone)
            val refusal = approval.refusal(identity, algorithm, frozen.instant())
            if (refusal != null) CadesWrite.Refused(refusal) else signApproved(approval, identity, algorithm, frozen)
        } catch (_: Exception) {
            CadesWrite.Refused(CadesFailure.SIGNATURE_FAILED)
        }
    }

    private fun signApproved(
        approval: CadesApproval,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
        frozen: Clock,
    ): CadesWrite {
        val signer = BouncyCastleCadesSigner(maxInputBytes = OFFLINE_CMS_MAX_CONTENT_BYTES, clock = frozen)
        return when (val result = signer.signDetached(approval.content, identity, algorithm)) {
            is LocalSignatureResult.Success -> result.signature.use { signature ->
                signature.withBytes { approval.seal(it, identity.certificate) }
            }
            is LocalSignatureResult.Failure -> rejectOperation(result.error)
        }
    }

    private fun rejectOperation(error: LocalSignatureError) = CadesWrite.Refused(
        when (error) {
            LocalSignatureError.INPUT_TOO_LARGE, LocalSignatureError.OUTPUT_TOO_LARGE -> CadesFailure.LIMIT_EXCEEDED
            LocalSignatureError.UNSUPPORTED_KEY -> CadesFailure.CERTIFICATE_OR_ALGORITHM
            LocalSignatureError.SIGNATURE_FAILED -> CadesFailure.SIGNATURE_FAILED
        },
    )

    private fun rejectHistory(result: OfflineCmsResult) = CadesWrite.Refused(
        when (result.status) {
            OfflineCmsStatus.DETACHED_CONTENT_REQUIRED -> CadesFailure.ORIGINAL_REQUIRED
            OfflineCmsStatus.INVALID -> CadesFailure.INVALID
            OfflineCmsStatus.LIMIT_EXCEEDED -> CadesFailure.LIMIT_EXCEEDED
            OfflineCmsStatus.UNSUPPORTED -> CadesFailure.UNSUPPORTED
            OfflineCmsStatus.VERIFIED -> error("Successful result is not a refusal")
        },
    )
}
