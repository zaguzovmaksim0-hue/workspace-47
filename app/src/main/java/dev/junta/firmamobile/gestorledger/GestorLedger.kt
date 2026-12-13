package dev.junta.firmamobile.gestorledger

import java.time.Instant

/**
 * Bounded process-local ledger. Caller authenticates the profile and supplies all timestamps and
 * outcomes. No files, account lookups or automatic exports. A full journal never evicts receipts.
 */
internal class GestorLedger {
    private val filings = mutableMapOf<FilingKey, FiledProcedure>()

    @Synchronized
    fun record(entry: FiledProcedure) {
        require(entry.key !in filings) { "Filing already recorded" }
        check(filings.size < MAX_ENTRIES) { "Ledger is full" }
        filings[entry.key] = entry
    }

    /** Compare-and-update the reported status without replacing a newer observation or another profile. */
    @Synchronized
    fun changeStatus(key: FilingKey, expected: FilingStatus, next: FilingStatus): Boolean {
        val previous = filings[key]
        if (previous == null || previous.status != expected) return false
        filings[key] = previous.copy(status = next)
        return true
    }

    /** A receipt may arrive later. Never infer an outcome or attach the code to the wrong profile. */
    @Synchronized
    fun changeVerificationCode(key: FilingKey, expected: String?, next: String?): Boolean {
        val previous = filings[key]
        if (previous == null || previous.verificationCode != expected) return false
        filings[key] = previous.copy(verificationCode = next)
        return true
    }

    /** Removes only this local record. Already-issued snapshots remain with their callers. */
    @Synchronized
    fun remove(key: FilingKey): Boolean = filings.remove(key) != null

    /** Half-open window: consecutive reporting periods neither lose nor double-count a boundary filing. */
    @Synchronized
    fun report(
        profileId: String,
        includeVerificationCodes: Boolean = false,
        fromInclusive: Instant? = null,
        untilExclusive: Instant? = null,
    ): GestorReport {
        checkProfile(profileId)
        require(fromInclusive == null || untilExclusive == null || fromInclusive < untilExclusive)
        val selected = filings.values.asSequence()
            .filter { it.key.profileId == profileId }
            .filter { fromInclusive == null || it.submittedAt >= fromInclusive }
            .filter { untilExclusive == null || it.submittedAt < untilExclusive }
            .map { if (includeVerificationCodes) it else it.copy(verificationCode = null) }
            .sortedWith(compareBy({ it.submittedAt }, { it.key.reference }))
            .toList()
        return GestorReport(profileId, selected)
    }

    companion object {
        const val MAX_ENTRIES = 1_024
    }
}
