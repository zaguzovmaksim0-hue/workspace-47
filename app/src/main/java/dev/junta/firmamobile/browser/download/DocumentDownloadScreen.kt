package dev.junta.firmamobile.browser.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.docintel.DocumentIntelligenceSheet

@Composable
internal fun DocumentDownloadScreen(
    plan: DocumentDownloadPlan?, presentation: DownloadPresentation,
    onStart: () -> Unit, onSave: () -> Unit, onClose: () -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        val saved = presentation.saved
        if (saved != null) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) { SavedReceiptContent(saved, presentation.fileName, onClose) }
        } else {
            DownloadPresentationUi.Layout(
                details = { DownloadPresentationUi.Details(plan, presentation) },
                actions = {
                    DownloadActions(plan, presentation.state, onStart, onSave, onClose)
                },
            )
        }
    }
}

internal object DownloadPresentationUi {
    @Composable
    fun Layout(details: @Composable () -> Unit, actions: @Composable () -> Unit) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val availableHeight = maxHeight
            // A single scroll surface is safer when even two large-text actions could fill the viewport.
            if (availableHeight < 300.dp) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    details()
                    actions()
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) { details() }
                    // Reserve room for the status/body, even with wrapping action labels.
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = availableHeight / 2)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { actions() }
                }
            }
        }
    }

    @Composable
    fun Details(plan: DocumentDownloadPlan?, presentation: DownloadPresentation) {
        val state = presentation.state
        Text(
            stringResource(R.string.document_download_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        DownloadStatus(state, plan?.replaysForm == true, presentation.problem)
        if (plan != null) {
            Text(presentation.fileName ?: plan.fileName, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag("download-file-name"))
        }
        if (plan != null) {
            DownloadSource(plan, state)
            if (!plan.sameSite) Text(stringResource(R.string.document_download_foreign))
        }
        if (state == DocumentDownloadState.OFFER && plan?.sendsSession == true) {
            Text(stringResource(R.string.document_download_session))
        }
        if (state == DocumentDownloadState.OFFER && plan?.clientIdentity != null) {
            Text(stringResource(R.string.document_download_certificate))
        }
        if (state in setOf(DocumentDownloadState.FETCHING, DocumentDownloadState.COPYING)) {
            CircularProgressIndicator(Modifier.testTag("download-progress"))
        }
        downloadSizeLabel(state, presentation.received)?.let { label ->
            val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, presentation.received)
            Text(stringResource(label, size), modifier = Modifier.testTag("download-size"))
        }
    }

    fun downloadSizeLabel(state: DocumentDownloadState, received: Long): Int? =
        if (received < 0) null else when (state) {
            DocumentDownloadState.FETCHING -> R.string.wave21_download_received_size
            DocumentDownloadState.READY, DocumentDownloadState.PICKING, DocumentDownloadState.SAVE_FAILED ->
                R.string.wave21_download_prepared_size
            else -> null
        }

    fun collapseDownloadSource(state: DocumentDownloadState): Boolean = when (state) {
        DocumentDownloadState.READY, DocumentDownloadState.PICKING, DocumentDownloadState.COPYING,
        DocumentDownloadState.SAVE_FAILED, DocumentDownloadState.SAVED -> true
        else -> false
    }

    @Composable
    private fun DownloadSource(plan: DocumentDownloadPlan, state: DocumentDownloadState) {
        val collapsed = collapseDownloadSource(state)
        var expanded by remember(plan, collapsed) { mutableStateOf(!collapsed) }
        if (collapsed) {
            val disclosureState = stringResource(
                if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
            )
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.heightIn(min = 48.dp).testTag("download-source-toggle").semantics {
                    stateDescription = disclosureState
                },
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                ActionLabel(
                    stringResource(
                        if (expanded) R.string.wave21_download_hide_source else R.string.wave21_download_show_source,
                    ),
                )
            }
        }
        if (expanded) {
            Text(
                stringResource(
                    if (plan.isInline) R.string.document_download_inline_source else R.string.document_download_server,
                    plan.targetOrigin,
                ),
                modifier = Modifier.testTag("download-source"),
            )
        }
    }

    @Composable
    fun ActionLabel(label: String) {
        Box(
            modifier = Modifier.heightIn(min = 48.dp).padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label)
        }
    }
}

internal fun statusMessage(state: DocumentDownloadState, replaysForm: Boolean, problem: DocumentDownloadProblem?): Int =
    when (state) {
        DocumentDownloadState.OFFER -> if (replaysForm) R.string.document_download_offer_form
            else R.string.document_download_offer
        DocumentDownloadState.FETCHING -> R.string.document_download_fetching
        DocumentDownloadState.READY -> R.string.document_download_ready
        DocumentDownloadState.PICKING -> R.string.document_download_picking
        DocumentDownloadState.COPYING -> R.string.document_download_copying
        DocumentDownloadState.SAVED -> R.string.document_download_saved
        DocumentDownloadState.SAVE_FAILED -> R.string.document_download_save_failed
        DocumentDownloadState.FAILED -> failureMessage(problem)
        DocumentDownloadState.EXPIRED -> R.string.wave17_download_expired
    }

