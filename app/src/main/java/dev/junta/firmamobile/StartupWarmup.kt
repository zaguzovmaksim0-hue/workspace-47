package dev.junta.firmamobile

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Process-owned, bounded to one initializer at a time. Only reusable dependencies belong here. */
internal class StartupWarmup<T : Any>(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val initialize: suspend () -> T,
) {
    private val mutex = Mutex()
    @Volatile
    private var cached: T? = null

    /** Only call after get() has successfully completed. Never initializes on main. */
    fun requireWarmed(): T = checkNotNull(cached)

    suspend fun get(): T = mutex.withLock {
        currentCoroutineContext().ensureActive()
        cached ?: withContext(dispatcher) {
            // Cache only a successfully produced process dependency, never an Activity-ready state.
            // A failure leaves the cache empty and the next caller can retry.
            initialize().also { cached = it }
        }
    }
}
