package dev.junta.firmamobile.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSaveRetry
import dev.junta.firmamobile.signing.LocalSigningFailure
import dev.junta.firmamobile.signing.receipt.SigningReceiptData
import dev.junta.firmamobile.signing.receipt.SigningReceiptFormatter
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface LocalSigningLeaseHost {
    val isLocalSigningBusy: Boolean
    val pickerPending: Boolean
    fun tryAcquireLease(ownerId: String): Boolean
    fun setPickerPending(ownerId: String, pending: Boolean)
    fun releaseLease(ownerId: String)
}

internal val LocalSigningAdmission = staticCompositionLocalOf<LocalSigningLeaseHost?> { null }

internal interface LocalSigningReceiptHost {
    val controller: LocalFileSigningController
    val pickerPending: Boolean
    val sourceUri: Uri?
    val signatureUri: Uri?
    fun isCurrentOwner(expected: Long? = null): Boolean
}

@Composable
internal fun localFileSigningEntry(unlocked: Boolean) {
    (LocalContext.current.applicationContext as? dev.junta.firmamobile.JuntaFirmaApplication)?.let {
        localFileSigningAction(it.certificateSession, unlocked)
    }
}

internal data class PendingSigningCapture(
    val token: Long,
    val ownerGeneration: Long,
    val documentName: String,
    val sha256Hex: String,
    val signerCommonName: String,
    val signerSubject: String,
    val signerIssuer: String,
    val certificateSerialHex: String,
)

private data class PendingReceiptSave(
    val receipt: SigningReceiptData,
    val fileName: String,
    val ownerGeneration: Long,
    val saveToken: Long,
)

private data class SavedReceiptArtifact(
    val uri: Uri,
    val fileName: String,
    val ownerGeneration: Long,
    val saveToken: Long,
)

internal class LocalSigningReceiptFlow(private val session: CertificateSession) {
    var snapshot by mutableStateOf<LocalSigningReceiptSnapshot?>(null)
        private set
    private var pending: PendingReceiptSave? = null
    private var saved by mutableStateOf<SavedReceiptArtifact?>(null)
    private var pickerPending by mutableStateOf(false)
    private var writing by mutableStateOf(false)
    private var saveFailed by mutableStateOf(false)
    private var shareFailed by mutableStateOf(false)

    val busy get() = pickerPending || writing

    val uiState
        get() = LocalSigningReceiptUiState(
            saved = saved != null,
            saveFailed = saveFailed,
            shareFailed = shareFailed,
        )

    fun clear() {
        snapshot = null
        pending = null
        saved = null
        pickerPending = false
        writing = false
        saveFailed = false
        shareFailed = false
    }

    fun captureForSigning(review: LocalFileSigningState.Review, ownerGeneration: Long?): PendingSigningCapture? {
        val owner = ownerGeneration?.takeIf { it == session.currentGeneration() }
        val normalizedSha = review.document.sha256ForDisplay()?.let {
            runCatching { SigningReceiptFormatter.normalizeSha256Hex(it) }.getOrNull()
        }
        if (owner == null || normalizedSha == null) return null
        val identity = session.identityForSigning()
        val subject = identity?.certificate?.subjectX500Principal?.name.orEmpty().ifBlank { review.certificateOwner }
        val issuer = identity?.summary?.issuerName.orEmpty()
            .ifBlank { identity?.certificate?.issuerX500Principal?.name.orEmpty() }
        val serial = identity?.certificate?.serialNumber?.toString(SERIAL_HEX_RADIX).orEmpty()
        return PendingSigningCapture(
            token = review.token,
            ownerGeneration = owner,
            documentName = review.name,
            sha256Hex = normalizedSha,
            signerCommonName = review.certificateOwner,
            signerSubject = subject,
            signerIssuer = issuer,
            certificateSerialHex = serial,
        )
    }

    fun recordVerifiedCompletion(
        capture: PendingSigningCapture?,
        state: LocalFileSigningState,
        isOwnerValid: (Long) -> Boolean,
    ) {
        val ready = (state as? LocalFileSigningState.Ready)
            ?.takeIf { capture != null && it.token == capture.token }
        if (capture == null || ready == null || !isOwnerValid(capture.ownerGeneration)) {
            clear()
            return
        }
        snapshot = LocalSigningReceiptSnapshot(
            documentName = capture.documentName,
            sha256Hex = capture.sha256Hex,
            signerCommonName = capture.signerCommonName,
            issuerName = capture.signerIssuer,
            certificateSerialHex = capture.certificateSerialHex,
            signedAt = Instant.now(),
            ownerGeneration = capture.ownerGeneration,
            saveToken = ready.token,
            signerSubject = capture.signerSubject,
            signerIssuer = capture.signerIssuer,
        )
        pending = null
        saved = null
        saveFailed = false
        shareFailed = false
    }

