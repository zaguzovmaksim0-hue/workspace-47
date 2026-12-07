package dev.junta.firmamobile.browser

import java.security.MessageDigest

internal enum class NativeAfirmaOutcome { NotApplicable, Consumed, Duplicate, Rejected }

/** Main-thread document ledger. A full ledger fails closed instead of evicting live tombstones. */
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
    ) {
        val origin: String get() = token.origin
    }
    private var owner: Owner? = null
    private var epoch = Long.MIN_VALUE
    private val entries = mutableListOf<Entry<Owner>>()
    var reservation: Reservation<Owner>? = null
        private set
    val isPreparing: Boolean get() = reservation != null
    val size: Int get() = entries.size

    fun reserve(
        source: Reservation<Owner>,
        canonicalUri: String,
        transactionId: String?,
        eligible: Boolean,
        busy: Boolean,
    ): NativeAfirmaOutcome {
        if (!eligible) return NativeAfirmaOutcome.Rejected
        if (owner !== source.owner || epoch != source.epoch) {
            clear()
            owner = source.owner
            epoch = source.epoch
        }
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

    fun isDuplicate(source: Reservation<Owner>, uri: String): Boolean {
        val sameDocument = owner === source.owner && epoch == source.epoch
        val fingerprint = digest(uri)
        return sameDocument && entries.any { it.origin == source.origin && it.digest == fingerprint }
    }

    fun owns(token: Reservation<Owner>): Boolean = reservation === token

    fun release(token: Reservation<Owner>) {
        if (owns(token)) reservation = null
    }

    /** Bind the actual response identity, independently of the destructive retrieval key. */
    fun claimResponse(token: Reservation<Owner>, sessionId: String): Boolean {
        val entry = entries.singleOrNull { it.token === token } ?: return false
        val transaction = digest(sessionId)
        val compatible = entry.transaction == null || entry.transaction == transaction
        val available = compatible &&
            entries.none { it !== entry && it.origin == token.origin && it.transaction == transaction }
        if (available) entry.transaction = transaction
        return available
    }

    /** Only an unstarted handoff may roll back its own reservation. */
    fun rollback(token: Reservation<Owner>) {
        if (owns(token)) {
            entries.removeAll { it.token === token }
            reservation = null
        }
    }

    fun cancelPreparation() {
        reservation = null
    }

    fun clear() {
        cancelPreparation()
        entries.clear()
        owner = null
        epoch = Long.MIN_VALUE
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