private fun failureMessage(problem: DocumentDownloadProblem?): Int = when (problem) {
    DocumentDownloadProblem.AUTHENTICATION -> R.string.wave17_download_auth
    DocumentDownloadProblem.NOT_DOCUMENT -> R.string.document_download_failed_not_document
    DocumentDownloadProblem.TOO_LARGE -> R.string.document_download_failed_too_large
    DocumentDownloadProblem.REDIRECT -> R.string.document_download_failed_redirect
    DocumentDownloadProblem.NETWORK -> R.string.wave17_download_network
    DocumentDownloadProblem.SERVER -> R.string.wave17_download_server
    DocumentDownloadProblem.STORAGE -> R.string.wave17_download_storage
    DocumentDownloadProblem.CANCELLED -> R.string.wave17_download_cancelled
    null -> R.string.wave17_download_unknown
}

internal fun recoveryHint(state: DocumentDownloadState, problem: DocumentDownloadProblem?): Int? = when (state) {
    DocumentDownloadState.FAILED -> when (problem) {
        DocumentDownloadProblem.NETWORK -> R.string.wave17_download_hint_network
        DocumentDownloadProblem.AUTHENTICATION, DocumentDownloadProblem.NOT_DOCUMENT ->
            R.string.wave17_download_hint_auth
        DocumentDownloadProblem.STORAGE -> R.string.wave17_download_hint_storage
        DocumentDownloadProblem.TOO_LARGE -> R.string.wave17_download_hint_large
        DocumentDownloadProblem.REDIRECT -> R.string.wave17_download_hint_redirect
        DocumentDownloadProblem.SERVER, DocumentDownloadProblem.CANCELLED, null -> R.string.wave17_download_hint_server
    }
    DocumentDownloadState.EXPIRED -> R.string.wave17_download_hint_expired
    DocumentDownloadState.SAVE_FAILED -> R.string.wave17_download_hint_save
    else -> null
}

internal fun canStartDownload(state: DocumentDownloadState, hasPlan: Boolean): Boolean =
    state == DocumentDownloadState.OFFER && hasPlan

internal fun canSaveDownload(state: DocumentDownloadState): Boolean =
    state == DocumentDownloadState.READY || state == DocumentDownloadState.SAVE_FAILED

internal fun downloadCloseLabel(state: DocumentDownloadState): Int? = when (state) {
    DocumentDownloadState.PICKING -> null
    DocumentDownloadState.SAVED -> R.string.document_download_done
    DocumentDownloadState.FAILED, DocumentDownloadState.EXPIRED -> R.string.wave17_download_return_portal
    else -> R.string.document_download_cancel
}

@Composable
private fun DownloadStatus(state: DocumentDownloadState, replaysForm: Boolean, problem: DocumentDownloadProblem?) {
    Text(stringResource(statusMessage(state, replaysForm, problem)),
        modifier = Modifier.testTag("download-status").semantics { liveRegion = LiveRegionMode.Polite })
    recoveryHint(state, problem)?.let { hint ->
        Text(stringResource(hint), modifier = Modifier.testTag("download-recovery-hint"))
    }
    if (state == DocumentDownloadState.FAILED || state == DocumentDownloadState.EXPIRED) {
        Text(stringResource(R.string.wave17_download_no_replay))
    }
}

@Composable
private fun DownloadActions(
    plan: DocumentDownloadPlan?, state: DocumentDownloadState,
    onStart: () -> Unit, onSave: () -> Unit, onClose: () -> Unit,
) {
    if (canStartDownload(state, plan != null) && plan != null) Button(
        onClick = onStart, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-start"),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        DownloadPresentationUi.ActionLabel(
            stringResource(
                if (plan.replaysForm) R.string.document_download_start_form
                else R.string.document_download_start,
            ),
        )
    }
    if (canSaveDownload(state)) Button(
        onClick = onSave, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-save"),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) { DownloadPresentationUi.ActionLabel(stringResource(R.string.document_download_save)) }
    val closeLabel = downloadCloseLabel(state)
    if (closeLabel != null) OutlinedButton(
        onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-close"),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        DownloadPresentationUi.ActionLabel(stringResource(closeLabel))
    }
}

@Composable
private fun SavedReceiptContent(saved: SavedDownloadActions, suggestedName: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    var failure by remember(saved) { mutableStateOf<SavedDownloadAction?>(null) }
    val name = saved.displayName ?: suggestedName?.let { stringResource(R.string.saved_receipt_suggested_name, it) }
    Text(
        stringResource(R.string.saved_receipt_title),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.testTag("download-status").semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
    )
    if (name != null) Text(name, style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag("download-file-name"))
    val size = android.text.format.Formatter.formatShortFileSize(context, saved.bytes)
    Text(stringResource(R.string.saved_receipt_size, size))
    val action: (SavedDownloadAction) -> Unit = { kind ->
        failure = kind.takeUnless { saved.launch(it, context::startActivity) }
    }
    Button(onClick = { action(SavedDownloadAction.OPEN) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-open"),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        DownloadPresentationUi.ActionLabel(stringResource(R.string.saved_receipt_open))
    }
    OutlinedButton(onClick = { action(SavedDownloadAction.SHARE) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-share"),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        DownloadPresentationUi.ActionLabel(stringResource(R.string.saved_receipt_share))
    }
    failure?.let {
        val message = if (it == SavedDownloadAction.OPEN) R.string.saved_receipt_open_failed
            else R.string.saved_receipt_share_failed
        Text(stringResource(message), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    DocumentIntelligenceSheet(remember(saved, context) { saved.pdfSource(context.contentResolver) })
    OutlinedButton(
        onClick = onClose,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-close"),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        DownloadPresentationUi.ActionLabel(stringResource(R.string.saved_receipt_return))
    }
}
