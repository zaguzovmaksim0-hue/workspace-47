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
import dev.junta.firmamobile.signing.share.ShareSignAdmission
import dev.junta.firmamobile.signing.share.ShareSignBoundedReader
import dev.junta.firmamobile.signing.share.ShareSignDelivery
import dev.junta.firmamobile.signing.share.ShareSignReadResult
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.LocalSigningDialogActions
import dev.junta.firmamobile.ui.LocalSigningExtras
import dev.junta.firmamobile.ui.LocalSigningLeaseHost
import dev.junta.firmamobile.ui.LocalSigningOpenDocument
import dev.junta.firmamobile.ui.LocalSigningReceiptFlow
import dev.junta.firmamobile.ui.LocalSigningReceiptHost
import dev.junta.firmamobile.ui.localFileSigningDialog
import dev.junta.firmamobile.ui.rememberHomeLocalePresentation
import dev.junta.firmamobile.ui.saveLocalSigningFile
import dev.junta.firmamobile.ui.shareLocalSignature
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider
import java.io.ByteArrayInputStream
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

internal class Wave1EntryState : LocalSigningLeaseHost {
    var pendingShareSign by mutableStateOf<ShareSignRequest?>(null)
    var widgetSignPdfRequested by mutableStateOf(false)
    var activeLeaseOwner by mutableStateOf<String?>(null)
        private set
    private var leasePickerPending by mutableStateOf(false)

    override val pickerPending: Boolean
        get() = leasePickerPending

    override val isLocalSigningBusy: Boolean
        get() = pendingShareSign != null || activeLeaseOwner != null || leasePickerPending

    override fun tryAcquireLease(ownerId: String): Boolean {
        val current = activeLeaseOwner
        return if (current == null || current == ownerId) {
            activeLeaseOwner = ownerId
            true
        } else {
            false
        }
    }

    override fun setPickerPending(ownerId: String, pending: Boolean) {
        if (activeLeaseOwner == ownerId) {
            leasePickerPending = pending
        }
    }

    override fun releaseLease(ownerId: String) {
        if (activeLeaseOwner == ownerId) {
            activeLeaseOwner = null
            leasePickerPending = false
        }
    }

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
        activeLeaseOwner = null
        leasePickerPending = false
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
            leaseOwnerId = SHARE_SIGN_LEASE_OWNER,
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
    var pickerLaunchGeneration by remember { mutableStateOf<Long?>(null) }
    val pdfPicker = rememberLauncherForActivityResult(LocalSigningOpenDocument) { uri ->
        val launchedGen = pickerLaunchGeneration
        pickerLaunchGeneration = null
        entryState.setPickerPending(WIDGET_SIGN_LEASE_OWNER, false)
        val admitted = Wave1EntryHelpers.buildAdmittedWidgetPdfRequest(
            uri = uri,
            launchedGen = launchedGen,
            currentGen = session.currentGeneration(),
            eligible = certificateUnlocked && onCertificateDestination,
        )
        if (admitted != null) {
            pickedPdfRequest = admitted
        } else {
            entryState.releaseLease(WIDGET_SIGN_LEASE_OWNER)
        }
    }
    Wave1WidgetSignPdfEffects(
        entryState = entryState,
        certificateUnlocked = certificateUnlocked,
        onCertificateDestination = onCertificateDestination,
        hasPickedPdf = pickedPdfRequest != null,
        onClearPickedPdf = {
            pickedPdfRequest = null
            pickerLaunchGeneration = null
            entryState.releaseLease(WIDGET_SIGN_LEASE_OWNER)
        },
    )
    val canShowOverlay = certificateUnlocked && !certificatePanelVisible && onCertificateDestination
    val activePdf = pickedPdfRequest
    if (activePdf != null && canShowOverlay) {
        Wave1LocalSigningSession(
            request = activePdf,
            session = session,
            certificateUnlocked = certificateUnlocked,
            entryState = entryState,
            leaseOwnerId = WIDGET_SIGN_LEASE_OWNER,
            onClose = { pickedPdfRequest = null },
        )
    } else if (entryState.widgetSignPdfRequested && canShowOverlay && !entryState.isLocalSigningBusy) {
        Wave1WidgetSignPdfDialog(
            onChoosePdf = {
                if (entryState.tryAcquireLease(WIDGET_SIGN_LEASE_OWNER)) {
                    entryState.clearWidgetSignPdf()
                    pickerLaunchGeneration = session.currentGeneration()
                    entryState.setPickerPending(WIDGET_SIGN_LEASE_OWNER, true)
                    runCatching { pdfPicker.launch(arrayOf(PDF_MIME_TYPE)) }.onFailure {
                        pickerLaunchGeneration = null
                        entryState.releaseLease(WIDGET_SIGN_LEASE_OWNER)
                    }
                }
            },
            onCancel = entryState::clearWidgetSignPdf,
        )
    }
}

