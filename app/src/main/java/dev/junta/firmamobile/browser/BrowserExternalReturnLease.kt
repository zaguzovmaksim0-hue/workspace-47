package dev.junta.firmamobile.browser

import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.time.Duration
import java.util.UUID

/** One app-launched external activity may return to its original browser owner.
 * This lease is not signing consent, a TLS grant or permission to replay POST.
 */
class BrowserExternalReturnLease<Owner : Any>(
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
) {
    private class Pending<Owner>(val owner: Owner, val epoch: Long) {
        val token: UUID = UUID.randomUUID()
        var started: Long? = null
        var departed = false
    }
    private var pending: Pending<Owner>? = null

    @Synchronized
    fun begin(owner: Owner, epoch: Long): UUID {
        val lease = Pending(owner, epoch)
        pending = lease
        lease.started = runCatching(monotonicNanos).getOrNull()
        if (lease.started == null && pending === lease) pending = null
        return lease.token
    }

    @Synchronized
    fun cancel(token: UUID) {
        if (pending?.token == token) pending = null
    }

    @Synchronized
    fun invalidate() { pending = null }

    /** Observation cannot consume or invalidate another frame's lease. */
    @Synchronized
    fun matches(owner: Owner, epoch: Long): Boolean {
        val lease = pending ?: return false
        return lease.owner === owner && lease.epoch == epoch && isWithinLifetime(lease) && pending === lease
    }

    @Synchronized
    fun isValid(owner: Owner, epoch: Long): Boolean {
        val lease = pending ?: return false
        val valid = matches(owner, epoch)
        if (!valid && pending === lease) pending = null
        return valid && pending === lease
    }

    private fun isWithinLifetime(lease: Pending<Owner>): Boolean {
        val start = lease.started ?: return false
        return runCatching {
            !MonotonicSecurityTime.isExpiredOrInvalid(start, LIFETIME.toNanos(), monotonicNanos())
        }.getOrDefault(false)
    }

    @Synchronized
    fun markDeparture(owner: Owner, epoch: Long): Boolean {
        val lease = pending?.takeIf { isValid(owner, epoch) && !it.departed } ?: return false
        lease.departed = true
        return true
    }

    /** Some pickers are overlays and never stop the Activity. Their result
     * must not leave a lease that authorizes an unrelated later background. */
    @Synchronized
    fun finish(token: UUID) {
        val lease = pending ?: return
        if (lease.token == token && !lease.departed) pending = null
    }

    @Synchronized
    fun consume(owner: Owner, epoch: Long): Boolean {
        if (!isValid(owner, epoch)) return false
        val departed = pending?.departed == true
        pending = null
        return departed
    }

    private companion object { val LIFETIME: Duration = Duration.ofMinutes(5) }
}