    fun launchPicker(
        savedState: LocalFileSigningState.Saved,
        flow: LocalSigningReceiptHost,
        launch: (String) -> Unit,
    ) {
        if (flow.pickerPending) return
        val current = snapshot?.takeIf { flow.isCurrentOwner(it.ownerGeneration) && it.saveToken != null }
        val receipt = buildLocalSigningReceiptData(current, savedState.destination)
        val token = current?.saveToken
        val owner = current?.ownerGeneration
        if (receipt == null || token == null || owner == null) return
        val fileName = SigningReceiptFormatter.buildSafeFileName(receipt)
        pending = PendingReceiptSave(receipt, fileName, owner, token)
        pickerPending = true
        saveFailed = false
        shareFailed = false
        runCatching { launch(fileName) }.onFailure {
            pending = null
            pickerPending = false
            saveFailed = true
        }
    }

    fun savePicked(
        uri: Uri?,
        flow: LocalSigningReceiptHost,
        context: Context,
        scope: CoroutineScope,
        locale: Locale,
    ) {
        pickerPending = false
        val target = pending
        pending = null
        val stillValid = target != null && flow.isCurrentOwner(target.ownerGeneration) &&
            snapshot?.saveToken == target.saveToken
        if (uri == null || !stillValid || flow.controller.state.value !is LocalFileSigningState.Saved) return
        val exclusion = ReceiptWriteExclusion(sourceUri = flow.sourceUri, signatureUri = flow.signatureUri)
        writing = true
        saveFailed = false
        shareFailed = false
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) {
                    if (!flow.isCurrentOwner(target.ownerGeneration)) {
                        false
                    } else {
                        writeLocalSigningReceiptPdf(context, uri, target.receipt, locale, exclusion)
                    }
                }
                applyWriteResult(target, uri, ok, flow)
            } finally {
                writing = false
            }
        }
    }

    private fun applyWriteResult(
        target: PendingReceiptSave,
        uri: Uri,
        ok: Boolean,
        flow: LocalSigningReceiptHost,
    ) {
        val currentMatch = flow.isCurrentOwner(target.ownerGeneration) && snapshot?.saveToken == target.saveToken
        if (!currentMatch) return
        saved = if (ok) {
            SavedReceiptArtifact(uri, target.fileName, target.ownerGeneration, target.saveToken)
        } else {
            null
        }
        saveFailed = !ok
    }

    fun shareSaved(
        savedState: LocalFileSigningState.Saved,
        flow: LocalSigningReceiptHost,
        context: Context,
    ): Boolean {
        val artifact = saved?.takeIf {
            flow.isCurrentOwner(it.ownerGeneration) && snapshot?.saveToken == it.saveToken
        }
        val shared = artifact != null && !flow.pickerPending && flow.controller.shareSaved(savedState) {
            shareLocalSigningReceiptPdf(context, artifact.uri, artifact.fileName)
        }
        shareFailed = !shared
        return shared
    }

    private companion object {
        const val SERIAL_HEX_RADIX = 16
    }
}

