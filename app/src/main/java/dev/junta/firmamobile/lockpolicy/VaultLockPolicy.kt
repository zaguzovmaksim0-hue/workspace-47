package dev.junta.firmamobile.lockpolicy

/** Milliseconds. Zero grace means that leaving the foreground invalidates the grant immediately. */
internal data class VaultTimeouts(val idleMillis: Long, val graceMillis: Long, val promptMillis: Long) {
    init {
        require(idleMillis > 0 && graceMillis >= 0 && promptMillis > 0)
    }
}

/**
 * Only a window where the owner confirmed FLAG_SECURE is eligible. Use UNAVAILABLE on device lock,
 * lost protection, obscured content or uncertain visibility. Background is an ordinary app switch only.
 */
internal enum class VaultWindow { UNAVAILABLE, SECURE_FOREGROUND, SECURE_BACKGROUND }

/** Sample Android SystemClock.elapsedRealtime() at dispatch, including sleep, not wall-clock time. */
internal data class VaultSample(val elapsedMillis: Long, val window: VaultWindow = VaultWindow.UNAVAILABLE)

internal enum class VaultPhase { UNAVAILABLE, LOCKED, VERIFYING, COOLDOWN, HIDDEN, REVEALED }

internal enum class VerificationOutcome { VERIFIED, REJECTED, CANCELLED }

/** Identity only. Matching times, copied data or another owner's ticket cannot authorize a result. */
internal class VerificationTicket(internal val startedAt: Long)

internal sealed interface VaultEvent {
    data object Observe : VaultEvent
    data object UserActivity : VaultEvent
    data object LockNow : VaultEvent
    data object RequestVerification : VaultEvent
    class Result(val ticket: VerificationTicket, val outcome: VerificationOutcome) : VaultEvent
}

/**
 * Ephemeral, immutable policy for one owner. Serialize events, always retaining the latest return value.
 * Call advance before rendering, handling input, and on each window, lifecycle or authentication event.
 * Recheck after nextCheckInMillis even without interactions. Only genuine foreground input is activity.
 * A new owner (including after process death) starts locked. Never restore a grant or ticket from disk.
 * Rejection delays double from one second up to one minute. Only a valid success resets that history;
 * cancellation or a repeated callback is not a rejection. The verifier owns durable rate limits.
 * This pacing state does not survive a new owner or process restart.
 *
 * The host must set FLAG_SECURE before presenting this surface and mask content unless explicitly
 * permitted. This policy neither changes Window flags nor authenticates a credential. Accept VERIFIED
 * only from a trusted verifier bound to this prompt; treat each ticket as one terminal attempt.
 */
internal class VaultLockPolicy private constructor(
    private val timeouts: VaultTimeouts,
    private val state: VaultState,
    /** One-shot effect on this transition only. Never re-launch the prompt upon recomposition. */
    val launch: VerificationTicket?,
) {
    constructor(timeouts: VaultTimeouts) : this(timeouts, VaultState(), null)

    /** Applies to the locked screen and the prompt as well; never clear another owner’s protection. */
    val requireSecureWindow: Boolean = true
    val phase: VaultPhase = state.phase
    val canRevealContent: Boolean = phase == VaultPhase.REVEALED

    /** Relative delay until the next transition without input, or null if no timer is needed. */
    val nextCheckInMillis: Long? = state.remaining(timeouts)

    fun advance(sample: VaultSample?, event: VaultEvent = VaultEvent.Observe): VaultLockPolicy {
        val next = state.observe(sample, timeouts).applyEvent(event)
        return VaultLockPolicy(timeouts, next, next.pending?.takeUnless { it === state.pending })
    }
}

