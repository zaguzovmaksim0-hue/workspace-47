package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaResultSummary
import dev.junta.firmamobile.afirma.servlet.NativeBatchProtocol
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import java.util.UUID
import java.util.WeakHashMap

internal enum class BatchOutcomeCategory { COMPLETED, ATTENTION, UNKNOWN }

internal enum class BatchDisplayStatus(val category: BatchOutcomeCategory, val textResource: Int) {
    DONE(BatchOutcomeCategory.COMPLETED, R.string.native_batch_status_done),
    OK(BatchOutcomeCategory.COMPLETED, R.string.wave17_batch_status_ok),
    PENDING(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_pending_save),
    SAVE_SKIPPED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_save_skipped),
    SAVE_FAILED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_save_failed),
    PRE_FAILED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_pre_failed),
    POST_FAILED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_post_failed),
    SKIPPED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_skipped),
    NOT_STARTED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_not_started),
    ROLLBACK(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_rollback),
    FAILED(BatchOutcomeCategory.ATTENTION, R.string.native_batch_status_failed),
    UNKNOWN(BatchOutcomeCategory.UNKNOWN, R.string.wave17_batch_status_unknown),
}

internal data class BatchSummaryRow(val entry: NativeBatchReceipt.Entry, val status: BatchDisplayStatus)

internal const val BATCH_RESULT_PAGE_SIZE = 8

internal class NativeBatchSummary(receipt: NativeBatchReceipt) {
    val rows = receipt.entries.map { BatchSummaryRow(it, batchDisplayStatus(it.statusCode)) }
    val completedCount = rows.count { it.status.category == BatchOutcomeCategory.COMPLETED }
    val attentionCount = rows.count { it.status.category == BatchOutcomeCategory.ATTENTION }
    val unknownCount = rows.count { it.status.category == BatchOutcomeCategory.UNKNOWN }
    val attentionRows = rows.withIndex().filter { it.value.status.category != BatchOutcomeCategory.COMPLETED }
    val defaultAttentionOnly = attentionRows.isNotEmpty()

    fun filteredRows(attentionOnly: Boolean): List<IndexedValue<BatchSummaryRow>> =
        if (attentionOnly) attentionRows else rows.withIndex().toList()
}

private fun batchDisplayStatus(code: String): BatchDisplayStatus = when (code) {
    "DONE_AND_SAVED" -> BatchDisplayStatus.DONE
    "OK" -> BatchDisplayStatus.OK
    "DONE_BUT_NOT_SAVED_YET" -> BatchDisplayStatus.PENDING
    "DONE_BUT_SAVED_SKIPPED" -> BatchDisplayStatus.SAVE_SKIPPED
    "DONE_BUT_ERROR_SAVING" -> BatchDisplayStatus.SAVE_FAILED
    "ERROR_PRE" -> BatchDisplayStatus.PRE_FAILED
    "ERROR_POST" -> BatchDisplayStatus.POST_FAILED
    "SKIPPED" -> BatchDisplayStatus.SKIPPED
    "NOT_STARTED", "NP" -> BatchDisplayStatus.NOT_STARTED
    "SAVE_ROLLBACKED" -> BatchDisplayStatus.ROLLBACK
    "KO" -> BatchDisplayStatus.FAILED
    else -> BatchDisplayStatus.UNKNOWN
}

/** A completed item is not an acknowledgement of delivery or administrative acceptance. */
internal fun afirmaBatchProgress(receipt: NativeBatchReceipt): AfirmaResultSummary.Batch {
    val results = receipt.entries.map { NativeBatchProtocol.Outcome(it.documentLabel, it.statusCode) }
    return NativeBatchProtocol.summary(results)
}

internal val AfirmaResultSummary.Batch.progressLabel: Int get() = when (positive) {
    0 -> R.string.wave13_afirma_batch_none
    documents -> R.string.wave13_afirma_batch_all
    else -> R.string.wave13_afirma_batch_some
}

// The protocol has no receipt ID: equal-looking results can belong to different operations.
private object BatchReviewIds {
    private val ids = WeakHashMap<NativeBatchReceipt, String>()

    @Synchronized
    fun forReceipt(receipt: NativeBatchReceipt): String = ids.getOrPut(receipt) { UUID.randomUUID().toString() }
}

private class BatchReviewState(filter: MutableState<Boolean>, count: MutableIntState, private val total: Int) {
    var attentionOnly by filter
        private set
    var visibleCount by count
        private set

    fun selectFilter(value: Boolean) {
        if (attentionOnly != value) {
            attentionOnly = value
            visibleCount = minOf(BATCH_RESULT_PAGE_SIZE, total)
        }
    }

    fun showMore() {
        visibleCount = minOf(visibleCount + BATCH_RESULT_PAGE_SIZE, total)
    }
}

@Composable
private fun rememberBatchReview(summary: NativeBatchSummary): BatchReviewState {
    val filter = rememberSaveable { mutableStateOf(summary.defaultAttentionOnly) }
    val count = rememberSaveable { mutableIntStateOf(minOf(BATCH_RESULT_PAGE_SIZE, summary.rows.size)) }
    return remember(summary, filter, count) { BatchReviewState(filter, count, summary.rows.size) }
}

