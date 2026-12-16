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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

private const val SHORT_JOURNAL_ROWS = 3
private const val MANAGEMENT_KEY = "management"

@Composable
internal fun verificationJournalContent(
    state: VerificationJournalState,
    onExport: () -> Unit,
    onClear: () -> Boolean,
) {
    verificationJournalContent(state, onExport, onClear, JournalViewport.rememberViewport())
}

@Composable
internal fun verificationJournalContent(
    state: VerificationJournalState,
    onExport: () -> Unit,
    onClear: () -> Boolean,
    viewport: JournalViewport,
    header: (@Composable () -> Unit)? = null,
) {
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
    viewport.render(state, zone, today, onExport, onClear, header)
}

@Composable
internal fun verificationJournalContent(
    state: VerificationJournalState,
    zone: ZoneId,
    today: LocalDate,
    onExport: () -> Unit,
    onClear: () -> Boolean,
) {
    JournalViewport.rememberViewport().render(state, zone, today, onExport, onClear)
}

/** Keep the selected filters and the lazy viewport together; only explicit changes request a reset. */
internal class JournalViewport(
    val scrollState: LazyListState,
    initialFilters: JournalFilters = JournalFilters(),
) {
    var filters by mutableStateOf(initialFilters)
        private set

    fun changeFilters(next: JournalFilters) {
        if (next != filters) {
            filters = next
            // Override lazy key anchoring in the same remeasure as the new filtered rows.
            scrollState.requestScrollToItem(0)
        }
    }

    private fun resetAfterClear() {
        filters = JournalFilters()
        scrollState.requestScrollToItem(0)
    }

    @Suppress("LongParameterList")
    @Composable
    fun render(
        state: VerificationJournalState,
        zone: ZoneId,
        today: LocalDate,
        onExport: () -> Unit,
        onClear: () -> Boolean,
        header: (@Composable () -> Unit)? = null,
    ) {
        val dates = remember(state.snapshot, zone) { journalAvailableDates(state.snapshot, zone) }
        val list = remember(state.snapshot, filters, zone, today) {
            presentJournalList(state.snapshot, filters, zone, today)
        }
        val clear: () -> Unit = { if (onClear()) resetAfterClear() }
        Column(modifier = Modifier.fillMaxWidth()) {
            if (state.snapshot.entries.size > SHORT_JOURNAL_ROWS) {
                managementShortcut(list)
            }
            LazyColumn(
                state = scrollState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).testTag("verification-journal-list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                journalItems(state, dates, list, onExport, clear, header)
            }
        }
    }

    @Composable
    private fun managementShortcut(list: JournalListPresentation) {
        val scope = rememberCoroutineScope()
        val managementVisible by remember(scrollState) {
            derivedStateOf {
                val visible = scrollState.layoutInfo.visibleItemsInfo
                visible.firstOrNull()?.key == MANAGEMENT_KEY ||
                    (!scrollState.canScrollForward && visible.any { it.key == MANAGEMENT_KEY })
            }
        }
        val returnIndex = if (list.rows.isNotEmpty()) 1 else 0
        val shortcutLabel = when {
            !managementVisible -> R.string.wave21_journal_management
            list.rows.isNotEmpty() -> R.string.wave21_journal_back_to_entries
            else -> R.string.wave21_journal_back_to_overview
        }
        JournalReadingSections.shortcut(shortcutLabel) {
            scope.launch { scrollState.scrollToItem(if (managementVisible) returnIndex else list.rows.size + 1) }
        }
    }

    @Suppress("LongParameterList")
    private fun LazyListScope.journalItems(
        state: VerificationJournalState,
        dates: List<LocalDate>,
        list: JournalListPresentation,
        onExport: () -> Unit,
        onClear: () -> Unit,
        header: (@Composable () -> Unit)? = null,
    ) {
        val shortJournal = state.snapshot.entries.size <= SHORT_JOURNAL_ROWS
        item(key = "controls", contentType = "controls") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                header?.invoke()
                JournalReadingSections.overview(filters, dates, list, ::changeFilters)
                if (shortJournal) {
                    shortJournalRows(state, list, onExport, onClear)
                }
            }
        }
        if (!shortJournal) {
            items(list.rows, key = { it.entry.sequence }, contentType = { "operation" }) { journalRow(it) }
            item(key = MANAGEMENT_KEY, contentType = MANAGEMENT_KEY) {
                JournalReadingSections.management(state, list.view, onExport, onClear)
            }
        }
    }

    @Composable
    private fun shortJournalRows(
        state: VerificationJournalState,
        list: JournalListPresentation,
        onExport: () -> Unit,
        onClear: () -> Unit,
    ) {
        // Bounded group keeps short journals traversable by existing accessibility clients.
        list.rows.forEach { row -> key(row.entry.sequence) { journalRow(row) } }
        JournalReadingSections.management(state, list.view, onExport, onClear)
    }

    companion object {
        /** Save filters and scroll at the lifetime of the caller, not the rendered list. */
        @Composable
        fun rememberViewport(): JournalViewport {
            val scrollState = rememberLazyListState()
            return rememberSaveable(saver = saver(scrollState)) { JournalViewport(scrollState) }
        }

        fun saver(scrollState: LazyListState) = listSaver<JournalViewport, String>(
            save = { listOf(it.filters.outcome.name, encodeDay(it.filters.day), it.filters.kind?.name.orEmpty()) },
            restore = {
                JournalViewport(
                    scrollState,
                    JournalFilters(
                        outcome = VerificationJournalFilter.valueOf(it[0]),
                        day = decodeDay(it[1]),
                        kind = it[2].takeIf(String::isNotEmpty)?.let { name -> OperationKind.valueOf(name) },
                    ),
                )
            },
        )

        private fun encodeDay(day: JournalDayFilter): String = when (day) {
            JournalDayFilter.All -> "all"
            JournalDayFilter.Today -> "today"
            JournalDayFilter.Yesterday -> "yesterday"
            is JournalDayFilter.Date -> day.value.toString()
        }

        private fun decodeDay(day: String): JournalDayFilter = when (day) {
            "all" -> JournalDayFilter.All
            "today" -> JournalDayFilter.Today
            "yesterday" -> JournalDayFilter.Yesterday
            else -> JournalDayFilter.Date(LocalDate.parse(day))
        }
    }
}

