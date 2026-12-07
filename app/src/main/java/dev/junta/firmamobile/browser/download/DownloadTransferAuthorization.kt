package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.net.URI

/** One exact request, one start, and a finite process-local lifetime. No credential is stored here. */
internal class DownloadTransferAuthorization(
    private val url: URI,
    private val method: String,
    private val clock: () -> Long = MonotonicSecurityTime::nowNanos,
) {
    private enum class State { RESERVED, ACTIVE, CLOSED }
    private var state = State.RESERVED
    private var cancellation: (() -> Unit)? = null
    private val issuedAt = clock()

    fun begin(candidate: URI, verb: String): Boolean = checked {
        val allowed = state == State.RESERVED && url == candidate && method == verb
        if (allowed) state = State.ACTIVE
        allowed
    }

    fun isActive() = checked { state == State.ACTIVE }
    fun isClosed() = checked { state == State.CLOSED }
    fun matches(candidate: URI, verb: String) = checked {
        state == State.RESERVED && url == candidate && method == verb
    }

    fun watchCancellation(cancel: () -> Unit) {
        val registered = checked { (state == State.ACTIVE).also { if (it) cancellation = cancel } }
        if (!registered) cancel()
    }

    @Synchronized fun clearCancellation() { cancellation = null }

    fun finish(): Boolean = checked {
        (state == State.ACTIVE).also { if (it) closeLocked() }
    }

    fun close() { synchronized(this) { closeLocked() }?.invoke() }

    private fun closeLocked(): (() -> Unit)? {
        state = State.CLOSED
        return cancellation.also { cancellation = null }
    }

    private inline fun <T> checked(read: () -> T): T {
        val cancel: (() -> Unit)?
        val result: T
        synchronized(this) {
            val expired = state != State.CLOSED &&
                MonotonicSecurityTime.isExpiredOrInvalid(issuedAt, LIFETIME_NANOS, clock())
            cancel = if (expired) closeLocked() else null
            result = read()
        }
        // Never invoke an HTTP cancellation callback under this monitor.
        cancel?.invoke()
        return result
    }

    companion object { const val LIFETIME_NANOS = 600_000_000_000L }
}
