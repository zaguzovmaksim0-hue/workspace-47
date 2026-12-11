package dev.junta.firmamobile

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSaveRetry
import dev.junta.firmamobile.signing.share.ShareSignAdmission
import dev.junta.firmamobile.signing.share.ShareSignAdmissionRegistry
import dev.junta.firmamobile.signing.share.ShareSignDelivery
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.LocalSigningDialogActions
import dev.junta.firmamobile.ui.loadLocalSigningFile
import dev.junta.firmamobile.ui.localFileSigningDialog
import dev.junta.firmamobile.ui.saveLocalSigningFile
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class Wave1WidgetAction {
    OPEN_CATALOG,
    SIGN_PDF,
}

internal sealed interface ShareSignDrainOutcome {
    data object None : ShareSignDrainOutcome
    data class ToastMessage(val messageRes: Int) : ShareSignDrainOutcome
    data class Admitted(val request: ShareSignRequest) : ShareSignDrainOutcome
}

internal class Wave1EntryState {
    var pendingShareSign by mutableStateOf<ShareSignRequest?>(null)
    var widgetSignPdfRequested by mutableStateOf(false)

    fun clearShareSign() {
        pendingShareSign = null
        ShareSignAdmissionRegistry.current.clear()
    }

    fun clearWidgetSignPdf() {
        widgetSignPdfRequested = false
    }
}

/**
 * Resolves only the explicit widget navigation action from [intent].
 * Untrusted extras are ignored; widget actions never bypass authentication or signing consent.
 */
internal fun resolveWave1WidgetAction(intent: Intent?): Wave1WidgetAction? = when (intent?.action) {
    FirmaStatusWidgetProvider.ACTION_OPEN_CATALOG -> Wave1WidgetAction.OPEN_CATALOG
    FirmaStatusWidgetProvider.ACTION_SIGN_PDF -> Wave1WidgetAction.SIGN_PDF
    else -> null
}

internal fun applyWave1WidgetNavigation(
    action: Wave1WidgetAction,
    navigation: AppNavigationState,
    entryState: Wave1EntryState,
    onCancelSigning: () -> Unit,
) {
    onCancelSigning()
    navigation.hideCertificatePanel()
    when (action) {
        Wave1WidgetAction.OPEN_CATALOG -> {
            entryState.clearWidgetSignPdf()
            navigation.showCatalog()
        }
        Wave1WidgetAction.SIGN_PDF -> {
            entryState.widgetSignPdfRequested = true
            navigation.showCertificate()
        }
    }
}

internal fun drainShareSignRequest(
    admission: ShareSignAdmission,
    busy: Boolean,
    unavailable: Boolean,
): ShareSignDrainOutcome = when (val delivery = admission.take()) {
    ShareSignDelivery.None -> ShareSignDrainOutcome.None
    ShareSignDelivery.Stale -> ShareSignDrainOutcome.ToastMessage(R.string.external_afirma_expired)
    is ShareSignDelivery.Fresh -> when {
        busy -> ShareSignDrainOutcome.ToastMessage(R.string.external_afirma_busy)
        unavailable -> ShareSignDrainOutcome.ToastMessage(R.string.external_afirma_unavailable)
        else -> ShareSignDrainOutcome.Admitted(delivery.request)
    }
}

@Composable
internal fun Wave1ShareSignOverlay(
    entryState: Wave1EntryState,
    session: CertificateSession,
    certificateUnlocked: Boolean,
    certificatePanelVisible: Boolean,
    onUnlockCertificate: () -> Unit,
) {
    val request = entryState.pendingShareSign ?: return
    var localSigningStarted by remember(request) { mutableStateOf(false) }
    if (certificatePanelVisible) return
    if (localSigningStarted && certificateUnlocked) {
        Wave1LocalSigningSession(
            request = request,
            session = session,
            certificateUnlocked = certificateUnlocked,
            onClose = {
                localSigningStarted = false
                entryState.clearShareSign()
            },
        )
    } else {
        Wave1ShareSignReviewDialog(
            request = request,
            certificateUnlocked = certificateUnlocked,
            onUnlock = onUnlockCertificate,
            onContinue = { localSigningStarted = true },
            onCancel = {
                localSigningStarted = false
                entryState.clearShareSign()
            },
        )
    }
}

@Composable
private fun Wave1ShareSignReviewDialog(
    request: ShareSignRequest,
    certificateUnlocked: Boolean,
    onUnlock: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    val summary = request.unverifiedSourceLabel ?: request.mimeType ?: stringResource(R.string.local_signing_unnamed)
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("share-sign-review-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.local_signing_title)) },
        text = {
            FilterObscuredTouches()
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.local_signing_name, summary))
                Text(
                    stringResource(
                        if (certificateUnlocked) R.string.local_signing_scope else R.string.local_signing_unlock,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = if (certificateUnlocked) onContinue else onUnlock,
                modifier = Modifier.testTag(
                    if (certificateUnlocked) "share-sign-continue" else "share-sign-unlock",
                ),
            ) {
                Text(
                    stringResource(
                        if (certificateUnlocked) R.string.external_handoff_continue else R.string.unlock_certificate,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("share-sign-cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun Wave1LocalSigningSession(
    request: ShareSignRequest,
    session: CertificateSession,
    certificateUnlocked: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unnamed = stringResource(R.string.local_signing_unnamed)
    val controller = remember(session, request) { LocalFileSigningController(session) }
    val sourceUri = remember(request) { Uri.parse(request.uris.first()) }
    var saveToken by remember(request) { mutableStateOf<Long?>(null) }
    var writing by remember(request) { mutableStateOf(false) }
    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pkcs7-signature"),
    ) { destUri ->
        val token = saveToken ?: return@rememberLauncherForActivityResult
        saveToken = null
        if (destUri == null) {
            controller.cancelSavePicker(token)
        } else {
            writing = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { saveLocalSigningFile(controller, token, context, destUri, sourceUri) }
                } finally {
                    writing = false
                }
            }
        }
    }
    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(request) {
        val token = controller.begin(session.currentGeneration())
        withContext(Dispatchers.IO) { loadLocalSigningFile(controller, token, context, sourceUri, unnamed) }
    }
    LaunchedEffect(certificateUnlocked) { if (!certificateUnlocked) controller.certificateUnavailable() }
    val state by controller.state.collectAsState()
    localFileSigningDialog(
        state = state,
        pickerPending = saveToken != null || writing || !certificateUnlocked,
        actions = LocalSigningDialogActions(
            confirm = { displayed ->
                if (saveToken == null && !writing) {
                    confirmWave1LocalSigning(displayed, controller, scope) { ready ->
                        saveToken = ready.token
                        runCatching { saver.launch("${ready.name}.csig") }.onFailure {
                            saveToken = null
                            controller.cancelSavePicker(ready.token, LocalSaveRetry.FAILED)
                        }
                    }
                }
            },
            choose = onClose,
            close = { controller.close(); onClose() },
        ),
    )
}

private fun confirmWave1LocalSigning(
    displayed: LocalFileSigningState,
    controller: LocalFileSigningController,
    scope: kotlinx.coroutines.CoroutineScope,
    onSave: (LocalFileSigningState.Ready) -> Unit,
) {
    if (controller.state.value !== displayed) return
    when (displayed) {
        is LocalFileSigningState.Review -> scope.launch(Dispatchers.IO) { controller.sign(displayed.token) }
        is LocalFileSigningState.Ready -> onSave(displayed)
        else -> Unit
    }
}
