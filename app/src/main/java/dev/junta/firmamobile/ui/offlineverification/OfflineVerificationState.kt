package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.verification.OfflineDocumentVerification
import dev.junta.firmamobile.verification.OfflineDocumentSignature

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
    val cmsSigners: List<OfflineDocumentSignature> = emptyList(),
) {
    val canVerify: Boolean get() = cmsSelected && !busy && picking == null
    val hasSelection: Boolean get() = cmsSelected || originalSelected
}

internal data class OfflineSelection(val generation: Long, val kind: OfflineInputKind)

internal data class OfflineVerificationCompletion(
    val outcome: OfflineVerificationOutcome,
    val verifiedSigners: Int = 0,
    val document: OfflineDocumentVerification? = null,
    val cmsSigners: List<OfflineDocumentSignature> = emptyList(),
)

/** A negative aggregate may show checked individual signers, but never a wholly positive list. */
internal fun visibleCmsSigners(
    outcome: OfflineVerificationOutcome,
    count: Int,
    signers: List<OfflineDocumentSignature>,
): List<OfflineDocumentSignature> {
    if (signers.size !in 1..MAX_VISIBLE_CMS_SIGNERS || signers.any { it.laterChanges }) return emptyList()
    val coherent = when (outcome) {
        OfflineVerificationOutcome.VERIFIED -> count == signers.size && signers.all { it.verified }
        OfflineVerificationOutcome.INVALID -> count == 0 && signers.any { !it.verified }
        else -> false
    }
    return if (coherent) signers else emptyList()
}

private const val MAX_VISIBLE_CMS_SIGNERS = 8
