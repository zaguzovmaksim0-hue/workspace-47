package dev.junta.firmamobile.cosign

internal enum class CosignMode { SERIAL, PARALLEL }
internal enum class CosignState { READY, WAITING, RECORDED, CANCELLED }
internal enum class CosignFailure { VERSION, CONTENT, UNKNOWN_ACTOR, WAITING, DUPLICATE, CANCELLED, BAD_RECEIPT }

internal data class CosignProgress(val actor: CosignActor, val role: CosignRole, val state: CosignState)

internal sealed interface CosignResult {
    /** External signing input, freshly allocated. A modified copy will not verify. */
    class Ready(val payload: ByteArray) : CosignResult
    data class Rejected(val reason: CosignFailure) : CosignResult
    data object Recorded : CosignResult
}

/**
 * In-memory tracker for detached acknowledgements of one immutable document. Pass freshly read original
 * bytes on each operation and run off the UI thread. Does not sign, submit, validate an embedded signature,
 * or establish certificate trust. Completion means only that all pinned keys signed their own receipts.
 */
internal class CosignRoute(
    private val mode: CosignMode,
    participants: List<CosignSigner>,
    version: Long,
    document: ByteArray
) {
    private val signers = roster(participants)
    private val original = CosignDocument(version, document)
    private val binding = original.binding(mode, signers)
    private val lock = Any()
    private val recorded = mutableMapOf<CosignActor, String>()
    private var cancelled = false

    val isComplete: Boolean get() = synchronized(lock) { recorded.size == signers.size }

    fun progress(): List<CosignProgress> = synchronized(lock) {
        signers.mapIndexed { index, signer -> CosignProgress(signer.actor, signer.role, state(index)) }
    }

    fun cancel(): Boolean = synchronized(lock) {
        val active = !cancelled && recorded.size < signers.size
        if (active) cancelled = true
        active
    }

    fun challenge(actor: CosignActor, version: Long, document: ByteArray): CosignResult {
        val mismatch = original.mismatch(version, document)
        if (mismatch != null) return CosignResult.Rejected(mismatch)
        val index = signers.indexOfFirst { it.actor == actor }
        return synchronized(lock) {
            rejection(index) ?: CosignResult.Ready(payload(index))
        }
    }

    /** Verification is outside the lock. Recheck eligibility before claiming the step exactly once. */
    fun record(actor: CosignActor, version: Long, document: ByteArray, signature: ByteArray): CosignResult {
        val request = challenge(actor, version, document)
        if (request !is CosignResult.Ready) return request
        val index = signers.indexOfFirst { it.actor == actor }
        val fingerprint = signers[index].checkReceipt(request.payload, signature)
        return synchronized(lock) {
            rejection(index) ?: when (fingerprint) {
                null -> CosignResult.Rejected(CosignFailure.BAD_RECEIPT)
                else -> {
                    recorded[actor] = fingerprint.toHexString()
                    CosignResult.Recorded
                }
            }
        }
    }

    private fun state(index: Int) = when {
        signers[index].actor in recorded -> CosignState.RECORDED
        cancelled -> CosignState.CANCELLED
        mode == CosignMode.SERIAL && index != recorded.size -> CosignState.WAITING
        else -> CosignState.READY
    }

    private fun rejection(index: Int): CosignResult.Rejected? {
        if (index < 0) return CosignResult.Rejected(CosignFailure.UNKNOWN_ACTOR)
        return when (state(index)) {
            CosignState.WAITING -> CosignResult.Rejected(CosignFailure.WAITING)
            CosignState.CANCELLED -> CosignResult.Rejected(CosignFailure.CANCELLED)
            CosignState.RECORDED -> CosignResult.Rejected(CosignFailure.DUPLICATE)
            CosignState.READY -> null
        }
    }

    private fun payload(index: Int): ByteArray {
        val signer = signers[index]
        val previous = if (mode == CosignMode.SERIAL && index > 0) {
            recorded.getValue(signers[index - 1].actor)
        } else {
            "none"
        }
        return buildString {
            append(binding)
            append("step:${index + 1}\n")
            append("actor:${signer.actor.person}\nprofile:${signer.actor.profile}\n")
            append("role:${signer.role.name}\n")
            append("previous:$previous\n")
        }.toByteArray(Charsets.US_ASCII)
    }

    private companion object {
        const val MIN_SIGNERS = 2
        const val MAX_SIGNERS = 32

        fun roster(participants: List<CosignSigner>): List<CosignSigner> {
            require(participants.size in MIN_SIGNERS..MAX_SIGNERS)
            val copy = participants.toList()
            require(copy.distinctBy { it.actor.person }.size == copy.size)
            require(copy.distinctBy { it.modulus }.size == copy.size)
            return copy
        }
    }
}
