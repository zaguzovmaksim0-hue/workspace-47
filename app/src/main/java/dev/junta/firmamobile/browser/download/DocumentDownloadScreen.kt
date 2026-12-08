package dev.junta.firmamobile.browser.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

@Composable
internal fun DocumentDownloadScreen(
    plan: DocumentDownloadPlan?, presentation: DownloadPresentation,
    onStart: () -> Unit, onSave: () -> Unit, onClose: () -> Unit,
) {
    val state = presentation.state
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (presentation.saved != null) {
                SavedReceiptContent(presentation.saved, presentation.fileName, onClose)
                return@Column
            }
            Text(stringResource(R.string.document_download_title), style = MaterialTheme.typography.headlineSmall)
            if (plan != null) {
                Text(presentation.fileName ?: plan.fileName, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("download-file-name"))
                Text(stringResource(
                    if (plan.isInline) R.string.document_download_inline_source else R.string.document_download_server,
                    plan.targetOrigin,
                ))
                if (!plan.sameSite) Text(stringResource(R.string.document_download_foreign))
            }
            Text(stringResource(statusMessage(state, plan?.replaysForm == true, presentation.problem)),
                modifier = Modifier.testTag("download-status"))
            if (state == DocumentDownloadState.OFFER && plan?.sendsSession == true) {
                Text(stringResource(R.string.document_download_session))
            }
            if (state == DocumentDownloadState.OFFER && plan?.clientIdentity != null) {
                Text(stringResource(R.string.document_download_certificate))
            }
            if (state in setOf(DocumentDownloadState.FETCHING, DocumentDownloadState.COPYING)) {
                CircularProgressIndicator(Modifier.testTag("download-progress"))
            }
            if (presentation.received > 0) {
                Text(stringResource(R.string.document_download_bytes, presentation.received))
            }
            Spacer(Modifier.height(8.dp))
            DownloadActions(plan, state, onStart, onSave, onClose)
        }
    }
}

private fun statusMessage(state: DocumentDownloadState, replaysForm: Boolean, problem: DocumentDownloadProblem?): Int =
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
        DocumentDownloadState.EXPIRED -> R.string.document_download_expired
    }

private fun failureMessage(problem: DocumentDownloadProblem?): Int = when (problem) {
    DocumentDownloadProblem.AUTHENTICATION -> R.string.document_download_failed_authentication
    DocumentDownloadProblem.NOT_DOCUMENT -> R.string.document_download_failed_not_document
    DocumentDownloadProblem.TOO_LARGE -> R.string.document_download_failed_too_large
    DocumentDownloadProblem.REDIRECT -> R.string.document_download_failed_redirect
    else -> R.string.document_download_failed
}

@Composable
private fun DownloadActions(
    plan: DocumentDownloadPlan?, state: DocumentDownloadState,
    onStart: () -> Unit, onSave: () -> Unit, onClose: () -> Unit,
) {
    if (state == DocumentDownloadState.OFFER && plan != null) Button(
        onClick = onStart, modifier = Modifier.fillMaxWidth().testTag("download-start"),
    ) {
        Text(stringResource(if (plan.replaysForm) R.string.document_download_start_form
            else R.string.document_download_start))
    }
    if (state in setOf(DocumentDownloadState.READY, DocumentDownloadState.SAVE_FAILED)) Button(
        onClick = onSave, modifier = Modifier.fillMaxWidth().testTag("download-save"),
    ) { Text(stringResource(R.string.document_download_save)) }
    if (state != DocumentDownloadState.PICKING) OutlinedButton(
        onClick = onClose, modifier = Modifier.fillMaxWidth().testTag("download-close"),
    ) {
        Text(stringResource(if (state == DocumentDownloadState.SAVED) R.string.document_download_done
            else R.string.document_download_cancel))
    }
}

@Composable
private fun SavedReceiptContent(saved: SavedDownloadActions, suggestedName: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    var failure by remember(saved) { mutableStateOf<SavedDownloadAction?>(null) }
    val name = saved.displayName ?: suggestedName?.let { stringResource(R.string.saved_receipt_suggested_name, it) }
    Text(stringResource(R.string.saved_receipt_title), style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.testTag("download-status"))
    if (name != null) Text(name, style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag("download-file-name"))
    val size = android.text.format.Formatter.formatShortFileSize(context, saved.bytes)
    Text(stringResource(R.string.saved_receipt_size, size))
    val action: (SavedDownloadAction) -> Unit = { kind ->
        failure = kind.takeUnless { saved.launch(it, context::startActivity) }
    }
    Button(onClick = { action(SavedDownloadAction.OPEN) },
        modifier = Modifier.fillMaxWidth().testTag("download-open")) {
        Text(stringResource(R.string.saved_receipt_open))
    }
    OutlinedButton(onClick = { action(SavedDownloadAction.SHARE) },
        modifier = Modifier.fillMaxWidth().testTag("download-share")) {
        Text(stringResource(R.string.saved_receipt_share))
    }
    failure?.let {
        val message = if (it == SavedDownloadAction.OPEN) R.string.saved_receipt_open_failed
            else R.string.saved_receipt_share_failed
        Text(stringResource(message), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag("download-close")) {
        Text(stringResource(R.string.saved_receipt_return))
    }
}