private class LocalSigningInteraction(
    private val session: CertificateSession,
    private val leaseHost: LocalSigningLeaseHost?,
) : LocalSigningReceiptHost {
    private val holder = lazy { LocalFileSigningController(session) }
    override val controller get() = holder.value
    val receipts = LocalSigningReceiptFlow(session)
    var ownerGeneration by mutableStateOf<Long?>(null)
        private set
    var revoked by mutableStateOf(false)
        private set
    var openToken by mutableStateOf<Long?>(null)
    var saveToken by mutableStateOf<Long?>(null)
    var writing by mutableStateOf(false)
    override var sourceUri: Uri? = null
    override var signatureUri: Uri? = null

    private val signatureBusy get() = openToken != null || saveToken != null || writing
    override val pickerPending get() = signatureBusy || receipts.busy

    fun begin(): Long {
        val owner = session.currentGeneration()
        revoked = false
        ownerGeneration = owner
        sourceUri = null
        signatureUri = null
        receipts.clear()
        return controller.begin(owner)
    }

    fun close() {
        if (holder.isInitialized()) controller.close()
        ownerGeneration = null
        revoked = false
        openToken = null
        saveToken = null
        sourceUri = null
        signatureUri = null
        receipts.clear()
        leaseHost?.releaseLease(ORDINARY_LOCAL_LEASE_OWNER)
    }

    fun invalidateOwner() {
        if (ownerGeneration == null) return
        revoked = controller.certificateUnavailable()
        ownerGeneration = null
        openToken = null
        saveToken = null
        sourceUri = null
        signatureUri = null
        receipts.clear()
        leaseHost?.releaseLease(ORDINARY_LOCAL_LEASE_OWNER)
    }

    override fun isCurrentOwner(expected: Long?): Boolean {
        val target = expected ?: ownerGeneration
        return target != null && ownerGeneration == target && ownerGeneration == session.currentGeneration()
    }

    fun syncPickerLease() {
        if (ownerGeneration != null || pickerPending) {
            leaseHost?.setPickerPending(ORDINARY_LOCAL_LEASE_OWNER, pickerPending)
        }
    }

    fun launchPicker(open: (Array<String>) -> Unit) {
        if (pickerPending) return
        if (leaseHost != null && !leaseHost.tryAcquireLease(ORDINARY_LOCAL_LEASE_OWNER)) return
        val token = begin()
        openToken = token
        leaseHost?.setPickerPending(ORDINARY_LOCAL_LEASE_OWNER, true)
        runCatching { open(arrayOf("*/*")) }.onFailure {
            openToken = null
            leaseHost?.setPickerPending(ORDINARY_LOCAL_LEASE_OWNER, false)
            controller.fail(token)
        }
    }

    private companion object {
        const val ORDINARY_LOCAL_LEASE_OWNER = "ordinary-local-signing"
    }
}

@Composable
private fun localFileSigningAction(session: CertificateSession, unlocked: Boolean) {
    val context = LocalContext.current
    val leaseHost = LocalSigningAdmission.current
    val flow = remember(session, leaseHost) { LocalSigningInteraction(session, leaseHost) }
    val scope = rememberCoroutineScope()
    val locale = rememberHomeLocalePresentation().locale
    val unnamed = stringResource(R.string.local_signing_unnamed)
    LaunchedEffect(flow.pickerPending, flow.ownerGeneration) { flow.syncPickerLease() }
    val picker = rememberLauncherForActivityResult(LocalSigningOpenDocument) { uri ->
        val token = flow.openToken
        flow.openToken = null
        if (token != null && flow.isCurrentOwner()) {
            if (uri == null) flow.close() else {
                flow.sourceUri = uri
                scope.launch(Dispatchers.IO) { loadLocalSigningFile(flow.controller, token, context, uri, unnamed) }
            }
        }
    }
    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pkcs7-signature"),
    ) { handleLocalSaveResult(flow, it, context, scope) }
    val receiptSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
        flow.receipts.savePicked(it, flow, context, scope, locale)
    }
    localFileSigningLifetime(flow, session, unlocked)
    val choose = { flow.launchPicker(picker::launch) }
    localFileSigningButton(unlocked, flow.pickerPending, choose)
    if ((unlocked && flow.ownerGeneration != null) || flow.revoked) {
        val state by flow.controller.state.collectAsState()
        localFileSigningDialog(
            state = state,
            pickerPending = flow.pickerPending || !unlocked,
            actions = LocalSigningDialogActions(
                confirm = { displayed ->
                    if (!flow.pickerPending && flow.isCurrentOwner()) {
                        confirmLocalFileSigning(displayed, flow, scope) { ready ->
                            flow.saveToken = ready.token
                            runCatching { saver.launch("${ready.name}.csig") }.onFailure {
                                flow.saveToken = null
                                flow.controller.cancelSavePicker(ready.token, LocalSaveRetry.FAILED)
                            }
                        }
                    }
                },
                choose = choose,
                close = flow::close,
                share = { saved -> flow.controller.shareSaved(saved) { shareLocalSignature(context, it) } },
                extras = LocalSigningExtras(
                    receiptSnapshot = flow.receipts.snapshot,
                    onGenerateReceiptPdf = { saved -> flow.receipts.launchPicker(saved, flow, receiptSaver::launch) },
                    receiptState = flow.receipts.uiState,
                    onShareReceiptPdf = { saved -> flow.receipts.shareSaved(saved, flow, context) },
                ),
            ),
        )
    }
}

