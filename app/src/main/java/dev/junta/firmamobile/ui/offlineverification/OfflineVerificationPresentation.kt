package dev.junta.firmamobile.ui.offlineverification

import androidx.annotation.StringRes
import dev.junta.firmamobile.R
import dev.junta.firmamobile.verification.OfflineDocumentVerification

private const val MAX_PRESENTED_SIGNERS = 8

internal data class OfflinePdfSignerCount(val verified: Int, val total: Int)

/** Pure UI projection: never upgrades the worker verdict, even if individual revisions verify. */
internal class OfflineVerificationPresentation private constructor(
    val nextStep: OfflineVerificationOutcome,
    val cmsCount: Int?,
    val pdfCount: OfflinePdfSignerCount?,
    val document: OfflineDocumentVerification?,
    state: OfflineVerificationState,
) {
    val isPdf: Boolean = state.document != null
    val showUnsignedChanges: Boolean = state.document?.unsignedChanges == true
    private val originalSelected: Boolean = state.originalSelected
    val needsOriginalRemoval: Boolean = state.needsOriginalRemoval
    val tone: OfflineVerdictTone
        get() = if (needsOriginalRemoval) OfflineVerdictTone.NOT_CHECKED else OfflineVerdictTone.from(nextStep)
    val requiresOriginal: Boolean get() = tone == OfflineVerdictTone.ACTION_REQUIRED
    val positive: Boolean get() = nextStep == OfflineVerificationOutcome.VERIFIED

    @get:StringRes
    val scopeRes: Int get() = R.string.signature_verification_scope

    @get:StringRes
    val headlineRes: Int get() = when (nextStep) {
        OfflineVerificationOutcome.VERIFIED -> R.string.offline_verification_verified
        OfflineVerificationOutcome.INVALID -> if (needsOriginalRemoval) {
            R.string.offline_verification_pdf_only
        } else {
            R.string.signature_verification_invalid
        }
        OfflineVerificationOutcome.UNSUPPORTED -> R.string.signature_verification_unsupported
        OfflineVerificationOutcome.LIMIT_EXCEEDED -> R.string.signature_verification_limit_exceeded
        OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED -> R.string.offline_verification_detached_required
        OfflineVerificationOutcome.READ_FAILED -> R.string.offline_verification_read_failed
    }

    @get:StringRes
    val hintRes: Int get() = when (nextStep) {
        OfflineVerificationOutcome.VERIFIED -> R.string.astra10_verify_integrity_hint
        OfflineVerificationOutcome.INVALID -> when {
            needsOriginalRemoval -> R.string.offline_verification_pdf_remove
            originalSelected -> R.string.astra10_verify_original_hint
            else -> R.string.offline_verification_next_invalid
        }
        OfflineVerificationOutcome.UNSUPPORTED -> R.string.astra10_verify_format_hint
        OfflineVerificationOutcome.LIMIT_EXCEEDED -> R.string.astra10_verify_limits_hint
        OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED -> R.string.offline_verification_next_detached
        OfflineVerificationOutcome.READ_FAILED -> R.string.astra10_verify_read_hint
    }

    companion object {
        fun from(state: OfflineVerificationState): OfflineVerificationPresentation? {
            if (state.outcome == null && state.document == null) return null
            val document = state.document?.takeIf { it.signatures.size <= MAX_PRESENTED_SIGNERS }
            val count = document?.let {
                OfflinePdfSignerCount(it.signatures.count { signature -> signature.verified }, it.signatures.size)
            }
            val outcome = effectiveOutcome(state, document, count)
            return OfflineVerificationPresentation(
                nextStep = outcome,
                cmsCount = state.verifiedSigners.takeIf {
                    state.document == null && outcome == OfflineVerificationOutcome.VERIFIED
                },
                pdfCount = count,
                document = document,
                state = state,
            )
        }

        private fun effectiveOutcome(
            state: OfflineVerificationState,
            document: OfflineDocumentVerification?,
            count: OfflinePdfSignerCount?,
        ): OfflineVerificationOutcome {
            val outcome = state.outcome ?: OfflineVerificationOutcome.INVALID
            if (outcome != OfflineVerificationOutcome.VERIFIED) return outcome
            val coherent = if (state.document == null) {
                state.verifiedSigners in 1..MAX_PRESENTED_SIGNERS
            } else {
                document != null && count != null && coherentPdf(state.verifiedSigners, document, count)
            }
            return if (coherent) outcome else OfflineVerificationOutcome.INVALID
        }

        private fun coherentPdf(
            verifiedSigners: Int,
            document: OfflineDocumentVerification,
            count: OfflinePdfSignerCount,
        ): Boolean {
            val allVerified = count.total in 1..MAX_PRESENTED_SIGNERS && count.verified == count.total
            val currentRevisionCovered = !document.unsignedChanges &&
                document.signatures.lastOrNull()?.laterChanges == document.verifiedTrailingTimestampCoverage
            return allVerified && currentRevisionCovered && verifiedSigners == count.verified
        }
    }
}
