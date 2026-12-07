package dev.junta.firmamobile.browser

import java.util.UUID

/** UI-thread-only one-use consent tied to a particular visible document. No
 * outgoing URL, credential, result or persistent permission is stored here. */
internal class ExternalAppConsentLease<Owner : Any>(
    private val isCurrent: (Owner, Long) -> Boolean,
    private val canRespond: () -> Boolean,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private class Pending<Owner>(val owner: Owner, val epoch: Long, val born: Long) {
        val token: UUID = UUID.randomUUID()
    }
    private var pending: Pending<Owner>? = null
    private var reservation: Any? = null
    val hasPending: Boolean get() = pending != null

    fun reserve(owner: Owner, epoch: Long): UUID? {
        if (pending != null || reservation != null) return null
        val attempt = Any()
        reservation = attempt
        return try {
            if (!isCurrent(owner, epoch) || !canRespond()) return null
            val value = Pending(owner, epoch, nowNanos())
            if (reservation !== attempt) null else { pending = value; value.token }
        } catch (_: Exception) { null }
        finally { if (reservation === attempt) reservation = null }
    }

    fun isValid(token: UUID): Boolean {
        val value = pending?.takeIf { it.token == token } ?: return false
        val live = runCatching {
            val age = nowNanos() - value.born
            age in 0 until LIFETIME_NANOS && isCurrent(value.owner, value.epoch) && canRespond()
        }.getOrDefault(false)
        if (!live && pending === value) pending = null
        return live && pending === value
    }

    fun consume(token: UUID): Boolean {
        if (!isValid(token)) return false
        pending = null
        return true
    }

    fun invalidate() { reservation = null; pending = null }

    private companion object { const val LIFETIME_NANOS = 120_000_000_000L }
}