private fun handleLocalSaveResult(
    flow: LocalSigningInteraction,
    uri: Uri?,
    context: Context,
    scope: CoroutineScope,
) {
    val token = flow.saveToken ?: return
    flow.saveToken = null
    if (!flow.isCurrentOwner()) return
    val sourceUri = flow.sourceUri
    if (uri == null || sourceUri == null) {
        flow.controller.cancelSavePicker(token)
    } else {
        flow.writing = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    saveLocalSigningFile(flow.controller, token, context, uri, sourceUri)
                }
                val saved = flow.controller.state.value as? LocalFileSigningState.Saved
                if (saved != null && flow.isCurrentOwner()) {
                    flow.signatureUri = saved.destination?.uri
                        ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                        ?: uri
                }
            } finally {
                flow.writing = false
            }
        }
    }
}

internal data class LocalSigningExtras(
    val receiptSnapshot: LocalSigningReceiptSnapshot? = null,
    val onGenerateReceiptPdf: ((LocalFileSigningState.Saved) -> Unit)? = null,
    val receiptState: LocalSigningReceiptUiState = LocalSigningReceiptUiState(),
    val onShareReceiptPdf: ((LocalFileSigningState.Saved) -> Boolean)? = null,
)

internal class LocalSigningDialogActions(
    val confirm: (LocalFileSigningState) -> Unit,
    val choose: () -> Unit,
    val close: () -> Unit,
    val share: (LocalFileSigningState.Saved) -> Boolean = { false },
    val extras: LocalSigningExtras = LocalSigningExtras(),
)

@Composable
internal fun localFileSigningDialog(
    state: LocalFileSigningState,
    pickerPending: Boolean,
    onConfirm: (LocalFileSigningState) -> Unit,
    onChoose: () -> Unit,
    onClose: () -> Unit,
) = localFileSigningDialog(state, pickerPending, LocalSigningDialogActions(onConfirm, onChoose, onClose))

