package dev.junta.firmamobile.browser

internal enum class CookieCleanupStage { QUIESCE, PURGE, WORK, SETTLE }

/** UI-thread authority: durable opt-in is separate from an unresolved cleanup failure. */
internal class CookieCleanupGeneration {
    var generation: Long = 0
        private set
    var dirty: Boolean = false
        private set
    private var recoveryRequired = false
    private var stage: CookieCleanupStage? = null

    val active: Boolean get() = stage != null
    val admitsNetwork: Boolean get() = !active && !recoveryRequired

    fun requireRecovery() {
        dirty = true
        recoveryRequired = true
    }

    fun acquire(writeMarker: () -> Boolean): Boolean {
        if (!admitsNetwork || dirty || !writeMarker()) return false
        dirty = true
        return true
    }

    fun begin(): Long? {
        if (active) return null
        generation++
        stage = CookieCleanupStage.QUIESCE
        return generation
    }

    fun isCurrent(token: Long): Boolean = active && generation == token

    fun advance(token: Long, expected: CookieCleanupStage, next: CookieCleanupStage): Boolean {
        if (!isCurrent(token) || stage != expected) return false
        stage = next
        return true
    }

    fun finish(token: Long, safe: Boolean): Boolean {
        if (!isCurrent(token) || stage != CookieCleanupStage.SETTLE) return false
        dirty = !safe
        recoveryRequired = !safe
        stage = null
        return true
    }
}

internal data class CookieCleanupOutcome(val completed: Boolean, val safe: Boolean)

/** Real callback sequence used by the Android adapter and fake async-store tests. */
internal class CookieCleanupSequence(
    private val gate: CookieCleanupGeneration,
    private val token: Long,
    private val purgeRequired: Boolean,
    private val purge: ((Boolean) -> Unit) -> Unit,
    private val work: ((Boolean) -> Unit) -> Unit,
    private val settle: (CookieCleanupOutcome) -> Unit,
) {
    fun start(quiesce: ((Boolean) -> Unit) -> Unit) {
        runCatching { quiesce(::onQuiesced) }.onFailure { onQuiesced(false) }
    }

    private fun onQuiesced(safe: Boolean) {
        val next = if (safe && purgeRequired) CookieCleanupStage.PURGE else CookieCleanupStage.WORK
        if (!gate.advance(token, CookieCleanupStage.QUIESCE, next)) return
        if (!safe) {
            finishWork(completed = false, safe = false)
        } else if (purgeRequired) {
            runCatching { purge(::onPurged) }.onFailure { onPurged(false) }
        } else {
            runWork()
        }
    }

    private fun onPurged(success: Boolean) {
        if (!gate.advance(token, CookieCleanupStage.PURGE, CookieCleanupStage.WORK)) return
        if (success) runWork() else finishWork(completed = false, safe = false)
    }

    private fun runWork() {
        runCatching { work { finishWork(it, safe = true) } }
            .onFailure { finishWork(completed = false, safe = false) }
    }

    private fun finishWork(completed: Boolean, safe: Boolean) {
        if (gate.advance(token, CookieCleanupStage.WORK, CookieCleanupStage.SETTLE)) {
            settle(CookieCleanupOutcome(completed, safe))
        }
    }
}
