package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.time.Instant
import java.time.ZoneId

/** Catalogue actions for the certificate panel; absent where the panel has no catalogue. */
internal class SavedCertificatesActions(
    val state: SavedCertificatesUiState,
    val onAdd: () -> Unit,
    val onSwitch: (StoredCertificateEntry) -> Unit,
    val onRemove: (StoredCertificateEntry) -> Unit,
)

internal val LocalSavedCertificates = staticCompositionLocalOf<SavedCertificatesActions?> { null }

@Composable
internal fun savedCertificatesSection(state: CertificateUiState) {
    val actions = LocalSavedCertificates.current ?: return
    val saved = remember(state, actions.state) { savedCertificateRows(state, actions.state) }
    val clock = savedCatalogueClock(saved)
    var expanded by rememberSaveable(stateSaver = ExpandedIdsSaver) { mutableStateOf(emptySet()) }
    val ids = saved.map { it.entry.id }.toSet()
    val retained = retainSavedDetails(expanded, ids)
    SideEffect { if (expanded != retained) expanded = retained }
    Column(modifier = Modifier.fillMaxWidth().testTag("saved-certificates")) {
        if (compactSavedCertificateEligible(state, actions.state, saved)) {
            val row = saved.single()
            compactSavedCertificateRow(row, clock, row.entry.id in retained, actions.onAdd) {
                expanded = toggleSavedDetails(expanded, ids, row.entry.id)
            }
            return@Column
        }
        if (saved.isNotEmpty()) FirmaSectionRule(
            label = stringResource(R.string.saved_certificates_title),
            count = saved.size.toString(),
            modifier = Modifier.padding(top = 22.dp, bottom = 2.dp),
        )
        val names = saved.map { certificateDisplayNameText(it.displayName) }
        val pattern = stringResource(R.string.saved_certificate_choice_number)
        val choices = remember(names, pattern) { savedCertificateChoices(names, pattern) }
        saved.forEachIndexed { index, row ->
            val choice = choices[index]
            // A moved duplicate must never inherit a confirmation for its former position.
            key(row.entry.id, choice.number, choice.count) {
                savedCertificateRow(
                    row = row,
                    choice = choice,
                    clock = clock,
                    actions = actions,
                    selectionInFlight = state is CertificateUiState.LoadingReference,
                    expanded = row.entry.id in retained,
                ) {
                    expanded = toggleSavedDetails(expanded, ids, row.entry.id)
                }
            }
        }
        actions.state.error?.let { savedImportErrorFeedback(it) }
        if (actions.state.keyDeletionPending) {
            Text(
                stringResource(R.string.keystore_key_deletion_pending),
                modifier = Modifier.padding(top = 10.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (state !is CertificateUiState.NoCertificate) {
            JuntaOutlinedAction(
                text = stringResource(R.string.saved_certificate_add),
                onClick = actions.onAdd,
                modifier = Modifier.padding(top = 14.dp).testTag("add-saved-certificate"),
                iconRes = R.drawable.ic_ui_add,
            )
        }
    }
}

internal fun compactSavedCertificateEligible(
    state: CertificateUiState,
    catalog: SavedCertificatesUiState,
    rows: List<SavedCertificateRowPresentation>,
): Boolean {
    val unlocked = state as? CertificateUiState.Unlocked
    val catalogIdle = !catalog.keyDeletionPending && catalog.activeKey == null
    val catalogReady = catalog.entries.size == 1 && catalog.error == null && catalogIdle
    val row = rows.singleOrNull()
    val reference = row?.entry?.reference
    val rowReady = row != null && row.selected && row.summary != null
    val softwareCertificate = row?.entry?.signingKey == null
    val sameUri = reference != null && unlocked != null && reference.uri == unlocked.reference.uri
    val sameFingerprint = reference?.selectedCertificateSha256 == unlocked?.reference?.selectedCertificateSha256
    val matches = sameUri && sameFingerprint
    val eligibleRow = rowReady && softwareCertificate
    return catalogReady && eligibleRow && matches
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun compactSavedCertificateRow(
    row: SavedCertificateRowPresentation,
    clock: CertificateClockSnapshot,
    expanded: Boolean,
    onAdd: () -> Unit,
    onToggle: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("home-compact-saved-certificate"),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TextButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp).testTag("add-saved-certificate")) {
            Text("+ " + stringResource(R.string.saved_certificate_add))
        }
        wave23SavedDetailsToggle(row, certificateDisplayNameText(row.displayName), expanded, onToggle, compact = true)
    }
    if (expanded) {
        wave23SavedSummary(row, clock)
        wave23SavedDetailsContent(row)
    }
}

/** The catalogue also reports failed removals, so unknown errors must not claim an import happened. */
internal fun CertificateUiError.savedImportFeedback(): Pair<Int, Int> = when (this) {
    CertificateUiError.DOCUMENT_UNAVAILABLE -> R.string.error_document_unavailable to homeRecoveryStep()
    CertificateUiError.UNSUPPORTED_FILE -> R.string.wave17_saved_import_unsupported to homeRecoveryStep()
    CertificateUiError.FILE_TOO_LARGE -> R.string.error_file_too_large to R.string.wave17_saved_import_size_step
    CertificateUiError.PERMISSION_DENIED ->
        R.string.error_permission_denied to R.string.wave17_saved_import_permission_step
    CertificateUiError.STORAGE_FAILURE -> R.string.error_storage to homeRecoveryStep()
    CertificateUiError.CATALOG_FULL -> R.string.error_catalog_full to homeRecoveryStep()
    CertificateUiError.ALREADY_SAVED -> R.string.error_already_saved to homeRecoveryStep()
    else -> R.string.saved_certificate_error to R.string.wave17_saved_import_other_step
}

@Composable
private fun savedImportErrorFeedback(error: CertificateUiError) {
    val (reason, step) = error.savedImportFeedback()
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            .testTag("saved-import-error")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(reason),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(step),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Share one lifecycle-aware timer across the saved list, using its next real validity boundary. */
@Composable
private fun savedCatalogueClock(rows: List<SavedCertificateRowPresentation>): CertificateClockSnapshot {
    val sample = CertificateClockSnapshot(Instant.now(), ZoneId.systemDefault())
    val soonest = rows.mapNotNull { it.summary }.minByOrNull { nextCertificateRefreshMillis(sample, it) }
    return rememberCertificateForegroundClock(soonest)
}

private val ExpandedIdsSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)
private val NarrowRow = 360.dp
private const val LARGE_TEXT_SCALE = 1.5f

@Suppress("LongParameterList")
@Composable
private fun savedCertificateRow(
    row: SavedCertificateRowPresentation,
    choice: SavedCertificateChoice,
    clock: CertificateClockSnapshot,
    actions: SavedCertificatesActions,
    selectionInFlight: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val name = choice.label(stringResource(R.string.saved_certificate_choice_number))
    val prefix = if (row.selected) "current-saved-certificate" else "saved-certificate"
    Column(Modifier.fillMaxWidth().testTag("$prefix-${row.entry.id}")) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp)) {
            if (maxWidth < NarrowRow || LocalDensity.current.fontScale >= LARGE_TEXT_SCALE) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    savedCertificateIdentity(row, name, clock)
                    savedRowActions(row, name, actions, selectionInFlight)
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    savedCertificateIdentity(row, name, clock, Modifier.weight(1f))
                    savedRowActions(row, name, actions, selectionInFlight)
                }
            }
        }
        wave23SavedDetails(row, name, expanded, onToggle)
        FirmaDivider()
    }
}

