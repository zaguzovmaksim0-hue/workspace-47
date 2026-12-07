package dev.junta.firmamobile.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface CatalogInitialization<out T> {
    /** Each attempt has a distinct identity, even when two loads return the same repository. */
    class Loading internal constructor() : CatalogInitialization<Nothing>

    data class Ready<T>(val catalog: T) : CatalogInitialization<T>

    class Failed internal constructor(private val retryThisFailure: (Failed) -> Unit) : CatalogInitialization<Nothing> {
        fun retry() = retryThisFailure(this)
    }

    /** The owner is gone: callbacks from the disposed screen must not restart this initializer. */
    data object Cancelled : CatalogInitialization<Nothing>
}

/**
 * Ready means BOTH loading and indexing finished on the worker dispatcher. A failure's retry
 * is single-flight and specific to that failure; cancellation prevents late publication.
 * The caller need not suspend: render local tools independently and collect [state] for the catalog.
 */
internal class CatalogAsyncInitializer<T : Any>(
    owner: CoroutineScope,
    private val load: suspend () -> T,
    private val index: suspend (T) -> Unit,
    workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val lifetime = SupervisorJob(requireNotNull(owner.coroutineContext[Job]))
    private val workers = CoroutineScope(owner.coroutineContext + lifetime + workerDispatcher)
    private val firstAttempt = CatalogInitialization.Loading()
    private val mutableState = MutableStateFlow<CatalogInitialization<T>>(firstAttempt)
    val state: StateFlow<CatalogInitialization<T>> = mutableState.asStateFlow()

    init {
        // Observe the *start* of owner cancellation using a child with no children. Unlike a
        // completion handler on lifetime itself, this fence need not wait for a slow indexer.
        Job(lifetime).invokeOnCompletion { mutableState.value = CatalogInitialization.Cancelled }
        schedule(firstAttempt)
    }

    fun retry() {
        (state.value as? CatalogInitialization.Failed)?.retry()
    }

    fun cancel() {
        mutableState.value = CatalogInitialization.Cancelled
        lifetime.cancel()
    }

    private fun retryFailure(expected: CatalogInitialization.Failed) {
        val next = CatalogInitialization.Loading()
        if (mutableState.compareAndSet(expected, next)) schedule(next)
    }

    private fun schedule(attempt: CatalogInitialization.Loading) {
        workers.launch {
            runCatching {
                val catalog = load()
                currentCoroutineContext().ensureActive()
                index(catalog)
                currentCoroutineContext().ensureActive()
                catalog
            }.fold(
                onSuccess = { mutableState.compareAndSet(attempt, CatalogInitialization.Ready(it)) },
                onFailure = { failure -> finishFailure(attempt, failure) },
            )
        }
    }

    private fun finishFailure(attempt: CatalogInitialization.Loading, failure: Throwable) {
        when (failure) {
            is CancellationException -> {
                cancel()
                throw failure
            }
            is Exception -> mutableState.compareAndSet(attempt, CatalogInitialization.Failed(::retryFailure))
            else -> throw failure
        }
    }
}
