package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.LocalSignature
import java.io.Closeable
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No URI, session, key or file bytes in observable steps or saved state. */
internal sealed interface FileStep {
    data object Idle : FileStep
    class ChooseTarget(val token: UUID) : FileStep
    class Picking(val token: UUID) : FileStep
    class ConfirmTarget(val token: UUID) : FileStep
    data object Writing : FileStep
    class Reply(val token: UUID, val outcome: AfirmaSaveOutcome) : FileStep
    data object Closed : FileStep
}

internal sealed interface FileChoice {
    class Selected(val destination: SignedFileDestination) : FileChoice
    data object Cancelled : FileChoice
    data object Failed : FileChoice
}

/**
 * A stopped picker is inert. Neither receiving the result nor regaining focus can write or upload.
 * Separate one-shot consent is needed to write to the selected document and to send a response.
 * Entry points and resumed continuations run on the owning consent controller's dispatcher.
 */
internal class AfirmaFileTransfer(val output: AfirmaDocumentOutput) : Closeable {
    private val current = MutableStateFlow<FileStep>(FileStep.Idle)
    val step: StateFlow<FileStep> = current.asStateFlow()
    private val suspended = MutableStateFlow(false)
    val parked: StateFlow<Boolean> = suspended.asStateFlow()
    private var permitted: () -> Boolean = { false }
    private val target = CompletableDeferred<Unit>()
    private val decision = CompletableDeferred<Boolean>()
    private var choice: FileChoice? = null
    var outcome: AfirmaSaveOutcome? = null
        private set

    var delivery: AfirmaDeliveryResult? = null
        private set

    fun report(result: AfirmaDeliveryResult): AfirmaConsentProblem? {
        delivery = result
        return when (outcome) {
            AfirmaSaveOutcome.CANCELLED -> AfirmaConsentProblem.CANCELLED
            AfirmaSaveOutcome.FAILED -> AfirmaConsentProblem.FAILED
            else -> null
        }
    }

    val awaitingPicker: Boolean get() = current.value is FileStep.Picking

    fun bind(guard: () -> Boolean) { permitted = guard }
    fun park() { suspended.value = true }
    fun resume() {
        if (suspended.value) {
            current.value = when (val step = current.value) {
                is FileStep.ConfirmTarget -> FileStep.ConfirmTarget(UUID.randomUUID())
                is FileStep.Reply -> FileStep.Reply(UUID.randomUUID(), step.outcome)
                else -> step
            }
        }
        suspended.value = false
    }

    fun launch(token: UUID): Boolean {
        val ready = current.value as? FileStep.ChooseTarget ?: return false
        return ready.token == token && permitted() && current.compareAndSet(ready, FileStep.Picking(token))
    }

    @Synchronized
    fun deliver(token: UUID, result: FileChoice): Boolean {
        if ((current.value as? FileStep.Picking)?.token != token) return false
        choice = result
        if (result is FileChoice.Selected) current.value = FileStep.ConfirmTarget(UUID.randomUUID())
        else {
            current.value = FileStep.Writing
            target.complete(Unit)
        }
        return true
    }

    fun write(token: UUID): Boolean {
        val ready = current.value as? FileStep.ConfirmTarget ?: return false
        return ready.token == token && !suspended.value && permitted() &&
            current.compareAndSet(ready, FileStep.Writing) &&
            target.complete(Unit)
    }

    fun reply(token: UUID, send: Boolean): Boolean {
        val ready = current.value as? FileStep.Reply ?: return false
        return ready.token == token && !suspended.value && permitted() &&
            current.compareAndSet(ready, FileStep.Closed) &&
            decision.complete(send)
    }

    suspend fun saveAndReview(signature: LocalSignature, checkpoint: suspend () -> Unit): AfirmaSaveOutcome? {
        checkpoint()
        check(current.compareAndSet(FileStep.Idle, FileStep.ChooseTarget(UUID.randomUUID())))
        target.await()
        val selected = synchronized(this) { checkNotNull(choice).also { choice = null } }
        val result = when (selected) {
            FileChoice.Cancelled -> AfirmaSaveOutcome.CANCELLED
            FileChoice.Failed -> AfirmaSaveOutcome.FAILED
            is FileChoice.Selected -> {
                checkpoint()
                selected.destination.saveVerified(signature)
            }
        }
        if (result != AfirmaSaveOutcome.SAVED) signature.close()
        outcome = result
        check(current.compareAndSet(FileStep.Writing, FileStep.Reply(UUID.randomUUID(), result)))
        if (!decision.await()) return null
        checkpoint()
        return result
    }

    @Synchronized
    override fun close() {
        permitted = { false }
        current.value = FileStep.Closed
        suspended.value = false
        choice = null
        target.cancel()
        decision.cancel()
    }
}
