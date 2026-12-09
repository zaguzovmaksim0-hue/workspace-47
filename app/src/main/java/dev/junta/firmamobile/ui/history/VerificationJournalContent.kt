package dev.junta.firmamobile.ui.history

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.ui.JuntaFieldShape
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaTeal
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val SHORT_JOURNAL_ROWS = 3

@Composable
internal fun verificationJournalContent(state: VerificationJournalState, onExport: () -> Unit, onClear: () -> Boolean) {
    // Observe the calendar only while the journal is composed; keep relative filters selected.
    fun sampleJournalCalendar(): Pair<ZoneId, LocalDate> {
        val zone = ZoneId.systemDefault()
        return zone to LocalDate.now(zone)
    }

    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var calendar by remember { mutableStateOf(sampleJournalCalendar()) }
    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                calendar = sampleJournalCalendar()
            }
        }
        val actions = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) calendar = sampleJournalCalendar()
        }
        ContextCompat.registerReceiver(context, receiver, actions, ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycle.addObserver(observer)
        calendar = sampleJournalCalendar()
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    val (zone, today) = calendar
    verificationJournalContent(state, zone, today, onExport, onClear)
}

@Composable
internal fun verificationJournalContent(
    state: VerificationJournalState,
    zone: ZoneId,
    today: LocalDate,
    onExport: () -> Unit,
    onClear: () -> Boolean,
) {
    var filters by remember { mutableStateOf(JournalFilters()) }
    val dates = remember(state.snapshot, zone) { journalAvailableDates(state.snapshot, zone) }
    val list = remember(state.snapshot, filters, zone, today) {
        presentJournalList(state.snapshot, filters.outcome, zone, filters.day, today)
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).testTag("verification-journal-list"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "controls", contentType = "controls") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                journalDaySelector(filters.day, dates) { filters = filters.copy(day = it) }
                journalFilters(filters.outcome, list.counts) { filters = filters.copy(outcome = it) }
                journalCount(list.view)
                journalFilteredScope(list.view)
                journalManagement(state, onExport) { if (onClear()) filters = JournalFilters() }
                journalScopeAndLimits()
                journalEmptyState(list.view, filters.day) { filters = JournalFilters() }
                // Keep a short summary together for accessibility traversal. Never eagerly compose a long journal.
                if (list.rows.size <= SHORT_JOURNAL_ROWS) {
                    list.rows.forEach { row -> key(row.entry.sequence) { journalRow(row) } }
                }
            }
        }
        if (list.rows.size > SHORT_JOURNAL_ROWS) {
            items(list.rows, key = { it.entry.sequence }, contentType = { "operation" }) { journalRow(it) }
        }
    }
}

@Composable
private fun journalManagement(state: VerificationJournalState, onExport: () -> Unit, onClear: () -> Unit) {
    // A fast export can complete between frames: never carry an old clear confirmation across this change.
    var confirmingClear by remember(state.snapshot, state.canClear, state.exportStatus) { mutableStateOf(false) }
    journalActions(state, onExport) { if (state.canClear) confirmingClear = true }
    if (confirmingClear && state.canClear) {
        journalClearConfirmation(
            totalCount = state.snapshot.entries.size,
            onCancel = { confirmingClear = false },
            onConfirm = {
                if (confirmingClear && state.canClear) {
                    confirmingClear = false
                    onClear()
                }
            },
        )
    }
    journalExportStatus(state.exportStatus)
}

@Composable
private fun journalScopeAndLimits() {
    Text(stringResource(R.string.verification_journal_scope), color = JuntaMutedInk,
        style = MaterialTheme.typography.bodySmall)
    journalLimits()
}

@Composable
private fun journalExportStatus(status: JournalExportStatus) {
    journalExportStatusResource(status)?.let { resource ->
        Text(
            stringResource(resource),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("verification-journal-export-status")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun journalRow(row: JournalDatedRow) {
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale) }
    val time = remember(locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale) }
    row.heading?.let {
        Text(date.format(it), modifier = Modifier.padding(top = 8.dp).semantics { heading() },
            color = JuntaInk, style = MaterialTheme.typography.titleSmall)
    }
    val stamp = when {
        row.localTime == null -> stringResource(R.string.wave11_journal_unknown_time)
        row.repeatDate -> stringResource(R.string.wave11_journal_date_time, date.format(row.localTime),
            time.format(row.localTime))
        else -> time.format(row.localTime)
    }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("verification-journal-row-${row.entry.sequence}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HorizontalDivider(color = JuntaHairline)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            journalOutcomeIcon(row.entry.outcome)
            Text(stringResource(R.string.wave11_journal_entry_title, row.entry.sequence),
                color = JuntaInk, style = MaterialTheme.typography.titleSmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(outcomeResource(row.entry.outcome)),
                color = JuntaInk, style = MaterialTheme.typography.bodyMedium)
            Text(stamp, color = JuntaMutedInk, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun outcomeResource(outcome: LocalOutcome) = when (outcome) {
    LocalOutcome.COMPLETED -> R.string.verification_journal_completed
    LocalOutcome.CANCELLED -> R.string.verification_journal_cancelled
    LocalOutcome.FAILED -> R.string.verification_journal_failed
}

@Composable
private fun journalOutcomeIcon(outcome: LocalOutcome) {
    val (icon, tint) = when (outcome) {
        LocalOutcome.COMPLETED -> R.drawable.ic_ui_check_circle to JuntaTeal
        LocalOutcome.CANCELLED -> R.drawable.ic_ui_close to JuntaMutedInk
        LocalOutcome.FAILED -> R.drawable.ic_browser_warning to MaterialTheme.colorScheme.error
    }
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
}

/** The session scope stays visible above; the remaining honest limits open on request. */
@Composable
private fun journalLimits() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-details"),
    ) {
        Text(stringResource(if (expanded) R.string.more_information_hide else R.string.more_information_show))
    }
    if (!expanded) return
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, JuntaFieldShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (resource in listOf(
            R.string.verification_journal_integrity,
            R.string.verification_journal_copies,
            R.string.verification_journal_provider_warning,
        )) {
            Text(
                stringResource(resource),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun journalExportStatusResource(status: JournalExportStatus): Int? = when (status) {
    JournalExportStatus.IDLE -> null
    JournalExportStatus.CHOOSING -> R.string.verification_journal_choosing
    JournalExportStatus.WRITING -> R.string.verification_journal_writing
    JournalExportStatus.EXPORTED -> R.string.verification_journal_exported
    JournalExportStatus.CANCELLED -> R.string.verification_journal_export_cancelled
    JournalExportStatus.FAILED -> R.string.verification_journal_export_failed
}
