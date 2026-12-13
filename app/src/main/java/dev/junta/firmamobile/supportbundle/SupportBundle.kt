package dev.junta.firmamobile.supportbundle

import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.history.OperationKind

/**
 * An on-demand pair of UTF-8 reports for manual review, not a logger or a sharing action.
 * Only bounded counts, allowlisted categories and an optional Android API level can be exported.
 * No device ID, sequence, date, bit of an exception, path, digest or log text is a report field.
 */
internal class SupportBundle private constructor(val json: String, val markdown: String) {
    override fun toString() = "SupportBundle(redacted)"

    companion object {
        const val MAX_EXPORT_BYTES = 4_096
        const val MAX_RECORDS = 1_000
        const val MAX_RECORD_UNITS = 8_192
        const val MAX_TOTAL_UNITS = 128 * 1_024
        private val androidLevels = 26..99

        /**
         * Pass a stable, caller-approved SanitizedLogger.snapshot() off the UI thread. Null means
         * the respective source was not supplied; empty snapshots explicitly report zero observations.
         * Records are individual strings, not a multiline file. Input bounds are UTF-16 code units.
         */
        fun generate(
            androidApi: Int? = null,
            journal: OperationJournalSnapshot? = null,
            records: List<String>? = null,
        ): SupportBundle {
            val summary = SupportSummary(
                androidApi?.takeIf { it in androidLevels },
                journal?.let(::countOperations),
                records?.let(::summarizeBrowser),
            )
            val json = summary.renderJson()
            val markdown = summary.renderMarkdown()
            check(json.toByteArray().size <= MAX_EXPORT_BYTES && markdown.toByteArray().size <= MAX_EXPORT_BYTES)
            return SupportBundle(json, markdown)
        }
    }
}

internal class SupportSummary(
    val androidApi: Int?,
    val operations: List<OperationCount>?,
    val browser: BrowserSummary?,
)

internal class OperationCount(val kind: OperationKind, val outcome: LocalOutcome, val count: Int)

// Stable order independent of chronology. Only the two enum columns survive this boundary.
private fun countOperations(journal: OperationJournalSnapshot): List<OperationCount> {
    val counts = journal.entries.groupingBy { it.kind to it.outcome }.eachCount()
    return OperationKind.entries.flatMap { kind ->
        LocalOutcome.entries.mapNotNull { outcome ->
            counts[kind to outcome]?.let { OperationCount(kind, outcome, it) }
        }
    }
}
