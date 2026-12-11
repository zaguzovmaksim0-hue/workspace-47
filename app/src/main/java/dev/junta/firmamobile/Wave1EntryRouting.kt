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
import dev.junta.firmamobile.signing.LocalSigningFailure
import dev.junta.firmamobile.signing.receipt.SigningReceiptData
import dev.junta.firmamobile.signing.receipt.SigningReceiptFormatter
import dev.junta.firmamobile.signing.share.ShareSignAdmission
import dev.junta.firmamobile.signing.share.ShareSignBoundedReader
import dev.junta.firmamobile.signing.share.ShareSignDelivery
import dev.junta.firmamobile.signing.share.ShareSignReadResult
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.LocalSigningDialogActions
import dev.junta.firmamobile.ui.LocalSigningExtras
import dev.junta.firmamobile.ui.LocalSigningOpenDocument
import dev.junta.firmamobile.ui.LocalSigningReceiptSnapshot
import dev.junta.firmamobile.ui.ReceiptWriteExclusion
import dev.junta.firmamobile.ui.buildLocalSigningReceiptData
import dev.junta.firmamobile.ui.localFileSigningDialog
import dev.junta.firmamobile.ui.localSigningName
import dev.junta.firmamobile.ui.rememberHomeLocalePresentation
import dev.junta.firmamobile.ui.saveLocalSigningFile
import dev.junta.firmamobile.ui.shareLocalSignature
import dev.junta.firmamobile.ui.shareLocalSigningReceiptPdf
import dev.junta.firmamobile.ui.writeLocalSigningReceiptPdf
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider
import java.io.ByteArrayInputStream
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    var localSigningActive by mutableStateOf(false)
    var pickerPending by mutableStateOf(false)

    val isLocalSigningBusy: Boolean
        get() = pendingShareSign != null || localSigningActive || pickerPending

    fun clearShareSign(expected: ShareSignRequest? = null) {
        if (expected == null || pendingShareSign == expected) {
            pendingShareSign = null
        }
    }

    fun clearWidgetSignPdf() {
        widgetSignPdfRequested = false
    }

    fun clearAll() {
        pendingShareSign = null
        widgetSignPdfRequested = false
        localSigningActive = false
        pickerPending = false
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
    isBusy: Boolean = false,
    onCancelSigning: () -> Unit = {},
) {
    if (isBusy || entryState.isLocalSigningBusy) return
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
    LaunchedEffect(request) {
        delay(SHARE_SIGN_TTL_MILLIS)
        if (!localSigningStarted) entryState.clearShareSign(request)
    }
    if (certificatePanelVisible) return
    if (localSigningStarted && certificateUnlocked) {
        Wave1LocalSigningSession(
            request = request,
            session = session,
            certificateUnlocked = certificateUnlocked,
            entryState = entryState,
            onClose = {
                localSigningStarted = false
                entryState.clearShareSign(request)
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
                entryState.clearShareSign(request)
            },
        )
    }
}

@Composable
internal fun Wave1WidgetSignPdfOverlay(
    entryState: Wave1EntryState,
    session: CertificateSession,
    certificateUnlocked: Boolean,
    certificatePanelVisible: Boolean,
    onCertificateDestination: Boolean,
) {
    var pickedPdfRequest by remember { mutableStateOf<ShareSignRequest?>(null) }
    val pdfPicker = rememberLauncherForActivityResult(LocalSigningOpenDocument) { uri ->
        entryState.pickerPending = false
        if (uri != null) {
            pickedPdfRequest = ShareSignRequest(
                uris = listOf(uri.toString()),
                mimeType = PDF_MIME_TYPE,
                unverifiedSourceLabel = null,
                isMultiple = false,
            )
        }
    }
    LaunchedEffect(onCertificateDestination) {
        if (!onCertificateDestination) entryState.clearWidgetSignPdf()
    }
    LaunchedEffect(certificateUnlocked) {
        if (!certificateUnlocked) pickedPdfRequest = null
    }
    LaunchedEffect(entryState.widgetSignPdfRequested, certificateUnlocked) {
        if (entryState.widgetSignPdfRequested && certificateUnlocked) {
            delay(SHARE_SIGN_TTL_MILLIS)
            entryState.clearWidgetSignPdf()
        }
    }
    val activePdf = pickedPdfRequest
    if (activePdf != null && certificateUnlocked && !certificatePanelVisible) {
        Wave1LocalSigningSession(
            request = activePdf,
            session = session,
            certificateUnlocked = certificateUnlocked,
            entryState = entryState,
            onClose = { pickedPdfRequest = null },
        )
    } else {
        val readyForWidgetPrompt = entryState.widgetSignPdfRequested &&
            certificateUnlocked &&
            !certificatePanelVisible
        if (readyForWidgetPrompt && onCertificateDestination && entryState.pendingShareSign == null) {
            Wave1WidgetSignPdfDialog(
                onChoosePdf = {
                    entryState.clearWidgetSignPdf()
                    entryState.pickerPending = true
                    runCatching { pdfPicker.launch(arrayOf(PDF_MIME_TYPE)) }
                        .onFailure { entryState.pickerPending = false }
                },
                onCancel = entryState::clearWidgetSignPdf,
            )
        }
    }
}

