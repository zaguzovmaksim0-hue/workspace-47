package dev.junta.firmamobile.sessionwatch

/**
 * Pure advisory countdown for one exact origin and one browser login. Hold the
 * latest instance in memory only and serialize events on the owner. Capture its
 * [session] when scheduling work; a new login must call [start] for a fresh key.
 * Drop the instance when its owner closes. Never restore across process death.
 *
 * Use one elapsedRealtime() time base in milliseconds, including sleep. [update]
 * receives delivery time; evidence carries its original observation time. No
 * polling, navigation, replay, sign-out or permission to act is implied.
 *
 * ACTIVE means the earliest local estimate has time left, not that the server
 * will accept a submission. EXPIRED means check the session before continuing;
 * only [confirmedEnded] reports a portal-confirmed end.
 */
internal class SessionWatch private constructor(
    val session: SessionKey,
    private val clock: WatchClock,
    private val timers: SessionTimers,
    private val window: WarningWindow,
    private val stopped: SessionBasis?,
) {
    val basis: SessionBasis = stopped ?: timers.basis
    val remainingMs: Long? = when (basis) {
        SessionBasis.CLOCK_DISCONTINUITY, SessionBasis.INVALID_EVIDENCE, SessionBasis.NO_ESTIMATE -> null
        SessionBasis.PORTAL_ENDED -> 0L
        else -> if (stopped != null) 0L else timers.dueMs?.let { (it - clock.nowMs).coerceAtLeast(0) }
    }
    val phase: SessionPhase = window.phase(remainingMs)
    val confirmedEnded: Boolean get() = basis == SessionBasis.PORTAL_ENDED
    val shouldWarn: Boolean get() = clock.foreground && when (phase) {
        SessionPhase.WARNING_SOON, SessionPhase.CRITICAL, SessionPhase.EXPIRED -> true
        else -> false
    }

    /** No one-second polling: schedule one foreground tick, and recheck immediately on resume. */
    val nextChangeInMs: Long? get() = if (clock.foreground) {
        when (phase) {
            SessionPhase.ACTIVE -> remainingMs?.minus(window.soonMs)
            SessionPhase.WARNING_SOON -> remainingMs?.minus(window.criticalMs)
            SessionPhase.CRITICAL -> remainingMs
            else -> null
        }
    } else {
        null
    }

    fun update(key: SessionKey, elapsedMs: Long, event: SessionEvent = SessionEvent.Tick): SessionWatch {
        if (key !== session) return this
        val terminal = terminalBasis(elapsedMs, event)
        val next = if (terminal == null) timers.applyEvent(event, clock.foregroundSinceMs) else timers
        return SessionWatch(session, clock.advance(elapsedMs, event), next, window, terminal)
    }

    // Check expiration before activity: a racing confirmation cannot resurrect an elapsed timer.
    private fun terminalBasis(elapsedMs: Long, event: SessionEvent): SessionBasis? = when {
        event == SessionEvent.PortalEnded -> SessionBasis.PORTAL_ENDED
        stopped != null || phase == SessionPhase.EXPIRED || basis == SessionBasis.INVALID_EVIDENCE -> basis
        elapsedMs < clock.nowMs -> SessionBasis.CLOCK_DISCONTINUITY
        timers.dueMs?.let { elapsedMs >= it } == true -> basis
        !event.validObservation(elapsedMs) -> SessionBasis.INVALID_EVIDENCE
        else -> null
    }

    companion object {
        fun start(
            portal: SessionPortal,
            elapsedMs: Long,
            limits: SessionLimits = SessionLimits(),
            window: WarningWindow = WarningWindow(),
        ) = SessionWatch(
            SessionKey(portal),
            WatchClock(elapsedMs, elapsedMs),
            SessionTimers.start(limits, elapsedMs),
            window,
            if (elapsedMs < 0) SessionBasis.CLOCK_DISCONTINUITY else null,
        )
    }
}

private data class WatchClock(val nowMs: Long, val foregroundSinceMs: Long?) {
    val foreground: Boolean get() = foregroundSinceMs != null

    fun advance(elapsedMs: Long, event: SessionEvent) = WatchClock(
        nowMs = elapsedMs,
        foregroundSinceMs = when (event) {
            SessionEvent.Pause -> null
            SessionEvent.Resume -> foregroundSinceMs ?: elapsedMs
            else -> foregroundSinceMs
        },
    )
}

private fun SessionEvent.validObservation(elapsedMs: Long): Boolean = when (this) {
    is SessionEvent.AcknowledgedActivity -> observedAtMs in 0..elapsedMs
    is SessionEvent.CookieReissued -> observedAtMs in 0..elapsedMs
    else -> true
}