@Composable
private fun savedCertificateIdentity(
    row: SavedCertificateRowPresentation,
    name: String,
    clock: CertificateClockSnapshot,
    modifier: Modifier = Modifier,
) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        JuntaMonogram(name = name, size = 36.dp)
        Column(Modifier.weight(1f)) {
            Text(name, color = JuntaInk, style = MaterialTheme.typography.titleSmall)
            wave23SavedSummary(row, clock)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun savedRowActions(
    row: SavedCertificateRowPresentation,
    name: String,
    actions: SavedCertificatesActions,
    selectionInFlight: Boolean,
) {
    val entry = row.entry
    val confirmationTarget = "${entry.id}:${entry.revision}"
    var confirmedTarget by rememberSaveable { mutableStateOf<String?>(null) }
    if (confirmedTarget == confirmationTarget) {
        savedCertificateKeyDeletionDialog(
            onConfirm = { confirmedTarget = null; actions.onRemove(entry) },
            onDismiss = { confirmedTarget = null },
            certificateName = name,
            withKey = entry.signingKey != null,
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        savedCertificateUseButton(
            selected = row.selected,
            selectionInFlight = selectionInFlight,
            description = stringResource(R.string.saved_certificate_use_named, name),
        ) {
            actions.onSwitch(entry)
        }
        if (row.removableHere) {
            val remove = stringResource(R.string.saved_certificate_remove_named, name)
            IconButton(
                onClick = { confirmedTarget = confirmationTarget },
                modifier = Modifier.semantics { contentDescription = remove },
            ) {
                Icon(painterResource(R.drawable.ic_ui_delete), null, Modifier.size(20.dp), tint = JuntaMutedInk)
            }
        }
    }
}

@Composable
private fun savedCertificateUseButton(
    selected: Boolean,
    selectionInFlight: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    val label = stringResource(if (selected) R.string.saved_certificate_selected else R.string.saved_certificate_use)
    FirmaCompactKey(
        onClick = onClick,
        style = FirmaKeyStyle.LIGHT,
        shape = CircleShape,
        faceModifier = Modifier.heightIn(min = 36.dp),
        enabled = !selected && !selectionInFlight,
        modifier = Modifier.semantics {
            contentDescription = description
            if (selected) stateDescription = label
        },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                FirmaLed(state = FirmaLedState.ON, size = 7.dp, animate = false)
                Spacer(modifier = Modifier.width(7.dp))
            }
            Text(
                text = AnnotatedString(label),
                modifier = Modifier.weight(1f, fill = false),
                color = if (selected) JuntaInk else Firma.keyLightInk,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
