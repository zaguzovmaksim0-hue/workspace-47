package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.security.BoundedReplayLedger
import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.security.MessageDigest
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal class ExternalAfirmaFetchSupport(
    val resolver: AfirmaRequestResolver = AfirmaDeferredResolver(),
    val onPrompt: (ExternalAfirmaFetchPrompt?) -> Unit = {},
    val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
)

/** Query-free review only; the owned envelope never enters UI state. */
internal data class ExternalAfirmaFetchPrompt(
    val token: UUID,
    val retrieval: String,
    val destination: String?,
    val operation: AfirmaServletOperation,
    val loading: Boolean = false,
    val problem: AfirmaRetrievalProblem? = null,
)

/** Main-thread single-use retrieval authorization, distinct from signing consent. */
internal class ExternalAfirmaRetrieval(
    private val scope: CoroutineScope,
    private val resolver: AfirmaRequestResolver,
    private val canRespond: () -> Boolean,
    private val onPrompt: (ExternalAfirmaFetchPrompt?) -> Unit,
    private val onPrepared: (ExternalAfirmaContext, PreparedAfirmaOperation) -> Boolean,
    private val monotonicNanos: () -> Long,
) {
    private class Pending(val request: AfirmaDeferredInvocation, val born: Long) {
        val context = checkNotNull(request.externalContext)
        var prompt = ExternalAfirmaFetchPrompt(UUID.randomUUID(), request.retrievalDisplay,
            request.expectedStorageUrl?.let(AfirmaEndpointPolicy::recipient), request.operation)
        var job: Job? = null
    }

    private var current: Pending? = null
    private var closed = false
    val hasPending: Boolean get() = current != null

    fun offer(request: AfirmaDeferredInvocation): Boolean {
        val born = if (!closed && current == null && canRespond())
            runCatching(monotonicNanos).getOrNull() else null
        if (born == null || request.externalContext == null) {
            request.close()
            return false
        }
        val pending = Pending(request, born)
        current = pending
        onPrompt(pending.prompt)
        return true
    }

    fun confirm(token: UUID): Boolean {
        val pending = current?.takeIf { it.prompt.token == token && !it.prompt.loading && it.prompt.problem == null }
            ?: return false
        return when {
            !valid(pending) -> { fail(pending, AfirmaRetrievalProblem.EXPIRED); false }
            !runCatching { attempts.recordNew(fetchFingerprint(pending.request)) }.getOrDefault(false) ->
                { fail(pending, AfirmaRetrievalProblem.UNAVAILABLE); false }
            else -> start(pending)
        }
    }

    private fun start(pending: Pending): Boolean {
        pending.prompt = pending.prompt.copy(loading = true)
        onPrompt(pending.prompt)
        if (!valid(pending)) {
            if (current === pending) fail(pending, AfirmaRetrievalProblem.CANCELLED)
            return false
        }
        val entered = AtomicBoolean(false)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            entered.set(true)
            resolve(pending)
        }
        pending.job = job
        job.invokeOnCompletion {
            if (!entered.get()) scope.launchAfirmaCleanup {
                if (current === pending) fail(pending, AfirmaRetrievalProblem.CANCELLED)
                else pending.request.close()
            }
        }
        val started = job.start()
        if (!started) fail(pending, AfirmaRetrievalProblem.CANCELLED)
        return started
    }

    private suspend fun resolve(pending: Pending) {
        var prepared: PreparedAfirmaOperation? = null
        try {
            checkFetchActive { valid(pending) }
            val operation = resolver.resolve(pending.request)
            prepared = operation
            checkFetchActive { valid(pending) }
            // The resolver has verified the complete XML and envelope bindings.
            // Still require that the operation review carries this exact delivery.
            if (operation.details.externalContext !== pending.context || operation.details.sourceOrigin != null)
                throw AfirmaRetrievalException(AfirmaRetrievalProblem.INVALID)
            val accepted = onPrepared(pending.context, operation)
            prepared = null // onPrepared consumes the operation, including refusal.
            if (accepted) clear(pending, cancelJob = false)
            else fail(pending, AfirmaRetrievalProblem.INVALID)
        } catch (error: CancellationException) {
            if (current === pending) fail(pending, AfirmaRetrievalProblem.CANCELLED)
            throw error
        } catch (error: AfirmaRetrievalException) {
            fail(pending, error.problem)
        } catch (_: Exception) {
            fail(pending, AfirmaRetrievalProblem.INVALID)
        } finally {
            prepared?.close()
            pending.request.close()
        }
    }

    fun dismiss(token: UUID) {
        current?.takeIf { it.prompt.token == token }?.let { clear(it) }
    }

    fun tick() {
        current?.takeIf { it.prompt.problem == null && !valid(it) }?.let {
            fail(it, AfirmaRetrievalProblem.EXPIRED)
            it.job?.cancel()
        }
    }

    fun invalidate(permanent: Boolean = false) {
        if (permanent) closed = true
        current?.let { clear(it) }
    }

    private fun valid(pending: Pending): Boolean = runCatching {
        current === pending && !closed && pending.prompt.problem == null && canRespond() &&
            !MonotonicSecurityTime.isExpiredOrInvalid(pending.born, LIFETIME.toNanos(), monotonicNanos())
    }.getOrDefault(false)

    private fun clear(pending: Pending, cancelJob: Boolean = true) {
        if (current !== pending) return
        current = null
        if (cancelJob) pending.job?.cancel()
        pending.request.close()
        onPrompt(null)
    }

    private fun fail(pending: Pending, problem: AfirmaRetrievalProblem) {
        if (current !== pending || pending.prompt.problem != null) return
        pending.request.close()
        pending.prompt = pending.prompt.copy(loading = false, problem = problem)
        onPrompt(pending.prompt)
    }

    private companion object {
        val LIFETIME: Duration = Duration.ofMinutes(2)
        val attempts = BoundedReplayLedger<String>(retention = Duration.ofMinutes(5), maxEntries = 128)
    }
}

private fun fetchFingerprint(request: AfirmaDeferredInvocation): String {
    val bytes = (AfirmaEndpointPolicy.canonical(request.retrievalUrl).toString() + "\u0000" + request.fileId)
        .toByteArray(Charsets.UTF_8)
    return try { MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } }
    finally { bytes.fill(0) }
}


private suspend fun checkFetchActive(valid: () -> Boolean) {
    currentCoroutineContext().ensureActive()
    if (!valid()) throw CancellationException("Fetch ownership expired")
}
