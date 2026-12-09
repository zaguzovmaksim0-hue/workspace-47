package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaResultSummary
import dev.junta.firmamobile.afirma.servlet.NativeBatchProtocol
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt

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

internal class NativeBatchSummary(receipt: NativeBatchReceipt) {
    val rows = receipt.entries.map { BatchSummaryRow(it, batchDisplayStatus(it.statusCode)) }
    val completedCount = rows.count { it.status.category == BatchOutcomeCategory.COMPLETED }
    val attentionCount = rows.count { it.status.category == BatchOutcomeCategory.ATTENTION }
    val unknownCount = rows.count { it.status.category == BatchOutcomeCategory.UNKNOWN }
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

@Composable
internal fun NativeBatchResultDetails(receipt: NativeBatchReceipt) {
    var expanded by remember(receipt) { mutableStateOf(false) }
    val summary = remember(receipt) { NativeBatchSummary(receipt) }
    val progress = remember(receipt) { afirmaBatchProgress(receipt) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(progress.progressLabel, progress.positive, progress.documents))
        BatchSummaryCounts(summary)
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.testTag("native-batch-details-toggle"),
        ) {
            Text(
                text = stringResource(
                    if (expanded) R.string.native_batch_details_hide
                    else R.string.native_batch_details_show,
                ),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("native-batch-details"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val originResource = when (receipt.origin) {
                    NativeBatchReceipt.Origin.LOCAL -> R.string.native_batch_origin_local
                    NativeBatchReceipt.Origin.SERVICE -> R.string.native_batch_origin_service
                }
                Text(text = stringResource(originResource))
                summary.rows.forEachIndexed { index, row ->
                    BatchResultRow(index, row)
                }
            }
        }
    }
}

@Composable
private fun BatchSummaryCounts(summary: NativeBatchSummary) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("native-batch-summary"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.wave17_batch_summary_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.wave17_batch_summary_completed, summary.completedCount))
        Text(stringResource(R.string.wave17_batch_summary_attention, summary.attentionCount))
        Text(stringResource(R.string.wave17_batch_summary_unknown, summary.unknownCount))
        Text(
            stringResource(R.string.wave17_batch_summary_caveat),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BatchResultRow(index: Int, row: BatchSummaryRow) {
    val entry = row.entry
    Column(
        modifier = Modifier.fillMaxWidth().testTag("native-batch-result-$index"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = stringResource(R.string.native_batch_id, index + 1, entry.documentLabel),
            modifier = Modifier.fillMaxWidth())
        Text(text = stringResource(row.status.textResource), modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge)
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
}
