package dev.junta.firmamobile.afirma.servlet

import java.io.Closeable
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface InputStep {
    class Choose(val token: UUID) : InputStep
    class Picking(val token: UUID) : InputStep
    class ConfirmRead(val token: UUID) : InputStep
    data object Reading : InputStep
    class Stopped(val token: UUID, val reason: LocalInputProblem) : InputStep
    data object Closed : InputStep
}

/** Legacy codes from ProtocolInvocationLauncherErrorManager + protocolmessages_es_ES, bd9254be. */
internal enum class LocalInputProblem(val wire: String?) {
    CANCELLED("CANCEL"),
    READ_FAILED("SAF_00: No se han podido leer los datos a firmar"),
    NOT_SUPPORTED(null),
}

/**
 * No certificate access, URI in state, file read on return, or automatic reply. The selected
 * document is consumed at most once, then the ordinary signing controller must offer a fresh
 * review of those exact bytes. Entry points run on the consent owner's dispatcher.
 */
internal class AfirmaFileInput(
    val plan: AfirmaInputPlan,
    private val create: (AfirmaServletInvocation) -> PreparedAfirmaOperation,
) : Closeable {
    private val current = MutableStateFlow<InputStep>(InputStep.Choose(UUID.randomUUID()))
    val step: StateFlow<InputStep> = current.asStateFlow()
    private val suspended = MutableStateFlow(false)
    val parked: StateFlow<Boolean> = suspended.asStateFlow()
    private var source: AfirmaFileSource? = null
    private var reading: Job? = null
    private var owner: Owner? = null
    var ready: PreparedAfirmaOperation? = null
        private set
    var problem: LocalInputProblem? = null
        private set
    var authorizedStatus: String? = null
        private set
    var delivery: AfirmaDeliveryResult? = null
        private set
    val awaitingPicker: Boolean get() = current.value is InputStep.Picking

    class Owner(
        val scope: CoroutineScope,
        val permitted: () -> Boolean,
        val review: () -> Unit,
        val report: () -> Boolean,
        val abort: () -> Unit,
    )

    fun attach(binding: Owner) { check(owner == null); owner = binding }
    fun setParked(parked: Boolean) {
        if (!parked && suspended.value) {
            current.value = when (val step = current.value) {
                is InputStep.ConfirmRead -> InputStep.ConfirmRead(UUID.randomUUID())
                is InputStep.Stopped -> InputStep.Stopped(UUID.randomUUID(), step.reason)
                else -> step
            }
        }
        suspended.value = parked
    }

    fun launch(token: UUID): Boolean {
        val next = current.value as? InputStep.Choose ?: return false
        return next.token == token && owner?.permitted?.invoke() == true &&
            current.compareAndSet(next, InputStep.Picking(token))
    }

    fun deliver(token: UUID, result: OpenChoice): Boolean {
        if ((current.value as? InputStep.Picking)?.token != token) return false
        when (result) {
            OpenChoice.Cancelled -> stop(LocalInputProblem.CANCELLED)
            OpenChoice.Failed -> stop(LocalInputProblem.READ_FAILED)
            is OpenChoice.Selected -> {
                source = result.source
                current.value = InputStep.ConfirmRead(UUID.randomUUID())
            }
        }
        return true
    }

    fun read(token: UUID): Boolean {
        val next = current.value as? InputStep.ConfirmRead
        val bound = owner?.takeIf { next?.token == token && !suspended.value && it.permitted() } ?: return false
        return if (current.compareAndSet(checkNotNull(next), InputStep.Reading)) {
            val selected = checkNotNull(source)
            source = null
            reading = bound.scope.launch { load(bound, selected) }
            true
        } else false
    }

    private suspend fun load(bound: Owner, selected: AfirmaFileSource) {
        var candidate: PreparedAfirmaOperation? = null
        var failure = LocalInputProblem.READ_FAILED
        try {
            withContext(Dispatchers.IO) {
                selected.readOnce { bytes ->
                    failure = LocalInputProblem.NOT_SUPPORTED
                    val resolved = plan.select(bytes)
                    try {
                        candidate = create(resolved)
                    } finally {
                        if (candidate == null) resolved.close()
                    }
                }
            }
            if (current.value == InputStep.Reading && bound.permitted()) {
                ready = checkNotNull(candidate)
                candidate = null
                current.value = InputStep.Closed
                owner = null
                bound.review()
            } else bound.abort()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (current.value == InputStep.Reading) stop(failure)
        } finally {
            candidate?.close()
        }
    }

    private fun stop(reason: LocalInputProblem) {
        plan.close()
        problem = reason
        current.value = InputStep.Stopped(UUID.randomUUID(), reason)
    }

    fun report(token: UUID): Boolean {
        val next = current.value as? InputStep.Stopped
        val bound = owner?.takeIf { next?.token == token && !suspended.value && it.permitted() } ?: return false
        val wire = checkNotNull(next).reason.wire
        return if (wire != null && current.compareAndSet(next, InputStep.Closed)) {
            authorizedStatus = wire
            bound.report()
        } else false
    }

    fun responded(result: AfirmaDeliveryResult): AfirmaConsentProblem {
        delivery = result
        return if (problem == LocalInputProblem.CANCELLED) AfirmaConsentProblem.CANCELLED
        else AfirmaConsentProblem.FAILED
    }

    override fun close() {
        current.value = InputStep.Closed
        suspended.value = false
        owner = null
        source = null
        reading?.cancel()
        plan.close()
        ready?.close()
    }
}