@Composable
internal fun NativeBatchResultDetails(receipt: NativeBatchReceipt) {
    val id = remember(receipt) { BatchReviewIds.forReceipt(receipt) }
    val holder = rememberSaveableStateHolder()
    var previousId by rememberSaveable { mutableStateOf(id) }
    if (previousId != id) SideEffect {
        holder.removeState(previousId)
        previousId = id
    }
    // Only presentation flags are saved, never document labels, IDs or status descriptions.
    holder.SaveableStateProvider(id) { BatchReceiptReview(receipt) }
}

@Composable
private fun BatchReceiptReview(receipt: NativeBatchReceipt) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val summary = remember(receipt) { NativeBatchSummary(receipt) }
    val review = rememberBatchReview(summary)
    val progress = remember(receipt) { afirmaBatchProgress(receipt) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(progress.progressLabel, progress.positive, progress.documents), Modifier.fillMaxWidth())
        BatchSummaryCounts(summary)
        TextButton(
            onClick = { expanded = !expanded },
            modifier = consentActionModifier(Modifier.testTag("native-batch-details-toggle")),
        ) {
            ConsentActionLabel(
                stringResource(
                    if (expanded) R.string.native_batch_details_hide
                    else R.string.native_batch_details_show,
                ),
            )
        }
        if (expanded) ExpandedBatchResults(receipt.origin, summary, review)
    }
}

@Composable
private fun ExpandedBatchResults(
    origin: NativeBatchReceipt.Origin,
    summary: NativeBatchSummary,
    review: BatchReviewState,
) {
    val filtered = remember(summary, review.attentionOnly) { summary.filteredRows(review.attentionOnly) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("native-batch-details"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val originResource = when (origin) {
            NativeBatchReceipt.Origin.LOCAL -> R.string.native_batch_origin_local
            NativeBatchReceipt.Origin.SERVICE -> R.string.native_batch_origin_service
        }
        Text(stringResource(originResource), Modifier.fillMaxWidth())
        BatchResultFilters(review.attentionOnly, review::selectFilter)
        if (filtered.isEmpty()) {
            Text(stringResource(R.string.wave20_batch_attention_empty), Modifier.fillMaxWidth())
        }
        filtered.take(review.visibleCount).forEach { (index, row) ->
            key(index) { BatchResultRow(index, row) }
        }
        if (filtered.size > review.visibleCount) {
            TextButton(
                onClick = review::showMore,
                modifier = consentActionModifier(Modifier.testTag("native-batch-show-more")),
            ) {
                ConsentActionLabel(stringResource(R.string.wave20_batch_show_more))
            }
        }
    }
}

@Composable
private fun BatchResultFilters(attentionOnly: Boolean, onFilter: (Boolean) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        FilterChip(
            selected = attentionOnly,
            onClick = { onFilter(true) },
            label = { Text(stringResource(R.string.wave20_batch_attention_filter), Modifier.fillMaxWidth()) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("native-batch-filter-attention"),
        )
        FilterChip(
            selected = !attentionOnly,
            onClick = { onFilter(false) },
            label = { Text(stringResource(R.string.wave20_batch_all_filter), Modifier.fillMaxWidth()) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("native-batch-filter-all"),
        )
    }
}

@Composable
private fun BatchSummaryCounts(summary: NativeBatchSummary) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("native-batch-summary"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.wave17_batch_summary_title), Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.wave17_batch_summary_completed, summary.completedCount), Modifier.fillMaxWidth())
        Text(stringResource(R.string.wave17_batch_summary_attention, summary.attentionCount), Modifier.fillMaxWidth())
        Text(stringResource(R.string.wave17_batch_summary_unknown, summary.unknownCount), Modifier.fillMaxWidth())
        Text(
            stringResource(R.string.wave17_batch_summary_caveat),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BatchResultRow(index: Int, row: BatchSummaryRow) {
    val entry = row.entry
    var technicalExpanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("native-batch-result-$index"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = stringResource(R.string.native_batch_id, index + 1, entry.documentLabel),
            modifier = Modifier.fillMaxWidth())
        Text(
            text = stringResource(row.status.textResource),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge,
        )
        TextButton(
            onClick = { technicalExpanded = !technicalExpanded },
            modifier = consentActionModifier(Modifier.testTag("native-batch-technical-$index")),
        ) {
            ConsentActionLabel(stringResource(
                if (technicalExpanded) R.string.wave20_batch_technical_hide
                else R.string.wave20_batch_technical_show,
            ))
        }
        if (technicalExpanded) {
            BatchTechnicalDetails(entry)
        }
    }
}

@Composable
private fun BatchTechnicalDetails(entry: NativeBatchReceipt.Entry) {
    Text(
        text = stringResource(R.string.native_batch_status, entry.statusCode),
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    entry.description?.let { description ->
        Text(
            text = stringResource(R.string.native_batch_description, description),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