private object JournalReadingSections {
    @Composable
    fun shortcut(label: Int, onClick: () -> Unit) {
        TextButton(
            onClick = onClick,
            modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-management-shortcut"),
        ) {
            Text(stringResource(label))
        }
    }

    @Composable
    fun overview(
        filters: JournalFilters,
        dates: List<LocalDate>,
        list: JournalListPresentation,
        onChange: (JournalFilters) -> Unit,
    ) {
        Column(
            modifier = Modifier.testTag("verification-journal-overview"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.wave21_journal_short_scope), color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall)
            journalDaySelector(filters.day, dates) { onChange(filters.copy(day = it)) }
            JournalKindSelector.render(filters.kind) { onChange(filters.copy(kind = it)) }
            journalCount(list.view)
            journalFilters(filters.outcome, list.counts) { onChange(filters.copy(outcome = it)) }
            journalEmptyState(list.view, filters.day, filters != JournalFilters()) { onChange(JournalFilters()) }
        }
    }

    @Composable
    fun management(
        state: VerificationJournalState,
        view: VerificationJournalView,
        onExport: () -> Unit,
        onClear: () -> Unit,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("verification-journal-management"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HorizontalDivider(color = JuntaHairline)
            Text(stringResource(R.string.wave21_journal_management), color = JuntaInk,
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            journalFilteredScope(view)
            journalManagement(state, onExport, onClear)
            journalScopeAndLimits()
        }
    }
}

