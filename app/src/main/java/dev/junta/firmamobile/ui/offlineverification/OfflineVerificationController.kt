package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.docintel.OfficialPdfSource
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.io.Closeable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ephemeral dialog owner. All entrypoints are confined to the UI/scope thread. */
internal class OfflineVerificationController(
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onTerminal: (LocalOutcome) -> Unit = {},
    private val verifyCms: (ByteArray, ByteArray?) -> OfflineCmsResult = OfflineCmsVerifier::verify,
) : Closeable {
    private val mutableState = MutableStateFlow(OfflineVerificationState())
    val state: StateFlow<OfflineVerificationState> = mutableState.asStateFlow()
    private var cms: OfflineDocumentSource? = null
    private var original: OfflineDocumentSource? = null
    private val committedInputs: OfflineVerificationState
        get() = OfflineVerificationState(
            cmsSelected = cms != null,
            originalSelected = original != null,
            verdictGeneration = state.value.verdictGeneration,
        )
    private var operation: Job? = null
    private var generation = 0L
    private var activeGeneration: Long? = null
    private var closed = false

    /** No source or bytes in state. An old result cannot borrow the next selection. */
    val currentPdfSource: OfficialPdfSource?
        get() {
            val verdict = state.value
            val selected = cms
            if (selected == null || !verdict.canVerify || verdict.document == null) return null
            return OfficialPdfSource {
                check(state.value === verdict)
                selected.open().stream
            }
        }

    fun beginSelection(kind: OfflineInputKind): OfflineSelection? {
        if (closed) return null
        invalidate()
        // A picker is a transaction: only a successful replacement changes the committed inputs.
        mutableState.value = state.value.copy(picking = kind, busy = false)
        return OfflineSelection(generation, kind)
    }

    fun completeSelection(token: OfflineSelection, source: OfflineDocumentSource?) {
        if (!ownsSelection(token)) return
        if (source == null) {
            mutableState.value = state.value.copy(picking = null)
            return
        }
        when (token.kind) {
            OfflineInputKind.CMS -> cms = source
            OfflineInputKind.ORIGINAL -> original = source
        }
        mutableState.value = committedInputs
    }

    /** True only for the current picker, so stale launch failures cannot show a notice. */
    fun selectionFailed(token: OfflineSelection): Boolean {
        if (!ownsSelection(token)) return false
        completeSelection(token, null)
        return true
    }

    /** Explicit reset: revoke the picker/verify ticket and verdict, even if no original is committed. */
    fun clearOriginal() {
        if (closed) return
        invalidate()
        original = null
        mutableState.value = committedInputs
    }

    fun verify() {
        if (closed || !state.value.canVerify) return
        val cmsSource = cms ?: return
        val originalSource = original
        invalidate()
        val ticket = generation
        activeGeneration = ticket // Only an accepted explicit Verify owns a terminal callback.
        mutableState.value = committedInputs.copy(busy = true)
        operation = scope.launch {
            var evidence: OfflineEvidence? = null
            val result = withContext(workerDispatcher) {
                OfflineVerificationWorker.inspect(cmsSource, originalSource, verifyCms = verifyCms) { evidence = it }
            }
            if (!closed && ticket == generation && activeGeneration == ticket) {
                activeGeneration = null
                mutableState.value = state.value.copy(
                    busy = false,
                    outcome = result.outcome,
                    verifiedSigners = result.verifiedSigners,
                    document = result.document,
                    evidence = evidence.takeIf { result.outcome == OfflineVerificationOutcome.VERIFIED },
                    pdfOriginalConflict = result.pdfOriginalConflict,
                    // A new accepted verdict is distinct even when every display value is identical.
                    verdictGeneration = state.value.verdictGeneration + 1,
                )
                notifyTerminal(if (result.outcome == OfflineVerificationOutcome.VERIFIED) {
                    LocalOutcome.COMPLETED
                } else {
                    LocalOutcome.FAILED
                })
            }
        }
    }

    fun cancel() {
        if (closed) return
        invalidate()
        cms = null
        original = null
        mutableState.value = committedInputs
    }

    override fun close() {
        cancel()
        closed = true
        // The display generation belongs only to this live dialog session.
        mutableState.value = OfflineVerificationState()
    }

    private fun invalidate() {
        val cancelledVerify = activeGeneration != null
        activeGeneration = null
        generation++
        operation?.cancel()
        operation = null
        if (cancelledVerify) notifyTerminal(LocalOutcome.CANCELLED)
    }

    private fun notifyTerminal(outcome: LocalOutcome) {
        // Best-effort typed metadata only; even a failing journal cannot change verification or cancellation.
        runCatching { onTerminal(outcome) }
    }

    private fun ownsSelection(token: OfflineSelection): Boolean =
        !closed && token.generation == generation && state.value.picking == token.kind
}