@Composable
private fun Wave1WidgetSignPdfEffects(
    entryState: Wave1EntryState,
    certificateUnlocked: Boolean,
    onCertificateDestination: Boolean,
    hasPickedPdf: Boolean,
    onClearPickedPdf: () -> Unit,
) {
    LaunchedEffect(onCertificateDestination) {
        if (!onCertificateDestination) {
            entryState.clearWidgetSignPdf()
            if (hasPickedPdf) onClearPickedPdf()
        }
    }
    LaunchedEffect(certificateUnlocked) {
        if (!certificateUnlocked) onClearPickedPdf()
    }
    LaunchedEffect(entryState.widgetSignPdfRequested, certificateUnlocked) {
        if (entryState.widgetSignPdfRequested && certificateUnlocked) {
            delay(SHARE_SIGN_TTL_MILLIS)
            entryState.clearWidgetSignPdf()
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

@Suppress("LongParameterList")
@Composable
private fun Wave1LocalSigningSession(
    request: ShareSignRequest,
    session: CertificateSession,
    certificateUnlocked: Boolean,
    entryState: Wave1EntryState,
    leaseOwnerId: String,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = rememberHomeLocalePresentation().locale
    val unnamed = stringResource(R.string.local_signing_unnamed)
    val ui = remember(session, request) {
        ShareSignSessionState(
            session = session,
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
    ) { receiptUri -> ui.receipts.savePicked(receiptUri, ui, context, scope, locale) }
    Wave1LocalSigningSessionEffects(
        ui = ui,
        request = request,
        session = session,
        certificateUnlocked = certificateUnlocked,
        entryState = entryState,
        leaseOwnerId = leaseOwnerId,
        unnamed = unnamed,
        onClose = onClose,
    )
    val state by ui.controller.state.collectAsState()
    LaunchedEffect(state) { ui.onState(state) }
    localFileSigningDialog(
        state = state,
        pickerPending = ui.pickerPending || !certificateUnlocked,
        actions = LocalSigningDialogActions(
            confirm = { displayed -> ui.confirm(displayed, scope) { saver.launch(it) } },
            choose = onClose,
            close = { ui.close(); onClose() },
            share = { saved -> ui.shareSaved(saved, context) },
            extras = LocalSigningExtras(
                receiptSnapshot = ui.receipts.snapshot,
                onGenerateReceiptPdf = { saved -> ui.receipts.launchPicker(saved, ui, receiptSaver::launch) },
                receiptState = ui.receipts.uiState,
                onShareReceiptPdf = { saved -> ui.receipts.shareSaved(saved, ui, context) },
            ),
        ),
    )
}

@Suppress("LongParameterList")
@Composable
private fun Wave1LocalSigningSessionEffects(
    ui: ShareSignSessionState,
    request: ShareSignRequest,
    session: CertificateSession,
    certificateUnlocked: Boolean,
    entryState: Wave1EntryState,
    leaseOwnerId: String,
    unnamed: String,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(entryState, leaseOwnerId) {
        entryState.tryAcquireLease(leaseOwnerId)
        onDispose { entryState.releaseLease(leaseOwnerId) }
    }
    LaunchedEffect(ui.pickerPending) {
        entryState.setPickerPending(leaseOwnerId, ui.pickerPending)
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
}

private class ShareSignSessionState(
    private val session: CertificateSession,
    override val controller: LocalFileSigningController,
    override val sourceUri: Uri,
    val ownerGen: Long,
) : LocalSigningReceiptHost {
    val receipts = LocalSigningReceiptFlow(session)
    var saveToken by mutableStateOf<Long?>(null)
    var writing by mutableStateOf(false)
    override var signatureUri: Uri? = null
    private var revoked by mutableStateOf(false)

    override val pickerPending: Boolean
        get() = saveToken != null || writing || receipts.busy

    override fun isCurrentOwner(expected: Long?): Boolean {
        val target = expected ?: ownerGen
        return !revoked && target == ownerGen && session.currentGeneration() == ownerGen
    }

    fun confirm(
        displayed: LocalFileSigningState,
        scope: kotlinx.coroutines.CoroutineScope,
        launchSaver: (String) -> Unit,
    ) {
        if (pickerPending || !isCurrentOwner()) return
        if (controller.state.value !== displayed) return
        when (displayed) {
            is LocalFileSigningState.Review -> {
                val capture = receipts.captureForSigning(displayed, ownerGen)
                scope.launch {
                    withContext(Dispatchers.IO) { controller.sign(displayed.token) }
                    receipts.recordVerifiedCompletion(capture, controller.state.value, ::isCurrentOwner)
                }
            }
            is LocalFileSigningState.Ready -> {
                saveToken = displayed.token
                runCatching { launchSaver("${displayed.name}.csig") }.onFailure {
                    saveToken = null
                    controller.cancelSavePicker(displayed.token, LocalSaveRetry.FAILED)
                }
            }
            else -> Unit
        }
    }

    fun shareSaved(
        saved: LocalFileSigningState.Saved,
        context: android.content.Context,
    ): Boolean = if (isCurrentOwner() && !pickerPending) {
        controller.shareSaved(saved) { shareLocalSignature(context, it) }
    } else {
        false
    }

    fun onState(state: LocalFileSigningState) {
        when (state) {
            is LocalFileSigningState.Saved -> {
                signatureUri = state.destination?.uri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            }
            is LocalFileSigningState.Ready -> Unit
            else -> {
                signatureUri = null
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
        if (!isCurrentOwner()) return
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
                            val safeName = Wave1EntryHelpers.sanitizeShareDisplayName(
                                sourceUri.lastPathSegment,
                                unnamed,
                            )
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
        signatureUri = null
        receipts.clear()
        controller.certificateUnavailable()
    }

    fun close() {
        revoked = true
        saveToken = null
        signatureUri = null
        receipts.clear()
        controller.close()
    }
}

private object Wave1EntryHelpers {
    fun buildAdmittedWidgetPdfRequest(
        uri: Uri?,
        launchedGen: Long?,
        currentGen: Long,
        eligible: Boolean,
    ): ShareSignRequest? {
        val generationMatches = launchedGen != null && launchedGen == currentGen
        return if (uri != null && generationMatches && eligible) {
            ShareSignRequest(
                uris = listOf(uri.toString()),
                mimeType = PDF_MIME_TYPE,
                unverifiedSourceLabel = null,
                isMultiple = false,
            )
        } else {
            null
        }
    }

    fun sanitizeShareDisplayName(rawSegment: String?, fallback: String): String {
        val cleaned = rawSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.filter { !it.isISOControl() }
            ?.trim()
            ?.take(MAX_SHARE_DISPLAY_NAME_CHARS)
            .orEmpty()
        return cleaned.ifBlank { fallback }
    }
}

private const val MAX_SHARE_DISPLAY_NAME_CHARS = 120
private const val SHARE_SIGN_LEASE_OWNER = "share-sign-local"
private const val WIDGET_SIGN_LEASE_OWNER = "widget-sign-pdf"
private const val SHARE_SIGN_TTL_MILLIS = 120_000L
private const val PDF_MIME_TYPE = "application/pdf"
