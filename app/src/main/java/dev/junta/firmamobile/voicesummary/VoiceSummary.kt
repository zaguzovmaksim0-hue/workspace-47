package dev.junta.firmamobile.voicesummary

import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.errordecoder.Issue
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.history.OperationKind
import java.util.Locale

/** Local access is independent of the certificate's dates, trust and eligibility for a specific operation. */
internal enum class CertificateAccess(val label: VoiceText) {
    NONE(VoiceText.NONE),
    LOCKED(VoiceText.LOCKED),
    UNLOCKING(VoiceText.UNLOCKING),
    UNLOCKED(VoiceText.UNLOCKED),
    LOCKING(VoiceText.LOCKING),
}

/** Project only the status of a bound result row. Never retain identifiers, descriptions or unknown codes. */
internal enum class BatchItem {
    COMPLETE, UNSAVED, FAILED, SKIPPED, UNKNOWN;

    companion object {
        private const val MAX_STATUS_LENGTH = 40

        fun fromCode(code: String?): BatchItem = when (code?.takeIf { it.length <= MAX_STATUS_LENGTH }) {
            "OK", "DONE_AND_SAVED" -> COMPLETE
            "DONE_BUT_NOT_SAVED_YET", "DONE_BUT_SAVED_SKIPPED",
            "DONE_BUT_ERROR_SAVING", "SAVE_ROLLBACKED" -> UNSAVED
            "ERROR_PRE", "ERROR_POST", "KO" -> FAILED
            "NOT_STARTED", "NP", "SKIPPED" -> SKIPPED
            else -> UNKNOWN
        }
    }
}

/**
 * Brief, offline text for a TalkBack overview, not a replacement for individual controls or consent details.
 * Supply the app locale. Output is built only from fixed phrases and bounded counts, never by trying to
 * redact arbitrary text. No names, hashes, timestamps, response bodies or exception messages are needed.
 */
internal class VoiceSummary(private val locale: Locale) {
    fun certificate(access: CertificateAccess, validity: CertificateValidityPresentation?): String {
        val header = access.label.render(locale)
        if (access == CertificateAccess.NONE) return header
        val dates = when (validity?.status) {
            null -> VoiceText.UNKNOWN_DATE.render(locale)
            CertificateValidityStatus.NOT_YET_VALID -> VoiceText.FUTURE.render(locale)
            CertificateValidityStatus.EXPIRED -> VoiceText.EXPIRED.render(locale)
            CertificateValidityStatus.EXPIRING_SOON -> countdown(validity.daysRemaining)
            CertificateValidityStatus.VALID -> VoiceText.IN_PERIOD.render(locale)
        }
        return "$header $dates"
    }

    private fun countdown(days: Long): String = when (days) {
        0L -> VoiceText.TODAY.render(locale)
        1L -> VoiceText.TOMORROW.render(locale)
        in 2L..EXPIRY_WINDOW -> VoiceText.DAYS.render(locale, days.toInt())
        else -> VoiceText.UNKNOWN_DATE.render(locale)
    }

    fun batchReview(documentCount: Int): String = if (documentCount in BATCH_SIZE) {
        VoiceText.REVIEW.render(locale, documentCount)
    } else {
        VoiceText.BAD_SIZE.render(locale)
    }

    /** Receipt entries map via BatchItem.fromCode(it.statusCode). Completion is not proof of delivery. */
    fun batch(results: List<BatchItem>): String {
        if (results.size !in BATCH_SIZE) return VoiceText.NO_RESULT.render(locale)
        val counts = results.groupingBy { it }.eachCount()
        val completed = counts[BatchItem.COMPLETE] ?: 0
        return buildList {
            add(VoiceText.BATCH.render(locale, completed, results.size))
            counts[BatchItem.UNSAVED]?.let { add(VoiceText.UNSAVED.render(locale, it)) }
            counts[BatchItem.FAILED]?.let { add(VoiceText.FAILED.render(locale, it)) }
            counts[BatchItem.SKIPPED]?.let { add(VoiceText.SKIPPED.render(locale, it)) }
            counts[BatchItem.UNKNOWN]?.let { add(VoiceText.UNKNOWN.render(locale, it)) }
            val caution = if (completed == results.size) VoiceText.NOT_DELIVERY else VoiceText.CHECK_RECEIPT
            add(caution.render(locale))
        }.joinToString(" ")
    }

    /** The journal is bounded and ordered by append sequence, even across a device clock rollback. */
    fun history(snapshot: OperationJournalSnapshot, filter: LocalOutcome? = null): String {
        val all = snapshot.entries
        val visible = if (filter == null) all else all.filter { it.outcome == filter }
        if (visible.isEmpty()) {
            val reason = if (all.isEmpty()) VoiceText.EMPTY_HISTORY else VoiceText.EMPTY_FILTER
            return reason.render(locale)
        }
        val latest = visible.last()
        val failed = visible.count { it.outcome == LocalOutcome.FAILED }
        val cancelled = visible.count { it.outcome == LocalOutcome.CANCELLED }
        return buildList {
            add(VoiceText.HISTORY.render(locale, visible.size, all.size))
            if (failed > 0) add(VoiceText.FAILED.render(locale, failed))
            if (cancelled > 0) add(VoiceText.CANCELLATIONS.render(locale, cancelled))
            add(latest.kind.label().render(locale))
            add(latest.outcome.label().render(locale))
            latest.caution()?.let { add(it.render(locale)) }
        }.joinToString(" ")
    }

    fun error(issue: Issue): String = issue.voiceAdvice().render(locale)
}

// The largest browser signing review contains 128 documents. Local history and day counts are smaller.
internal const val MAX_SPOKEN_COUNT = 128
private val BATCH_SIZE = 1..MAX_SPOKEN_COUNT
private const val EXPIRY_WINDOW = 30L

private fun OperationKind.label(): VoiceText = when (this) {
    OperationKind.SIGN -> VoiceText.SIGN
    OperationKind.COSIGN -> VoiceText.COSIGN
    OperationKind.COUNTERSIGN -> VoiceText.COUNTERSIGN
    OperationKind.BATCH -> VoiceText.BATCH_SIGN
    OperationKind.VERIFY -> VoiceText.VERIFY
    OperationKind.IDENTIFY -> VoiceText.IDENTIFY
}

private fun LocalOutcome.label(): VoiceText = when (this) {
    LocalOutcome.COMPLETED -> VoiceText.FINISHED
    LocalOutcome.CANCELLED -> VoiceText.CANCELLED
    LocalOutcome.FAILED -> VoiceText.ATTEMPT_FAILED
}

private fun OperationJournalEntry.caution(): VoiceText? = when (kind) {
    OperationKind.VERIFY -> VoiceText.CHECK_VERDICT.takeIf { outcome == LocalOutcome.COMPLETED }
    OperationKind.IDENTIFY -> VoiceText.CHECK_SIGNIN.takeIf { outcome == LocalOutcome.COMPLETED }
    else -> when (outcome) {
        LocalOutcome.COMPLETED -> VoiceText.NOT_DELIVERY
        LocalOutcome.FAILED -> VoiceText.CHECK_RECEIPT
        LocalOutcome.CANCELLED -> null
    }
}
