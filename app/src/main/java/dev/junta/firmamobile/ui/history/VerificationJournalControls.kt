package dev.junta.firmamobile.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.JuntaFieldShape
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val JOURNAL_EXPANDED_FONT_SCALE = 1.5f

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun journalFilters(
    selected: VerificationJournalFilter,
    counts: Map<VerificationJournalFilter, Int>,
    onSelect: (VerificationJournalFilter) -> Unit,
) {
    // Large text gets a whole row rather than competing with adjacent filter labels.
    val expanded = LocalDensity.current.fontScale >= JOURNAL_EXPANDED_FONT_SCALE
    val width = if (expanded) Modifier.fillMaxWidth() else Modifier
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VerificationJournalFilter.entries.forEach { filter ->
            val count = stringResource(R.string.wave11_journal_chip_count, counts.getValue(filter))
            FilterChip(
                selected = filter == selected,
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Firma.elevated,
                    labelColor = JuntaInk,
                    selectedContainerColor = Firma.keyOrange,
                    selectedLabelColor = Firma.keyOrangeInk,
                ),
                onClick = { onSelect(filter) },
                label = { Text(AnnotatedString(stringResource(journalFilterResource(filter))), modifier = width) },
                modifier = width.heightIn(min = 48.dp).cobrePress()
                    .testTag("verification-journal-filter-${filter.name}").semantics { stateDescription = count },
            )
        }
        if (selected != VerificationJournalFilter.ALL) {
            TextButton(
                onClick = { onSelect(VerificationJournalFilter.ALL) },
                modifier = width.heightIn(min = 48.dp).testTag("verification-journal-show-all"),
            ) { Text(AnnotatedString(stringResource(R.string.wave11_journal_reset)), modifier = width) }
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
    val expanded = LocalDensity.current.fontScale >= JOURNAL_EXPANDED_FONT_SCALE
    val width = if (expanded) Modifier.fillMaxWidth() else Modifier
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onExport,
            enabled = state.canExport,
            shape = JuntaFieldShape,
            modifier = width.heightIn(min = 48.dp).testTag("verification-journal-export"),
        ) {
            Text(AnnotatedString(stringResource(R.string.wave15_journal_export_all, state.snapshot.entries.size)),
                modifier = width)
        }
        TextButton(
            onClick = onClearRequest,
            enabled = state.canClear,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = width.heightIn(min = 48.dp).testTag("verification-journal-clear"),
        ) {
            Text(AnnotatedString(stringResource(R.string.wave15_journal_clear_all, state.snapshot.entries.size)),
                modifier = width)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun journalClearConfirmation(totalCount: Int, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(20.dp))
            .padding(12.dp)
            .testTag("verification-journal-clear-confirmation"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.wave15_journal_clear_warning, totalCount),
            color = MaterialTheme.colorScheme.onErrorContainer,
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

@Composable
internal fun journalDaySelector(
    selected: JournalDayFilter,
    dates: List<LocalDate>,
    onSelect: (JournalDayFilter) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val formatter = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val choose: (JournalDayFilter) -> Unit = { expanded = false; onSelect(it) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).cobrePress()
                .testTag("verification-journal-day-selector"),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = JuntaInk, containerColor = Firma.elevated),
        ) {
            Text(
                AnnotatedString(stringResource(
                    R.string.wave18_journal_day_label, journalDayLabel(selected, formatter),
                )),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            journalDayOption(JournalDayFilter.All, selected, formatter, "all", choose)
            journalDayOption(JournalDayFilter.Today, selected, formatter, "today", choose)
            journalDayOption(JournalDayFilter.Yesterday, selected, formatter, "yesterday", choose)
            if (dates.isNotEmpty()) {
                Text(
                    stringResource(R.string.wave18_journal_pick_date),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
                dates.forEach { date ->
                    journalDayOption(JournalDayFilter.Date(date), selected, formatter, date.toString(), choose)
                }
            }
        }
    }
}

@Composable
private fun journalDayOption(
    option: JournalDayFilter,
    selected: JournalDayFilter,
    formatter: DateTimeFormatter,
    tag: String,
    onSelect: (JournalDayFilter) -> Unit,
) {
    DropdownMenuItem(
        text = { Text(AnnotatedString(journalDayLabel(option, formatter)), modifier = Modifier.fillMaxWidth()) },
        onClick = { onSelect(option) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-day-$tag")
            .semantics { this.selected = option == selected },
    )
}

@Composable
private fun journalDayLabel(day: JournalDayFilter, formatter: DateTimeFormatter): String = when (day) {
    JournalDayFilter.All -> stringResource(R.string.wave18_journal_all_days)
    JournalDayFilter.Today -> stringResource(R.string.wave18_journal_today)
    JournalDayFilter.Yesterday -> stringResource(R.string.wave18_journal_yesterday)
    is JournalDayFilter.Date -> formatter.format(day.value)
}

internal object JournalKindSelector {
    @Composable
    fun render(kind: OperationKind?, onSelect: (OperationKind?) -> Unit) {
        var expanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).cobrePress()
                    .testTag("verification-journal-kind-selector"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = JuntaInk, containerColor = Firma.elevated),
            ) {
                Text(
                    AnnotatedString(stringResource(
                        R.string.wave25_journal_kind_label, stringResource(journalKindResource(kind)),
                    )),
                    modifier = Modifier.fillMaxWidth().testTag("verification-journal-kind-label"),
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                (listOf(null) + OperationKind.entries).forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(AnnotatedString(stringResource(journalKindResource(option))), Modifier.fillMaxWidth())
                        },
                        onClick = { expanded = false; onSelect(option) },
                        modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("verification-journal-kind-${option?.name ?: "ALL"}")
                            .semantics { selected = option == kind },
                    )
                }
            }
        }
    }
}

@Composable
internal fun journalEmptyState(
    view: VerificationJournalView,
    day: JournalDayFilter,
    hasActiveFilters: Boolean = day != JournalDayFilter.All || view.isFilterEmpty,
    onReset: () -> Unit,
) {
    if (view.visibleCount != 0) return
    val message = when {
        view.isJournalEmpty -> R.string.verification_journal_empty
        day == JournalDayFilter.All -> R.string.verification_journal_filter_empty
        else -> R.string.wave18_journal_day_empty
    }
    Text(
        stringResource(message), color = JuntaMutedInk, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().background(Firma.elevated, RoundedCornerShape(20.dp)).padding(14.dp),
    )
    if (hasActiveFilters || view.isFilterEmpty) {
        TextButton(
            onClick = onReset,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("verification-journal-reset-filters"),
        ) { Text(AnnotatedString(stringResource(R.string.wave18_journal_reset_filters)), Modifier.fillMaxWidth()) }
    }
}
