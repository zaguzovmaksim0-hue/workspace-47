package dev.junta.firmamobile

import dev.junta.firmamobile.browser.BatchBridgeSigningRoutes
import dev.junta.firmamobile.browser.MelillaBatchBridgeRequest
import dev.junta.firmamobile.browser.MelillaBatchReplyChannel
import dev.junta.firmamobile.browser.MiniAppletBridgeRequest
import dev.junta.firmamobile.network.TunnelRouteEvent
import dev.junta.firmamobile.signing.BatchSigningCoordinator
import dev.junta.firmamobile.signing.BatchSigningReplySink
import dev.junta.firmamobile.signing.SigningCancelReason
import dev.junta.firmamobile.signing.SigningCoordinator
import dev.junta.firmamobile.signing.NormalizedBatchSigningRequest
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningPreparationResult
import dev.junta.firmamobile.signing.SigningReplySink
import dev.junta.firmamobile.signing.SigningUiState
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * One owner for both signing flows of a single Activity host. It is deliberately not a retained
 * ViewModel: signing must not survive the Activity, so the host creates it with its own scope and
 * closes it on destroy.
 */
internal class SigningOrchestrator(
    private val signingCoordinator: SigningCoordinator,
    private val batchSigningCoordinator: BatchSigningCoordinator,
    private val batchBridgeRoutes: BatchBridgeSigningRoutes,
    private val scope: CoroutineScope,
    private val externalAfirmaActive: () -> Boolean,
    private val recordMiniAppletStage: (MiniAppletBridgeRequest, String, SigningErrorCode?) -> Unit,
) : AutoCloseable {
    private var closed = false
    private val signingFlowOwnership = SigningOperationSlots { !closed && !externalAfirmaActive() }

    val ordinaryState: StateFlow<SigningUiState> get() = signingCoordinator.state
    val batchState: StateFlow<SigningUiState> get() = batchSigningCoordinator.state

    fun hasOwner(): Boolean = signingFlowOwnership.current() != null

    /** Callers pass both collected values so composition stays subscribed to both flows from Idle. */
    fun visibleState(ordinary: SigningUiState, batch: SigningUiState): SigningUiState {
        val owner = signingFlowOwnership.current() ?: return SigningUiState.Idle
        val state = if (owner.kind == SigningFlowKind.BATCH) batch else ordinary
        return state.takeIf { it.belongsTo(owner.requestId) } ?: SigningUiState.Idle
    }

    @Synchronized
    fun prepareMiniAppletSigning(
        request: MiniAppletBridgeRequest,
        reply: SigningReplySink,
    ) {
        val requestId = request.normalized.requestId
        val owner = signingFlowOwnership.acquire(SigningFlowKind.ORDINARY, requestId)
        if (owner == null) {
            recordMiniAppletStage(request, "OWNERSHIP_REJECTED", SigningErrorCode.PROTOCOL_FAILED)
            request.normalized.close()
            runCatching { reply.failure(SigningErrorCode.PROTOCOL_FAILED) }
            return
        }
        val result = signingCoordinator.prepare(request.normalized, reply)
        when (result) {
            is SigningPreparationResult.Ready -> recordMiniAppletStage(request, "PREPARE_READY", null)
            is SigningPreparationResult.Rejected -> recordMiniAppletStage(request, "PREPARE_REJECTED", result.code)
        }
        if (result is SigningPreparationResult.Rejected && signingCoordinator.state.value is SigningUiState.Idle) {
            signingFlowOwnership.release(owner)
        }
    }

    @Synchronized
    fun prepareMelillaBatchSigning(
        request: MelillaBatchBridgeRequest,
        reply: MelillaBatchReplyChannel,
    ) {
        val routed = batchBridgeRoutes.dispatch(request, reply)
        val normalized = routed?.normalized
        when {
            routed == null -> runCatching { reply.failure(SigningErrorCode.INVALID_REQUEST) }
            normalized == null -> runCatching { routed.replySink.failure(SigningErrorCode.INVALID_REQUEST) }
            else -> prepareBatch(normalized, routed.replySink)
        }
    }

    private fun prepareBatch(
        normalized: NormalizedBatchSigningRequest,
        replySink: BatchSigningReplySink,
    ) {
        val requestId = normalized.requestId
        val owner = signingFlowOwnership.acquire(SigningFlowKind.BATCH, requestId)
        if (owner == null) {
            normalized.close()
            runCatching { replySink.failure(SigningErrorCode.PROTOCOL_FAILED) }
            return
        }
        val result = batchSigningCoordinator.prepare(normalized, replySink)
        if (result is SigningPreparationResult.Rejected && batchSigningCoordinator.state.value is SigningUiState.Idle) {
            signingFlowOwnership.release(owner)
        }
    }

    @Synchronized
    fun confirmSigning(requestId: UUID) {
        val owner = signingFlowOwnership.current()?.takeIf { !closed && it.requestId == requestId } ?: return
        val awaiting = coordinatorState(owner) as? SigningUiState.AwaitingConfirmation
        if (awaiting?.requestId != requestId) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            when (owner.kind) {
                SigningFlowKind.ORDINARY -> signingCoordinator.confirm(requestId)
                SigningFlowKind.BATCH -> batchSigningCoordinator.confirm(requestId)
            }
        }
        signingFlowOwnership.start(requestId, job)
    }

    @Synchronized
    fun cancelSigning(
        reason: SigningCancelReason,
        requestId: UUID? = null,
    ) {
        val owner = signingFlowOwnership.current() ?: return
        if (requestId != null && owner.requestId != requestId) return
        val accepted = try {
            when (owner.kind) {
                SigningFlowKind.ORDINARY -> signingCoordinator.cancel(reason, owner.requestId)
                SigningFlowKind.BATCH -> batchSigningCoordinator.cancel(reason, owner.requestId)
            }
        } catch (_: Exception) {
            // The coordinator commits cancellation before notifying a possibly disposed page.
            coordinatorState(owner) is SigningUiState.Idle
        }
        val cancellationJob = if (accepted) signingFlowOwnership.takeForCancellation(owner.requestId) else null
        when {
            cancellationJob != null -> {
                cancellationJob.invokeOnCompletion {
                    synchronized(signingFlowOwnership) {
                        if (signingFlowOwnership.current() === owner) {
                            signingFlowOwnership.release(owner.kind, owner.requestId)
                        }
                    }
                }
                cancellationJob.cancel()
            }
            accepted -> signingFlowOwnership.releaseWhenSettled(owner, cancelJob = false)
            requestId == null -> dismissSigningState()
        }
    }

    @Synchronized
    fun dismissSigningState() {
        val owner = signingFlowOwnership.current() ?: return
        val state = coordinatorState(owner)
        // Idle also means cancellation is draining. A late dialog dismissal must not unlock that slot.
        if (state !is SigningUiState.Completed && state !is SigningUiState.Failed) return
        when (owner.kind) {
            SigningFlowKind.ORDINARY -> signingCoordinator.dismissTerminalState()
            SigningFlowKind.BATCH -> batchSigningCoordinator.dismissTerminalState()
        }
        signingFlowOwnership.releaseWhenSettled(owner, cancelJob = false)
    }

    /** True only when the active ordinary request accepted the event; callers log only then. */
    @Synchronized
    fun onTunnelRouteEvent(requestId: UUID, event: TunnelRouteEvent): Boolean =
        !closed && signingFlowOwnership.current() == SigningFlowOwner(SigningFlowKind.ORDINARY, requestId) &&
            signingCoordinator.onTunnelRouteEvent(requestId, event)

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        cancelSigning(SigningCancelReason.BACKGROUND)
        signingFlowOwnership.current()?.let { signingFlowOwnership.releaseWhenSettled(it, cancelJob = true) }
        signingCoordinator.close()
        batchSigningCoordinator.close()
    }
}