@Composable
private fun journalManagement(state: VerificationJournalState, onExport: () -> Unit, onClear: () -> Unit) {
    // Never carry a pending confirmation across a snapshot or export-status change.
    val confirmation = remember(state.snapshot, state.canClear, state.exportStatus) { JournalClearConfirmation(state) }
    val currentState by rememberUpdatedState(state)
    DisposableEffect(confirmation) { onDispose { confirmation.cancel() } }
    journalActions(state, onExport, confirmation::request)
    if (confirmation.pending && state.canClear) {
        journalClearConfirmation(
            totalCount = state.snapshot.entries.size,
            onCancel = confirmation::cancel,
            onConfirm = { confirmation.confirm(currentState, onClear) },
        )
    }
    journalExportStatus(state.exportStatus)
}

/** UI-only, single-use intent tied to the exact detached snapshot and export state. */
internal class JournalClearConfirmation(private val requestedFor: VerificationJournalState) {
    var pending by mutableStateOf(false)
        private set

    fun request() {
        pending = requestedFor.canClear
    }

    fun cancel() {
        pending = false
    }

    fun confirm(current: VerificationJournalState, onClear: () -> Unit) {
        val sameSnapshotAndStatus = current.snapshot === requestedFor.snapshot &&
            current.exportStatus == requestedFor.exportStatus
        val valid = pending && current.canClear && sameSnapshotAndStatus
        cancel()
        if (valid) onClear()
    }
}

@Composable
private fun journalScopeAndLimits() {
    Text(stringResource(R.string.verification_journal_scope), color = JuntaMutedInk,
        style = MaterialTheme.typography.bodySmall)
    journalLimits()
}

@Composable
private fun journalExportStatus(status: JournalExportStatus) {
    val resource = when (status) {
        JournalExportStatus.IDLE -> null
        JournalExportStatus.CHOOSING -> R.string.verification_journal_choosing
        JournalExportStatus.WRITING -> R.string.verification_journal_writing
        JournalExportStatus.EXPORTED -> R.string.verification_journal_exported
        JournalExportStatus.CANCELLED -> R.string.verification_journal_export_cancelled
        JournalExportStatus.FAILED -> R.string.verification_journal_export_failed
    }
    resource?.let {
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
    val locale = effectiveHomeLocale(LocalConfiguration.current)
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
        modifier = Modifier.fillMaxWidth().testTag("verification-journal-row-${row.entry.sequence}")
            .background(Firma.elevated, RoundedCornerShape(20.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            journalOutcomeIcon(row.entry.outcome)
            Text(
                AnnotatedString(stringResource(R.string.wave11_journal_entry_title, row.entry.sequence)),
                modifier = Modifier.weight(1f, fill = false),
                color = JuntaMutedInk, style = MaterialTheme.typography.labelMedium,
            )
        }
        Text(
            AnnotatedString(stringResource(journalKindResource(row.entry.kind))),
            color = JuntaInk, style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth().testTag("verification-journal-row-kind-${row.entry.sequence}"),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(AnnotatedString(stringResource(outcomeResource(row.entry.outcome))),
                color = JuntaInk, style = MaterialTheme.typography.bodyMedium)
            Text(AnnotatedString(stamp), color = JuntaMutedInk, style = MaterialTheme.typography.bodySmall)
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
        LocalOutcome.COMPLETED -> R.drawable.ic_ui_check_circle to Firma.statusText
        LocalOutcome.CANCELLED -> R.drawable.ic_ui_close to JuntaMutedInk
        LocalOutcome.FAILED -> R.drawable.ic_browser_warning to MaterialTheme.colorScheme.error
    }
    Icon(
        painterResource(icon), contentDescription = null, tint = tint,
        modifier = Modifier.size(32.dp).background(Firma.surface, CircleShape).padding(6.dp),
    )
}

/** The session scope stays visible above; the remaining honest limits open on request. */
@Composable
private fun journalLimits() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.heightIn(min = 48.dp).cobrePress().testTag("verification-journal-details"),
    ) {
        Text(stringResource(if (expanded) R.string.more_information_hide else R.string.more_information_show))
    }
    if (!expanded) return
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(Firma.elevated, RoundedCornerShape(20.dp))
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
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
