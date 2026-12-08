package dev.junta.firmamobile.browser

/**
 * Each observation captures the epoch and a unique publication token.
 * The epoch supplier's monitor serializes sampling, authorizer mutation,
 * publication and explicit revocation with DedicatedOwnerEpoch.advance.
 * A page start may transfer only already selected grants, never a late observation.
 */
internal class ClientAuthObservationGuard(private val currentEpoch: () -> Long) {
    internal class Snapshot(val epoch: Long)
    internal class PageStart(val epoch: Long)
    internal class Entry(val epoch: Long, val revision: Any, val authority: Any)

    private var revision = Any()
    private var current: Snapshot? = null
    private var authority = Any()
    private var pageStart: PageStart? = null

    fun capture(): Entry = synchronized(currentEpoch) { Entry(currentEpoch(), revision, authority) }

    fun <T> capture(select: () -> T): Pair<Entry, T> = synchronized(currentEpoch) {
        capture() to select()
    }

    fun <T> begin(entry: Entry, eligible: Boolean, select: () -> T): Pair<Snapshot?, T?> =
        synchronized(currentEpoch) {
            val snapshot = begin(entry, eligible)
            snapshot to snapshot?.let { select() }
        }

    // Revocation is not publication: the caller must compare the exact selected
    // grant identity (including its single page-start successor) under this lock.
    fun revokeSelected(revoke: () -> Unit) = synchronized(currentEpoch) { revoke() }

    // Unverified owners and non-main-frame callbacks never advance the revision.
    // Captures made during a page transition cannot become observations after it.
    fun begin(entry: Entry, eligible: Boolean = true): Snapshot? = synchronized(currentEpoch) {
        val epoch = currentEpoch()
        val canStart = eligible && pageStart == null
        if (canStart && entry.epoch == epoch && entry.revision === revision) {
            revision = Any()
            Snapshot(entry.epoch).also { current = it }
        } else null
    }

    val admission = Admission()

    // Admission and TLS claim are bound to retirement, not publication revision.
    internal inner class Admission {
        fun isCurrent(entry: Entry): Boolean = ifCurrent(entry) { true } == true

        fun <T> ifCurrent(entry: Entry, action: () -> T): T? = synchronized(currentEpoch) {
            if (pageStart == null && entry.epoch == currentEpoch() && entry.authority === authority) action() else null
        }

        fun beginClaim(entry: Entry, eligible: Boolean): Entry? = ifCurrent(entry) {
            if (eligible) {
                revision = Any()
                current = null
                entry
            } else null
        }
    }

    // Only state mutations belong in ifCurrent. A claimed UI action must run
    // without the epoch monitor, including when it calls back into Chromium.
    fun isCurrent(snapshot: Snapshot): Boolean = ifCurrent(snapshot) { true } == true

    fun <T> ifCurrent(snapshot: Snapshot, action: () -> T): T? = synchronized(currentEpoch) {
        val epoch = currentEpoch()
        if (pageStart == null && current === snapshot && snapshot.epoch == epoch) action() else null
    }

    fun <T> invalidate(action: () -> T): T = synchronized(currentEpoch) {
        revision = Any()
        current = null
        authority = Any()
        pageStart = null
        action()
    }

    fun <T> beginPageStart(select: (Long) -> T): Pair<PageStart, T> = synchronized(currentEpoch) {
        revision = Any()
        current = null
        authority = Any()
        val start = PageStart(currentEpoch()).also { pageStart = it }
        start to select(start.epoch)
    }

    fun finishPageStart(start: PageStart, action: (Long) -> Unit): Unit = synchronized(currentEpoch) {
        val epoch = currentEpoch()
        if (pageStart === start) {
            revision = Any()
            current = null
            authority = Any()
            if (epoch == start.epoch || epoch == start.epoch + 1) {
                try {
                    action(epoch)
                } finally {
                    pageStart = null
                }
            } else {
                pageStart = null
            }
        }
    }
    /**
     * A consumed grant has separate, one-shot delivery authority. Ordinary
     * observations can supersede publication without undoing consumption.
     * Reserve within the same ifCurrent transaction that consumes the grant.
     */
    internal class Dispatch<T : Any>(private val guard: ClientAuthObservationGuard) {
        internal class Reservation<T : Any>(val epoch: Long, val grant: T, internal val authority: Any)

        private var current: Reservation<T>? = null

        fun reserve(snapshot: Snapshot, grant: T): Reservation<T>? = guard.ifCurrent(snapshot) {
            Reservation(snapshot.epoch, grant, guard.authority).also { current = it }
        }

        fun reserveClaim(entry: Entry, grant: T): Reservation<T>? = guard.admission.ifCurrent(entry) {
            Reservation(entry.epoch, grant, guard.authority).also { current = it }
        }

        fun selected(): T? = synchronized(guard.currentEpoch) {
            current?.takeIf(::isLive)?.grant
        }

        // Linearization point for delivery; no external callbacks run here.
        fun take(reservation: Reservation<T>): T? = synchronized(guard.currentEpoch) {
            if (current === reservation) {
                current = null
                reservation.takeIf(::isLive)?.grant
            } else null
        }

        fun cancelIf(matches: (T) -> Boolean) = synchronized(guard.currentEpoch) {
            if (current?.grant?.let(matches) == true) current = null
        }

        fun clear() = synchronized(guard.currentEpoch) { current = null }

        private fun isLive(reservation: Reservation<T>): Boolean =
            guard.pageStart == null && reservation.authority === guard.authority &&
                reservation.epoch == guard.currentEpoch()
    }

}


internal fun ClientAuthObservationGuard.begin(): ClientAuthObservationGuard.Snapshot? = begin(capture())

// A transfer retains exactly one predecessor. Replacement, delivery, clear or a
// second transfer retires the original selection, even without an epoch advance.
internal class ClientAuthGrantIdentity private constructor(private val predecessor: Any?) {
    constructor() : this(null)
    private val token = Any()

    fun transferred(): ClientAuthGrantIdentity = ClientAuthGrantIdentity(token)

    fun matches(selection: ClientAuthGrantIdentity): Boolean = this === selection || predecessor === selection.token
}
