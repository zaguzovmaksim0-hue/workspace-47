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

@Composable
internal fun localFileSigningEntry(unlocked: Boolean) {
    (LocalContext.current.applicationContext as? dev.junta.firmamobile.JuntaFirmaApplication)?.let {
        localFileSigningAction(it.certificateSession, unlocked)
    }
}

private class LocalSigningInteraction(private val session: CertificateSession) {
    private val holder = lazy { LocalFileSigningController(session) }
    val controller get() = holder.value
    var ownerGeneration by mutableStateOf<Long?>(null)
        private set
    var revoked by mutableStateOf(false)
        private set
    var openToken by mutableStateOf<Long?>(null)
    var saveToken by mutableStateOf<Long?>(null)
    var writing by mutableStateOf(false)
    var sourceUri: Uri? = null
    var signatureUri: Uri? = null
    var receiptSnapshot: LocalSigningReceiptSnapshot? = null
    var pendingReceipt: SigningReceiptData? = null
    val pickerPending get() = openToken != null || saveToken != null || writing

    fun begin(): Long {
        val owner = session.currentGeneration()
        revoked = false
        ownerGeneration = owner
        sourceUri = null
        signatureUri = null
        receiptSnapshot = null
        pendingReceipt = null
        return controller.begin(owner)
    }

    fun close() {
        if (holder.isInitialized()) controller.close()
        ownerGeneration = null
        revoked = false
        sourceUri = null
        signatureUri = null
        receiptSnapshot = null
        pendingReceipt = null
    }

    fun invalidateOwner() {
        if (ownerGeneration == null) return
        revoked = controller.certificateUnavailable()
        ownerGeneration = null
        sourceUri = null
        signatureUri = null
        pendingReceipt = null
    }

    fun isCurrentOwner(): Boolean = ownerGeneration == session.currentGeneration()

    fun captureReviewSnapshot(state: LocalFileSigningState) {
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
                val current = receiptSnapshot
                if (current != null && current.signedAt == null) {
                    receiptSnapshot = current.copy(signedAt = Instant.now())
                }
            }
            is LocalFileSigningState.Saved -> {
                signatureUri = state.destination?.uri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            }
            else -> Unit
        }
    }

    private companion object {
        const val SERIAL_HEX_RADIX = 16
    }

    fun saveAndShareReceipt(uri: Uri?, context: Context, scope: CoroutineScope, locale: Locale) {
        val receipt = pendingReceipt
        pendingReceipt = null
        if (uri == null || receipt == null) return
        val currentSource = sourceUri
        val currentSignature = signatureUri
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                writeLocalSigningReceiptPdf(
                    context = context,
                    uri = uri,
                    data = receipt,
                    locale = locale,
                    exclusion = ReceiptWriteExclusion(sourceUri = currentSource, signatureUri = currentSignature),
                )
            }
            if (ok) shareLocalSigningReceiptPdf(context, uri, SigningReceiptFormatter.buildSafeFileName(receipt))
        }
    }

    fun launchPicker(open: (Array<String>) -> Unit) {
        if (pickerPending) return
        val token = begin()
        openToken = token
        runCatching { open(arrayOf("*/*")) }.onFailure { openToken = null; controller.fail(token) }
    }

    fun extras(launchReceipt: (String) -> Unit): LocalSigningExtras = LocalSigningExtras(
        receiptSnapshot = receiptSnapshot,
        onGenerateReceiptPdf = { saved ->
            val receipt = buildLocalSigningReceiptData(receiptSnapshot, saved.destination)
            if (receipt != null) {
                pendingReceipt = receipt
                runCatching { launchReceipt(SigningReceiptFormatter.buildSafeFileName(receipt)) }
                    .onFailure { pendingReceipt = null }
            }
        },
    )
}

@Composable
private fun localFileSigningAction(session: CertificateSession, unlocked: Boolean) {
    val context = LocalContext.current
    val flow = remember(session) { LocalSigningInteraction(session) }
    val scope = rememberCoroutineScope()
    val locale = rememberHomeLocalePresentation().locale
    val unnamed = stringResource(R.string.local_signing_unnamed)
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
        flow.saveAndShareReceipt(it, context, scope, locale)
    }
    localFileSigningLifetime(flow, session, unlocked)
    val choose = { flow.launchPicker(picker::launch) }
    localFileSigningButton(unlocked, flow.pickerPending, choose)
    if ((unlocked && flow.ownerGeneration != null) || flow.revoked) {
        val state by flow.controller.state.collectAsState()
        flow.captureReviewSnapshot(state)
        localFileSigningDialog(
            state = state,
            pickerPending = flow.pickerPending || !unlocked,
            actions = LocalSigningDialogActions(
                confirm = { displayed ->
                    if (!flow.pickerPending && flow.isCurrentOwner()) {
                        confirmLocalFileSigning(displayed, flow.controller, scope) { ready ->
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
                extras = flow.extras(receiptSaver::launch),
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
            } finally {
                flow.writing = false
            }
        }
    }
}

internal data class LocalSigningExtras(
    val receiptSnapshot: LocalSigningReceiptSnapshot? = null,
    val onGenerateReceiptPdf: ((LocalFileSigningState.Saved) -> Unit)? = null,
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
                localFileSigningDetails(state, actions.extras)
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
    controller: LocalFileSigningController,
    scope: kotlinx.coroutines.CoroutineScope,
    save: (LocalFileSigningState.Ready) -> Unit,
) {
    if (controller.state.value !== displayed) return
    when (val current = displayed) {
        is LocalFileSigningState.Review -> scope.launch(Dispatchers.IO) { controller.sign(current.token) }
        is LocalFileSigningState.Ready -> save(current)
        else -> Unit
    }
}