private fun SigningOrchestrator.coordinatorState(owner: SigningFlowOwner): SigningUiState =
    if (owner.kind == SigningFlowKind.ORDINARY) ordinaryState.value else batchState.value

private fun SigningUiState.belongsTo(id: UUID): Boolean = when (this) {
    is SigningUiState.AwaitingConfirmation -> requestId == id
    is SigningUiState.Signing -> requestId == id
    is SigningUiState.ConnectingSecurely -> requestId == id
    is SigningUiState.Completed -> requestId == id
    is SigningUiState.Failed -> requestId == id
    SigningUiState.Idle -> false
}

/** A generation exits only after its registered coroutine has actually finished, including cleanup. */
private class SigningOperationSlots(private val admissionAllowed: () -> Boolean) {
    private val gate = SigningFlowOwnershipGate()
    private val jobs = SigningJobRegistry()

    fun current(): SigningFlowOwner? = gate.current()

    @Synchronized
    fun acquire(kind: SigningFlowKind, id: UUID): SigningFlowOwner? =
        if (admissionAllowed() && gate.acquire(kind, id)) gate.current() else null

    fun start(id: UUID, job: Job) {
        if (jobs.register(id, job)) job.start() else job.cancel()
    }

    fun takeForCancellation(id: UUID): Job? =
        jobs.takeForCancellation(id, coordinatorAccepted = true)

    fun releaseWhenSettled(owner: SigningFlowOwner, cancelJob: Boolean) {
        val claimed = if (cancelJob) takeForCancellation(owner.requestId) else null
        val job = claimed ?: jobs.jobFor(owner.requestId)
        if (job == null) release(owner) else job.invokeOnCompletion { release(owner) }
        claimed?.cancel()
    }

    @Synchronized
    fun release(owner: SigningFlowOwner) {
        // The UUID is a protocol value; only this acquisition may release the current generation.
        if (gate.current() === owner) release(owner.kind, owner.requestId)
    }

    @Synchronized
    fun release(kind: SigningFlowKind, requestId: UUID) {
        gate.release(kind, requestId)
    }
}
