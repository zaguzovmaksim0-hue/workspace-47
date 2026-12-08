package dev.junta.firmamobile.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.JuntaFieldShape
import dev.junta.firmamobile.ui.theme.JuntaMutedInk

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun journalFilters(
    selected: VerificationJournalFilter,
    counts: Map<VerificationJournalFilter, Int>,
    onSelect: (VerificationJournalFilter) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VerificationJournalFilter.entries.forEach { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(journalFilterResource(filter)))
                        Text(stringResource(R.string.wave11_journal_chip_count, counts.getValue(filter)))
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-filter-${filter.name}"),
            )
        }
        if (selected != VerificationJournalFilter.ALL) {
            TextButton(
                onClick = { onSelect(VerificationJournalFilter.ALL) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-show-all"),
            ) { Text(stringResource(R.string.wave11_journal_reset)) }
        }
    }
}

private fun journalFilterResource(filter: VerificationJournalFilter): Int = when (filter) {
    VerificationJournalFilter.ALL -> R.string.verification_journal_filter_all
    VerificationJournalFilter.COMPLETED -> R.string.verification_journal_filter_completed
    VerificationJournalFilter.CANCELLED -> R.string.verification_journal_filter_cancelled
    VerificationJournalFilter.FAILED -> R.string.verification_journal_filter_failed
}

@Composable
internal fun journalCount(view: VerificationJournalView) {
    Text(
        stringResource(R.string.verification_journal_count, view.visibleCount, view.totalCount),
        color = JuntaMutedInk,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("verification-journal-count").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun journalFilteredScope(view: VerificationJournalView) {
    if (view.visibleCount < view.totalCount) {
        Text(
            stringResource(R.string.wave15_journal_filtered_scope, view.totalCount),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("verification-journal-filtered-scope"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun journalActions(state: VerificationJournalState, onExport: () -> Unit, onClearRequest: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onExport,
            enabled = state.canExport,
            shape = JuntaFieldShape,
            modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-export"),
        ) { Text(stringResource(R.string.wave15_journal_export_all, state.snapshot.entries.size)) }
        TextButton(
            onClick = onClearRequest,
            enabled = state.canClear,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-clear"),
        ) { Text(stringResource(R.string.wave15_journal_clear_all, state.snapshot.entries.size)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun journalClearConfirmation(totalCount: Int, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, JuntaFieldShape)
            .padding(12.dp)
            .testTag("verification-journal-clear-confirmation"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.wave15_journal_clear_warning, totalCount),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-clear-cancel"),
            ) { Text(stringResource(R.string.verification_journal_clear_cancel)) }
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-clear-confirm"),
            ) { Text(stringResource(R.string.verification_journal_clear_confirm)) }
        }
    }
}
