package dev.junta.firmamobile.sessionwatch

/** A missing timer is different from an impossible duration or an overflowing deadline. */
internal class SessionTimer(
    val basis: SessionBasis,
    val observedAtMs: Long,
    val durationMs: Long?,
) {
    val dueMs: Long? = durationMs
        ?.takeIf { observedAtMs >= 0 && it >= 0 && it <= Long.MAX_VALUE - observedAtMs }
        ?.plus(observedAtMs)
}

/** At most three timers. Store only offsets from boot, never raw header or wall-clock data. */
@ConsistentCopyVisibility
internal data class SessionTimers private constructor(
    private val absolute: SessionTimer?,
    private val idle: SessionTimer?,
    private val cookie: SessionTimer?,
    private val cookieObservationMs: Long,
) {
    // Malformed evidence invalidates the estimate instead of silently lengthening the window.
    private val earliest = listOfNotNull(absolute, idle, cookie).minByOrNull { it.dueMs ?: Long.MIN_VALUE }
    val dueMs: Long? get() = earliest?.dueMs
    val basis: SessionBasis get() = when {
        earliest == null -> SessionBasis.NO_ESTIMATE
        dueMs == null -> SessionBasis.INVALID_EVIDENCE
        else -> earliest.basis
    }

    fun applyEvent(event: SessionEvent, foregroundSinceMs: Long?): SessionTimers = when (event) {
        is SessionEvent.AcknowledgedActivity -> acknowledge(event.observedAtMs, foregroundSinceMs)
        is SessionEvent.CookieReissued -> reissue(event)
        else -> this
    }

    private fun acknowledge(atMs: Long, foregroundSinceMs: Long?): SessionTimers {
        val limit = idle ?: return this
        return if (foregroundSinceMs != null && atMs >= foregroundSinceMs && atMs > limit.observedAtMs) {
            copy(idle = SessionTimer(SessionBasis.IDLE, atMs, limit.durationMs))
        } else {
            this
        }
    }

    private fun reissue(event: SessionEvent.CookieReissued): SessionTimers {
        val at = event.observedAtMs
        if (at < cookieObservationMs) return this
        val next = cookieTimer(event.lifetime, at)
        // Two events in one millisecond cannot be ordered. Never infer an extension from a tie.
        val tied = at == cookieObservationMs && cookie != null
        val keepOld = tied && (next == null || (next.dueMs ?: Long.MIN_VALUE) >= (cookie.dueMs ?: Long.MIN_VALUE))
        return if (keepOld) this else copy(cookie = next, cookieObservationMs = at)
    }

    companion object {
        fun start(limits: SessionLimits, atMs: Long) = SessionTimers(
            absolute = limits.absoluteRemainingMs?.let { SessionTimer(SessionBasis.ABSOLUTE, atMs, it) },
            idle = limits.idleTimeoutMs?.let { SessionTimer(SessionBasis.IDLE, atMs, it.takeIf { ms -> ms > 0 }) },
            cookie = limits.cookie?.let { cookieTimer(it, atMs) },
            cookieObservationMs = atMs,
        )

        private fun cookieTimer(lifetime: CookieLifetime, atMs: Long): SessionTimer? =
            if (lifetime.hasExpiry) SessionTimer(SessionBasis.COOKIE, atMs, lifetime.durationMs()) else null
    }
}
