package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.verification.OfflineDocumentVerification

internal enum class OfflineVerificationOutcome {
    VERIFIED,
    INVALID,
    UNSUPPORTED,
    LIMIT_EXCEEDED,
    DETACHED_CONTENT_REQUIRED,
    READ_FAILED,
}

/** Only bounded display values. Never put a source, URI, bytes or exception here. */
internal data class OfflineVerificationState(
    val cmsSelected: Boolean = false,
    val originalSelected: Boolean = false,
    val picking: OfflineInputKind? = null,
    val busy: Boolean = false,
    val outcome: OfflineVerificationOutcome? = null,
    val verifiedSigners: Int = 0,
    val document: OfflineDocumentVerification? = null,
    val verdictGeneration: Long = 0L,
    val evidence: OfflineEvidence? = null,
    val pdfOriginalConflict: Boolean = false,
) {
    val needsOriginalRemoval: Boolean
        get() = pdfOriginalConflict && originalSelected &&
            outcome == OfflineVerificationOutcome.INVALID && document == null
    val canVerify: Boolean get() = cmsSelected && !busy && picking == null && !needsOriginalRemoval
    val hasSelection: Boolean get() = cmsSelected || originalSelected
}

internal data class OfflineSelection(val generation: Long, val kind: OfflineInputKind)

internal data class OfflineVerificationCompletion(
    val outcome: OfflineVerificationOutcome,
    val verifiedSigners: Int = 0,
    val document: OfflineDocumentVerification? = null,
    val pdfOriginalConflict: Boolean = false,
) {
    init {
        // An input mismatch is never a cryptographic result, even for a well-formed PDF.
        if (pdfOriginalConflict) {
            require(outcome == OfflineVerificationOutcome.INVALID && verifiedSigners == 0 && document == null)
        }
    }
}
