package dev.junta.firmamobile.browser.download

import java.net.URI

/** One reservation, one start, and terminal cancellation. No credential is stored here. */
internal class DownloadTransferAuthorization(private val url: URI, private val method: String) {
    private enum class State { RESERVED, ACTIVE, CLOSED }
    private var state = State.RESERVED
    private var cancellation: (() -> Unit)? = null

    @Synchronized
    fun begin(candidate: URI, verb: String): Boolean {
        if (state != State.RESERVED || url != candidate || method != verb) return false
        state = State.ACTIVE
        return true
    }

    @Synchronized fun isActive() = state == State.ACTIVE
    @Synchronized fun isClosed() = state == State.CLOSED

    fun matches(candidate: URI, verb: String) = url == candidate && method == verb

    fun watchCancellation(cancel: () -> Unit) {
        val registered = synchronized(this) {
            (state == State.ACTIVE).also { if (it) cancellation = cancel }
        }
        if (!registered) cancel()
    }

    @Synchronized
    fun clearCancellation() { cancellation = null }

    @Synchronized
    fun finish(): Boolean {
        if (state != State.ACTIVE) return false
        state = State.CLOSED
        cancellation = null
        return true
    }

    fun close() {
        val cancel = synchronized(this) {
            state = State.CLOSED
            cancellation.also { cancellation = null }
        }
        cancel?.invoke()
    }
}