@Composable
private fun Wave1WidgetSignPdfDialog(
    onChoosePdf: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("widget-sign-pdf-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.local_signing_title)) },
        text = {
            FilterObscuredTouches()
            Text(stringResource(R.string.wave16_local_picker_caption))
        },
        confirmButton = {
            TextButton(onClick = onChoosePdf, modifier = Modifier.testTag("widget-sign-pdf-choose")) {
                Text(stringResource(R.string.external_handoff_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("widget-sign-pdf-cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun Wave1ShareSignReviewDialog(
    request: ShareSignRequest,
    certificateUnlocked: Boolean,
    onUnlock: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    val formatLabel = request.mimeType ?: stringResource(R.string.local_signing_unnamed)
    val unverifiedSender = request.unverifiedSourceLabel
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
                Text(stringResource(R.string.local_signing_name, formatLabel))
                if (!unverifiedSender.isNullOrBlank()) {
                    Text("Unverified sender hint: $unverifiedSender")
                }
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
    entryState: Wave1EntryState,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = rememberHomeLocalePresentation().locale
    val unnamed = stringResource(R.string.local_signing_unnamed)
    val ui = remember(session, request) {
        ShareSignSessionState(
            controller = LocalFileSigningController(session),
            sourceUri = Uri.parse(request.uris.first()),
            ownerGen = session.currentGeneration(),
        )
    }
    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pkcs7-signature"),
    ) { destUri -> ui.onSaveDestination(destUri, scope, context) }
    val receiptSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PDF_MIME_TYPE),
    ) { receiptUri -> ui.onReceiptDestination(receiptUri, session, scope, context, locale) }
    DisposableEffect(entryState) {
        entryState.localSigningActive = true
        onDispose { entryState.localSigningActive = false; entryState.pickerPending = false }
    }
    LaunchedEffect(ui.saveToken, ui.pendingReceipt) {
        entryState.pickerPending = ui.saveToken != null || ui.pendingReceipt != null
    }
    DisposableEffect(ui, session) {
        val observer = session.observeGeneration(ui.ownerGen) {
            // Never take the controller monitor while the session monitor is held.
            scope.launch(Dispatchers.Main) {
                ui.invalidateOwner()
                onClose()
            }
        }
        onDispose { observer.close(); ui.close() }
    }
    LaunchedEffect(request) { ui.loadBounded(request, context, unnamed) }
    LaunchedEffect(certificateUnlocked) {
        if (!certificateUnlocked) {
            ui.invalidateOwner()
            onClose()
        }
    }
    val state by ui.controller.state.collectAsState()
    LaunchedEffect(state) { ui.onState(state, session) }
    localFileSigningDialog(
        state = state,
        pickerPending = ui.saveToken != null || ui.writing || !certificateUnlocked,
        actions = LocalSigningDialogActions(
            confirm = { displayed -> ui.confirm(displayed, scope) { saver.launch(it) } },
            choose = onClose,
            close = { ui.close(); onClose() },
            share = { saved -> ui.shareSaved(saved, session, context) },
            extras = LocalSigningExtras(
                receiptSnapshot = ui.receiptSnapshot,
                onGenerateReceiptPdf = { saved -> ui.launchReceipt(saved, session) { receiptSaver.launch(it) } },
            ),
        ),
    )
}

private data class PendingShareReceipt(
    val data: SigningReceiptData,
    val ownerGeneration: Long,
    val completionToken: Long,
)

private class ShareSignSessionState(
    val controller: LocalFileSigningController,
    val sourceUri: Uri,
    val ownerGen: Long,
) {
    var saveToken by mutableStateOf<Long?>(null)
    var writing by mutableStateOf(false)
    var receiptSnapshot by mutableStateOf<LocalSigningReceiptSnapshot?>(null)
    var pendingReceipt by mutableStateOf<PendingShareReceipt?>(null)
    var signatureUri by mutableStateOf<Uri?>(null)
    private var revoked by mutableStateOf(false)
    private var currentSaved: LocalFileSigningState.Saved? = null
    private var completionToken: Long = 0L

    fun confirm(
        displayed: LocalFileSigningState,
        scope: kotlinx.coroutines.CoroutineScope,
        launchSaver: (String) -> Unit,
    ) {
        if (saveToken != null || writing || revoked) return
        confirmWave1LocalSigning(displayed, controller, scope) { ready ->
            saveToken = ready.token
            runCatching { launchSaver("${ready.name}.csig") }.onFailure {
                saveToken = null
                controller.cancelSavePicker(ready.token, LocalSaveRetry.FAILED)
            }
        }
    }

    fun launchReceipt(
        saved: LocalFileSigningState.Saved,
        session: CertificateSession,
        launchSaver: (String) -> Unit,
    ) {
        val current = !revoked &&
            saved === currentSaved &&
            controller.state.value === saved &&
            session.currentGeneration() == ownerGen
        if (!current) return
        buildLocalSigningReceiptData(receiptSnapshot, saved.destination)?.let { receipt ->
            pendingReceipt = PendingShareReceipt(receipt, ownerGen, completionToken)
            runCatching { launchSaver(SigningReceiptFormatter.buildSafeFileName(receipt)) }
                .onFailure { pendingReceipt = null }
        }
    }

    fun shareSaved(
        saved: LocalFileSigningState.Saved,
        session: CertificateSession,
        context: android.content.Context,
    ): Boolean = if (!revoked && session.currentGeneration() == ownerGen) {
        controller.shareSaved(saved) { shareLocalSignature(context, it) }
    } else {
        false
    }

    fun onState(state: LocalFileSigningState, session: CertificateSession) {
        when (state) {
            is LocalFileSigningState.Review -> {
                val id = session.identityForSigning()
                receiptSnapshot = LocalSigningReceiptSnapshot(
                    documentName = state.name,
                    sha256Hex = state.document.sha256ForDisplay().orEmpty(),
                    signerCommonName = state.certificateOwner,
                    issuerName = id?.summary?.issuerName.orEmpty(),
                    certificateSerialHex = id?.certificate?.serialNumber?.toString(SERIAL_HEX_RADIX).orEmpty(),
                    signedAt = null,
                )
            }
            is LocalFileSigningState.Ready -> {
                receiptSnapshot?.takeIf { it.signedAt == null }?.let {
                    receiptSnapshot = it.copy(signedAt = Instant.now())
                }
            }
            is LocalFileSigningState.Saved -> {
                if (currentSaved !== state) {
                    currentSaved = state
                    completionToken += 1L
                }
                signatureUri = state.destination?.uri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            }
            else -> {
                if (currentSaved != null) {
                    currentSaved = null
                    pendingReceipt = null
                }
            }
        }
    }

    fun onSaveDestination(
        destUri: Uri?,
        scope: kotlinx.coroutines.CoroutineScope,
        context: android.content.Context,
    ) {
        val token = saveToken ?: return
        saveToken = null
        if (revoked) return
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

    fun onReceiptDestination(
        receiptUri: Uri?,
        session: CertificateSession,
        scope: kotlinx.coroutines.CoroutineScope,
        context: android.content.Context,
        locale: java.util.Locale,
    ) {
        val pending = pendingReceipt
        pendingReceipt = null
        val targetUri = receiptUri
        if (targetUri == null || pending == null) return
        val generationMatches = !revoked &&
            pending.ownerGeneration == ownerGen &&
            session.currentGeneration() == pending.ownerGeneration
        val completionMatches = pending.completionToken == completionToken &&
            currentSaved != null &&
            controller.state.value === currentSaved
        if (!generationMatches || !completionMatches) return
        val exclusion = ReceiptWriteExclusion(sourceUri = sourceUri, signatureUri = signatureUri)
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                writeLocalSigningReceiptPdf(context, targetUri, pending.data, locale, exclusion)
            }
            val stillValid = ok &&
                !revoked &&
                session.currentGeneration() == pending.ownerGeneration &&
                pending.completionToken == completionToken
            if (stillValid) {
                shareLocalSigningReceiptPdf(
                    context = context,
                    uri = targetUri,
                    fileName = SigningReceiptFormatter.buildSafeFileName(pending.data),
                )
            }
        }
    }

    suspend fun loadBounded(request: ShareSignRequest, context: android.content.Context, unnamed: String) {
        val token = controller.begin(ownerGen)
        withContext(Dispatchers.IO) {
            val reader = ShareSignBoundedReader(appPackageName = context.packageName)
            when (val result = reader.readBatch(request, context.contentResolver)) {
                is ShareSignReadResult.Rejected -> controller.fail(token, LocalSigningFailure.ReadFailed)
                is ShareSignReadResult.Loaded -> {
                    val doc = result.documents.singleOrNull()
                    if (doc == null) {
                        result.documents.forEach { it.bytes.fill(0) }
                        controller.fail(token, LocalSigningFailure.ReadFailed)
                    } else {
                        try {
                            val safeName = localSigningName(context, sourceUri, unnamed)
                            controller.load(token, safeName, doc.bytes.size.toLong()) {
                                ByteArrayInputStream(doc.bytes)
                            }
                        } finally {
                            doc.bytes.fill(0)
                        }
                    }
                }
            }
        }
    }

    fun invalidateOwner() {
        revoked = true
        saveToken = null
        pendingReceipt = null
        currentSaved = null
        completionToken += 1L
        signatureUri = null
        controller.certificateUnavailable()
    }

    fun close() {
        revoked = true
        saveToken = null
        pendingReceipt = null
        currentSaved = null
        completionToken += 1L
        signatureUri = null
        controller.close()
    }
}

private const val SERIAL_HEX_RADIX = 16
private const val SHARE_SIGN_TTL_MILLIS = 120_000L
private const val PDF_MIME_TYPE = "application/pdf"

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