@Composable
internal fun localFileSigningDialog(
    state: LocalFileSigningState,
    pickerPending: Boolean,
    actions: LocalSigningDialogActions,
) {
    val armed = rememberConsentArmed(state)
    var shareFailed by remember(state) { mutableStateOf(false) }
    AccessibleConsentDialog(
        onDismissRequest = actions.close,
        modifier = Modifier.testTag("local-signing-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        icon = { JuntaIconBubble(iconRes = R.drawable.ic_ui_signature, tone = JuntaTone.CORAL) },
        title = {
            Text(stringResource(R.string.local_signing_title), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        },
        text = {
            FilterObscuredTouches()
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                localFileSigningDetails(state, pickerPending, actions.extras)
                if (shareFailed) LocalSigningPresentation.message(R.string.ux_w11_02_share_failed)
                if (LocalSigningPresentation.canChoose(state, pickerPending) &&
                    (state as? LocalFileSigningState.Failed)?.reason != LocalSigningFailure.CertificateUnavailable
                ) {
                    LocalSigningPresentation.chooseButton(state is LocalFileSigningState.Failed, actions.choose)
                }
            }
        },
        confirmButton = {
            localSigningConfirmButton(state, pickerPending, armed, actions) { shareFailed = it }
        },
        dismissButton = {
            TextButton(
                onClick = actions.close,
                modifier = consentActionModifier(Modifier.testTag("local-signing-cancel")),
            ) {
                val label = if (state is LocalFileSigningState.Review) R.string.cancel else R.string.close
                ConsentActionLabel(stringResource(label))
            }
        },
    )
}

@Composable
private fun localSigningConfirmButton(
    state: LocalFileSigningState,
    pickerPending: Boolean,
    armed: Boolean,
    actions: LocalSigningDialogActions,
    onShareFailure: (Boolean) -> Unit,
) {
    if (state is LocalFileSigningState.Review || state is LocalFileSigningState.Ready) {
        TextButton(
            onClick = { actions.confirm(state) },
            modifier = consentActionModifier(Modifier.testTag("local-signing-confirm")),
            enabled = !pickerPending &&
                (state !is LocalFileSigningState.Review || armed),
        ) {
            ConsentActionLabel(
                stringResource(
                    when {
                        state is LocalFileSigningState.Review -> R.string.signing_confirm
                        state is LocalFileSigningState.Ready && state.retry != LocalSaveRetry.NONE ->
                            R.string.ux_w11_02_save_again
                        else -> R.string.local_signing_save
                    },
                ),
            )
        }
    } else if (state is LocalFileSigningState.Saved && state.destination != null) {
        TextButton(
            onClick = { onShareFailure(!actions.share(state)) },
            modifier = consentActionModifier(Modifier.testTag("local-signing-share")),
        ) { ConsentActionLabel(stringResource(R.string.ux_w11_02_share)) }
    }
}

@Composable
private fun localFileSigningDetails(
    state: LocalFileSigningState,
    pickerPending: Boolean = false,
    extras: LocalSigningExtras = LocalSigningExtras(),
) {
    when (state) {
        is LocalFileSigningState.Review -> LocalSigningPresentation.review(state)
        is LocalFileSigningState.Ready -> {
            LocalSigningPresentation.message(R.string.local_signing_ready)
            Text(
                stringResource(R.string.wave19_local_signature_filename, "${state.name}.csig"),
                Modifier.fillMaxWidth(),
            )
            if (state.retry == LocalSaveRetry.FAILED) LocalSigningPresentation.message(R.string.ux_w11_02_save_failed)
            if (state.retry != LocalSaveRetry.NONE) LocalSigningPresentation.message(R.string.wave25_local_retry_ready)
        }
        is LocalFileSigningState.Saved -> {
            LocalSigningPresentation.message(R.string.local_signing_saved)
            state.destination?.let {
                Text(stringResource(R.string.local_signing_name, it.name), Modifier.fillMaxWidth())
            }
            LocalSigningSuccessSection(
                state = state,
                snapshot = extras.receiptSnapshot,
                onGenerateReceiptPdf = extras.onGenerateReceiptPdf?.let { action -> { action(state) } },
            )
            LocalSigningPresentation.receiptActions(state, pickerPending, extras)
        }
        is LocalFileSigningState.Failed -> LocalSigningPresentation.message(state.reason.messageRes)
        LocalFileSigningState.Loading -> LocalSigningPresentation.busy(R.string.local_signing_loading)
        LocalFileSigningState.Signing -> LocalSigningPresentation.busy(R.string.local_signing_signing)
        LocalFileSigningState.Saving -> LocalSigningPresentation.busy(R.string.local_signing_saving)
        LocalFileSigningState.Idle -> LocalSigningPresentation.message(R.string.local_signing_failed)
    }
}

internal object LocalSigningPresentation {
    @Composable
    fun chooseButton(primary: Boolean, choose: () -> Unit) {
        val modifier = consentActionModifier(Modifier.testTag("local-signing-choose"))
        val label = stringResource(R.string.local_signing_choose)
        if (primary) {
            Button(onClick = choose, modifier = modifier) { ConsentActionLabel(label) }
        } else {
            TextButton(onClick = choose, modifier = modifier) { ConsentActionLabel(label) }
        }
    }

    @Composable
    fun message(message: Int) {
        Text(stringResource(message), Modifier.fillMaxWidth())
    }

    fun canChoose(state: LocalFileSigningState, pickerPending: Boolean): Boolean =
        !pickerPending && when (state) {
            LocalFileSigningState.Loading, LocalFileSigningState.Signing, LocalFileSigningState.Saving -> false
            else -> true
        }

    @Composable
    fun review(state: LocalFileSigningState.Review) {
        Text(
            stringResource(R.string.local_signing_name, state.name),
            Modifier.fillMaxWidth().testTag("local-signing-name"),
        )
        Text(stringResource(R.string.signing_certificate, state.certificateOwner), Modifier.fillMaxWidth())
        LocalSigningPresentation.message(R.string.local_signing_scope)
        Text(stringResource(R.string.signing_document_bytes, state.document.byteCount), Modifier.fillMaxWidth())
        SigningTechnicalDetails(state, "local-signing-details-toggle", "local-signing-details") {
            Text(
                stringResource(R.string.signing_document_sha256, state.document.sha256ForDisplay().orEmpty()),
                Modifier.fillMaxWidth(),
            )
        }
        state.previewSource?.let {
            LocalSigningPresentation.message(R.string.ux_w11_02_pdf_format)
            pdfPreview(it)
        }
    }

    @Composable
    fun busy(message: Int) {
        Text(
            stringResource(message),
            Modifier.fillMaxWidth().testTag("local-signing-busy-status")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("local-signing-progress"))
    }

    @Composable
    fun receiptActions(
        state: LocalFileSigningState.Saved,
        pickerPending: Boolean,
        extras: LocalSigningExtras,
    ) {
        if (state.destination == null) return
        val receiptState = extras.receiptState
        val copy = LocalSigningReceiptCopy.forLocale(rememberHomeLocalePresentation().locale)
        if (receiptState.saveFailed) {
            Text(copy.saveFailedMessage, Modifier.fillMaxWidth().testTag("local-signing-receipt-error"))
            extras.onGenerateReceiptPdf?.let { retry ->
                TextButton(
                    onClick = { retry(state) },
                    enabled = !pickerPending,
                    modifier = consentActionModifier(Modifier.testTag("local-signing-receipt-retry")),
                ) { ConsentActionLabel(copy.retrySaveLabel) }
            }
        }
        if (receiptState.saved) {
            Text(copy.savedMessage, Modifier.fillMaxWidth().testTag("local-signing-receipt-saved"))
            extras.onShareReceiptPdf?.let { shareReceipt ->
                TextButton(
                    onClick = { shareReceipt(state) },
                    enabled = !pickerPending,
                    modifier = consentActionModifier(Modifier.testTag("local-signing-receipt-share")),
                ) { ConsentActionLabel(copy.shareReceiptLabel) }
            }
        }
        if (receiptState.shareFailed) {
            Text(copy.shareFailedMessage, Modifier.fillMaxWidth().testTag("local-signing-receipt-share-error"))
        }
    }
}

private val LocalSigningFailure.messageRes: Int
    get() = when (this) {
        LocalSigningFailure.FileTooLarge -> R.string.wave16_local_too_large
        LocalSigningFailure.ReadFailed -> R.string.wave16_local_read_failed
        LocalSigningFailure.CertificateUnavailable -> R.string.wave16_local_certificate_unavailable
        LocalSigningFailure.SigningFailed -> R.string.wave16_local_sign_failed
        LocalSigningFailure.SaveFailed -> R.string.wave25_local_save_restart
        LocalSigningFailure.Unexpected -> R.string.wave25_local_restart
    }

@Composable
private fun localFileSigningLifetime(
    flow: LocalSigningInteraction,
    session: CertificateSession,
    unlocked: Boolean,
) {
    val scope = rememberCoroutineScope()
    DisposableEffect(flow) { onDispose { flow.close() } }
    val owner = flow.ownerGeneration
    DisposableEffect(flow, owner) {
        val observer = owner?.let { generation ->
            session.observeGeneration(generation) {
                // Never take the controller monitor while the session monitor is held.
                scope.launch(Dispatchers.Main) {
                    if (flow.ownerGeneration == generation) flow.invalidateOwner()
                }
            }
        }
        onDispose { observer?.close() }
    }
    LaunchedEffect(unlocked) {
        if (!unlocked) flow.invalidateOwner()
    }
}

@Composable
private fun localFileSigningButton(unlocked: Boolean, pickerPending: Boolean, onOpen: () -> Unit) {
    JuntaToolTile(
        iconRes = R.drawable.ic_ui_signature,
        title = stringResource(R.string.local_signing_title),
        caption = stringResource(R.string.wave16_local_picker_caption),
        onClick = onOpen,
        subtitle = stringResource(
            if (unlocked) R.string.wave16_local_limit else R.string.local_signing_unlock,
        ),
        enabled = unlocked && !pickerPending,
    )
}

private fun confirmLocalFileSigning(
    displayed: LocalFileSigningState,
    flow: LocalSigningInteraction,
    scope: CoroutineScope,
    save: (LocalFileSigningState.Ready) -> Unit,
) {
    if (flow.controller.state.value !== displayed) return
    when (val current = displayed) {
        is LocalFileSigningState.Review -> {
            val capture = flow.receipts.captureForSigning(current, flow.ownerGeneration)
            scope.launch {
                withContext(Dispatchers.IO) { flow.controller.sign(current.token) }
                flow.receipts.recordVerifiedCompletion(capture, flow.controller.state.value, flow::isCurrentOwner)
            }
        }
        is LocalFileSigningState.Ready -> save(current)
        else -> Unit
    }
}