private data class VaultState(
    val now: Long = 0,
    val window: VaultWindow = VaultWindow.UNAVAILABLE,
    val grant: Grant? = null,
    val pending: VerificationTicket? = null,
    val backoff: Backoff = Backoff(),
) {
    val phase: VaultPhase
        get() = when {
            window == VaultWindow.SECURE_BACKGROUND && grant != null -> VaultPhase.HIDDEN
            window != VaultWindow.SECURE_FOREGROUND -> VaultPhase.UNAVAILABLE
            backoff.remaining(now) > 0 -> VaultPhase.COOLDOWN
            pending != null -> VaultPhase.VERIFYING
            grant != null -> VaultPhase.REVEALED
            else -> VaultPhase.LOCKED
        }

    fun remaining(timeouts: VaultTimeouts): Long? {
        val delay = when {
            grant != null -> grant.remaining(now, timeouts)
            pending != null -> timeouts.promptMillis - (now - pending.startedAt)
            phase == VaultPhase.COOLDOWN -> backoff.remaining(now)
            else -> null
        }
        return delay?.coerceAtMost(Long.MAX_VALUE - now)
    }

    fun observe(sample: VaultSample?, timeouts: VaultTimeouts): VaultState {
        if (sample == null || sample.elapsedMillis < now || sample.elapsedMillis == Long.MAX_VALUE) {
            // Retain the last trustworthy watermark. A bad sample cannot shorten a cooldown.
            return VaultState(now, backoff = backoff)
        }
        val time = sample.elapsedMillis
        val foreground = sample.window == VaultWindow.SECURE_FOREGROUND
        return when (sample.window) {
            VaultWindow.UNAVAILABLE -> VaultState(time, backoff = backoff)
            VaultWindow.SECURE_FOREGROUND, VaultWindow.SECURE_BACKGROUND -> copy(
                now = time,
                window = sample.window,
                grant = grant?.at(time, foreground, timeouts),
                pending = pending?.takeIf { foreground && time - it.startedAt < timeouts.promptMillis },
            )
        }
    }

    fun applyEvent(event: VaultEvent): VaultState = when (event) {
        VaultEvent.LockNow -> copy(grant = null, pending = null)
        VaultEvent.RequestVerification -> if (phase == VaultPhase.LOCKED) {
            copy(pending = VerificationTicket(now))
        } else {
            this
        }
        is VaultEvent.Result -> if (pending === event.ticket) finish(event.outcome) else this
        VaultEvent.UserActivity -> if (phase == VaultPhase.REVEALED) copy(grant = Grant(now)) else this
        VaultEvent.Observe -> this
    }

    private fun finish(outcome: VerificationOutcome): VaultState = when (outcome) {
        VerificationOutcome.VERIFIED -> copy(grant = Grant(now), pending = null, backoff = Backoff())
        VerificationOutcome.CANCELLED -> copy(pending = null)
        VerificationOutcome.REJECTED -> copy(pending = null, backoff = backoff.failed(now))
    }
}

private data class Grant(val lastActivity: Long, val awaySince: Long? = null) {
    fun remaining(now: Long, timeouts: VaultTimeouts): Long {
        val idle = timeouts.idleMillis - (now - lastActivity)
        val grace = awaySince?.let { timeouts.graceMillis - (now - it) }
        return minOf(idle, grace ?: idle)
    }

    fun at(now: Long, foreground: Boolean, timeouts: VaultTimeouts): Grant? {
        // Check the previous background interval *before* forgetting it on return.
        val observed = if (!foreground && awaySince == null) copy(awaySince = now) else this
        return when {
            observed.remaining(now, timeouts) <= 0 -> null
            foreground -> observed.copy(awaySince = null)
            else -> observed
        }
    }
}

private const val FIRST_RETRY_MILLIS = 1_000L
private const val MAX_RETRY_MILLIS = 60_000L

private data class Backoff(val lastFailure: Long = 0, val delay: Long = 0) {
    fun remaining(now: Long): Long = delay - (now - lastFailure)

    fun failed(now: Long): Backoff =
        Backoff(now, (delay * 2).coerceIn(FIRST_RETRY_MILLIS, MAX_RETRY_MILLIS))
}
