package dev.junta.firmamobile.browser

import android.os.SystemClock
import java.time.Duration

enum class ClientCertPreferenceBarrierState {
    IDLE,
    CLEARING,
    READY,
    FAILED,
}

class ClientCertPreferenceBarrierToken internal constructor(
    val generation: Long,
    private val owner: Any = Any(),
) {
    internal fun belongsTo(owner: Any): Boolean = this.owner === owner
}

/**
 * Generation-bound gate for WebView client-certificate preference clearing.
 * It stores only the pending in-memory grant and never a certificate or key.
 */
internal class ClientCertPreferenceBarrier<T : Any>(
    private val monotonicMillis: () -> Long = SystemClock::elapsedRealtime,
) {
    private var generation = 0L
    private var owner = Any()
    private var currentState = ClientCertPreferenceBarrierState.IDLE
    private var startedAtMillis = 0L
    private var pending: T? = null

    @Synchronized
    fun state(): ClientCertPreferenceBarrierState = currentState

    @Synchronized
    fun beginClear(value: T): ClientCertPreferenceBarrierToken {
        advanceGeneration()
        pending = value
        startedAtMillis = monotonicMillis()
        currentState = ClientCertPreferenceBarrierState.CLEARING
        return ClientCertPreferenceBarrierToken(generation, owner)
    }

    @Synchronized
    fun complete(token: ClientCertPreferenceBarrierToken): Boolean {
        if (!isCurrent(token) || currentState != ClientCertPreferenceBarrierState.CLEARING) return false
        if (!withinClearWindow()) {
            failCurrent()
            return false
        }
        currentState = ClientCertPreferenceBarrierState.READY
        return true
    }

    @Synchronized
    fun consumeReady(token: ClientCertPreferenceBarrierToken): T? {
        if (!isCurrent(token) || currentState != ClientCertPreferenceBarrierState.READY) return null
        val value = pending
        pending = null
        currentState = ClientCertPreferenceBarrierState.IDLE
        advanceGeneration()
        startedAtMillis = 0L
        return value
    }

    @Synchronized
    fun expire(token: ClientCertPreferenceBarrierToken): Boolean {
        if (!isCurrent(token) || currentState != ClientCertPreferenceBarrierState.CLEARING ||
            withinClearWindow()
        ) {
            return false
        }
        failCurrent()
        return true
    }

    @Synchronized
    fun fail(token: ClientCertPreferenceBarrierToken): Boolean {
        if (!isCurrent(token) || currentState != ClientCertPreferenceBarrierState.CLEARING) return false
        failCurrent()
        return true
    }

    @Synchronized
    fun consumeFailure(token: ClientCertPreferenceBarrierToken): Boolean {
        if (!isCurrent(token) || currentState != ClientCertPreferenceBarrierState.FAILED) return false
        pending = null
        startedAtMillis = 0L
        currentState = ClientCertPreferenceBarrierState.IDLE
        advanceGeneration()
        return true
    }

    @Synchronized
    fun invalidate() {
        advanceGeneration()
        pending = null
        startedAtMillis = 0L
        currentState = ClientCertPreferenceBarrierState.IDLE
    }

    private fun isCurrent(token: ClientCertPreferenceBarrierToken): Boolean =
        token.generation == generation && token.belongsTo(owner)

    private fun failCurrent() {
        pending = null
        startedAtMillis = 0L
        currentState = ClientCertPreferenceBarrierState.FAILED
    }

    // elapsedRealtime is non-negative. Compare elapsed time, not an absolute deadline
    // that may saturate early; a backward clock sample never authorizes a callback.
    private fun withinClearWindow(): Boolean {
        val now = monotonicMillis()
        return startedAtMillis in 0L..now && now - startedAtMillis < CLEAR_TIMEOUT.toMillis()
    }

    private fun advanceGeneration() {
        if (generation == Long.MAX_VALUE) {
            // An old token cannot match a reused generation after rollover.
            owner = Any()
            generation = 1L
        } else {
            generation++
        }
    }

    companion object {
        val CLEAR_TIMEOUT: Duration = Duration.ofSeconds(3)
    }
}
