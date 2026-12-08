package dev.junta.firmamobile.browser

import java.security.MessageDigest

internal enum class NativeAfirmaOutcome { NotApplicable, Consumed, Duplicate, Rejected }

/** UI and deferred-response ledger. A full ledger refuses new entries rather than evicting live tombstones. */
internal class NativeAfirmaAdmission<Owner : Any>(private val capacity: Int = 128) {
    internal class Reservation<Owner>(
        val owner: Owner,
        val epoch: Long,
        val origin: String,
        val page: String = origin,
    )
    private class Entry<Owner>(
        val token: Reservation<Owner>,
        val digest: String,
        var transaction: String?,
        var responseEligible: Boolean = true,
    ) {
        val origin: String get() = token.origin
    }
    private var owner: Owner? = null
    private var epoch = Long.MIN_VALUE
    private val entries = mutableListOf<Entry<Owner>>()
    @get:Synchronized
    var reservation: Reservation<Owner>? = null
        private set
    val isPreparing: Boolean get() = reservation != null
    @get:Synchronized
    val size: Int get() = entries.size

    @Synchronized
    fun reserve(
        source: Reservation<Owner>,
        canonicalUri: String,
        transactionId: String?,
        eligible: Boolean,
        busy: Boolean,
    ): NativeAfirmaOutcome {
        if (!eligible || !bindDocument(source, busy)) return NativeAfirmaOutcome.Rejected
        val digest = digest(canonicalUri)
        val transaction = transactionId?.let(::digest)
        val sameTransaction = transaction != null &&
            entries.any { it.origin == source.origin && it.transaction == transaction }
        return when {
            entries.any { it.origin == source.origin && it.digest == digest } -> NativeAfirmaOutcome.Duplicate
            sameTransaction -> NativeAfirmaOutcome.Rejected
            busy || isPreparing || entries.size >= capacity -> NativeAfirmaOutcome.Rejected
            else -> {
                entries += Entry(source, digest, transaction)
                reservation = source
                NativeAfirmaOutcome.Consumed
            }
        }
    }

    @Synchronized
    fun isDuplicate(source: Reservation<Owner>, uri: String): Boolean {
        val sameDocument = owner === source.owner && epoch == source.epoch
        if (!sameDocument) return false
        val fingerprint = digest(uri)
        return entries.any { it.origin == source.origin && it.digest == fingerprint }
    }

    @Synchronized
    fun owns(token: Reservation<Owner>): Boolean = reservation === token

    @Synchronized
    fun release(token: Reservation<Owner>) {
        if (owns(token)) reservation = null
    }

    /** Bind the actual response identity, independently of the destructive retrieval key. */
    @Synchronized
    fun claimResponse(token: Reservation<Owner>, sessionId: String): Boolean {
        val entry = entries.singleOrNull { it.token === token && it.responseEligible } ?: return false
        val transaction = digest(sessionId)
        val compatible = entry.transaction == null || entry.transaction == transaction
        val available = compatible &&
            entries.none { it !== entry && it.origin == token.origin && it.transaction == transaction }
        if (available) entry.transaction = transaction
        return available
    }

    /** Only an unstarted handoff may roll back its own reservation. */
    @Synchronized
    fun rollback(token: Reservation<Owner>) {
        if (owns(token)) {
            entries.removeAll { it.token === token }
            reservation = null
        }
    }

    @Synchronized
    fun cancelPreparation() {
        reservation?.let { token -> entries.firstOrNull { it.token === token }?.responseEligible = false }
        reservation = null
    }

    @Synchronized
    fun clear() {
        cancelPreparation()
        entries.clear()
        owner = null
        epoch = Long.MIN_VALUE
    }

    private fun bindDocument(source: Reservation<Owner>, busy: Boolean): Boolean {
        val same = owner === source.owner && epoch == source.epoch
        val stale = owner != null && (source.epoch < epoch || source.epoch == epoch && source.owner !== owner)
        val allowed = source.epoch >= 0 && !stale && (same || !busy)
        if (allowed && !same) {
            clear()
            owner = source.owner
            epoch = source.epoch
        }
        return allowed
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
