package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSigningFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun localFileSigningEntry(unlocked: Boolean) {
    (LocalContext.current.applicationContext as? dev.junta.firmamobile.JuntaFirmaApplication)?.let {
        localFileSigningAction(it.certificateSession, unlocked)
    }
}

@Composable
private fun localFileSigningAction(session: CertificateSession, unlocked: Boolean) {
    val context = LocalContext.current
    val controller = remember(session) { LocalFileSigningController(session) }
    val state by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var openToken by remember { mutableStateOf<Long?>(null) }
    var savePicker by remember { mutableStateOf<LocalFileSigningState.AwaitingSave?>(null) }
    var originalUri by remember { mutableStateOf<Uri?>(null) }
    val unnamed = stringResource(R.string.local_signing_unnamed)
    val picker = rememberLauncherForActivityResult(LocalSigningOpenDocument) { uri ->
        val token = openToken
        openToken = null
        if (token != null) {
            if (uri == null) {
                controller.close()
                visible = false
            } else {
                originalUri = uri
                scope.launch(Dispatchers.IO) {
                    loadLocalSigningFile(controller, token, context, uri, unnamed)
                }
            }
        }
    }
    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pkcs7-signature"),
    ) { uri ->
        val pending = savePicker
        savePicker = null
        val source = originalUri
        if (pending != null && controller.finishSavePicker(pending, uri != null) && uri != null) {
            scope.launch(Dispatchers.IO) {
                saveLocalSigningFile(controller, pending.ready.token, context, uri, source)
            }
        }
    }
    localFileSigningLifetime(controller, unlocked) { visible = false }
    val choose = {
        if (openToken == null && savePicker == null && controller.state.value != LocalFileSigningState.Saving) {
            visible = true
            originalUri = null
            val token = controller.begin()
            launchLocalSigningPicker(controller, token, { openToken = it }) { picker.launch(arrayOf("*/*")) }
        }
        Unit
    }
    localFileSigningButton(unlocked, openToken != null || savePicker != null || state == LocalFileSigningState.Saving, choose)
    if (visible) {
        localFileSigningDialog(
            state = state,
            pickerPending = openToken != null || savePicker != null || state == LocalFileSigningState.Saving,
            onConfirm = { displayed ->
                confirmLocalFileSigning(displayed, controller, scope) { ready ->
                    if (savePicker == null) {
                        controller.requestSave(ready)?.let { pending ->
                            savePicker = pending
                            runCatching { saver.launch("${ready.name}.csig") }.onFailure {
                                savePicker = null
                                controller.fail(ready.token)
                            }
                        }
                    }
                }
            },
            onChoose = choose,
            onClose = { controller.close(); visible = false },
        )
    }
}

@Composable
internal fun localFileSigningDialog(
    state: LocalFileSigningState,
    pickerPending: Boolean,
    onConfirm: (LocalFileSigningState) -> Unit,
    onChoose: () -> Unit,
    onClose: () -> Unit,
) {
    val armed = rememberConsentArmed(state)
    AccessibleConsentDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("local-signing-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        icon = { JuntaIconBubble(iconRes = R.drawable.ic_ui_signature, tone = JuntaTone.CORAL) },
        title = { Text(stringResource(R.string.local_signing_title), textAlign = TextAlign.Center) },
        text = {
            FilterObscuredTouches()
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.local_signing_scope))
                localFileSigningDetails(state)
                if (!pickerPending) {
                    TextButton(
                        onClick = onChoose,
                        modifier = consentActionModifier(),
                    ) { Text(stringResource(R.string.local_signing_choose)) }
                }
            }
        },
        confirmButton = {
            if (state is LocalFileSigningState.Review || state is LocalFileSigningState.Ready) {
                TextButton(onClick = { onConfirm(state) },
                    modifier = consentActionModifier(Modifier.testTag("local-signing-confirm")),
                    enabled = !pickerPending &&
                    (state !is LocalFileSigningState.Review || armed)) {
                    Text(stringResource(if (state is LocalFileSigningState.Review) {
                        R.string.signing_confirm
                    } else R.string.local_signing_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onClose, modifier = consentActionModifier(Modifier.testTag("local-signing-cancel"))) {
                Text(stringResource(if (state is LocalFileSigningState.Review) R.string.cancel else R.string.close))
            }
        },
    )
}

@Composable
private fun localFileSigningDetails(state: LocalFileSigningState) {
    when (state) {
        is LocalFileSigningState.Review -> {
            Text(stringResource(R.string.local_signing_name, state.name), Modifier.testTag("local-signing-name"))
            Text(stringResource(R.string.local_signing_size, state.document.byteCount))
            Text(stringResource(R.string.signing_document_sha256, state.document.sha256ForDisplay().orEmpty()))
            if (state.document.byteCount == 0) Text(stringResource(R.string.local_signing_empty))
            Text(stringResource(R.string.signing_certificate, state.certificateOwner))
        }
        else -> Text(stringResource(when (state) {
            LocalFileSigningState.Loading -> R.string.local_signing_loading
            LocalFileSigningState.Signing -> R.string.local_signing_signing
            is LocalFileSigningState.Ready, is LocalFileSigningState.AwaitingSave -> R.string.local_signing_ready
            LocalFileSigningState.Saving -> R.string.local_signing_saving
            LocalFileSigningState.Saved -> R.string.local_signing_saved
            is LocalFileSigningState.Failed -> localSigningFailureRes(state.reason)
            else -> R.string.local_signing_failed
        }))
    }
}

@Composable
private fun localFileSigningLifetime(controller: LocalFileSigningController, unlocked: Boolean, onLock: () -> Unit) {
    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(unlocked) {
        if (!unlocked) { controller.close(); onLock() }
    }
}

@Composable
private fun localFileSigningButton(unlocked: Boolean, pickerPending: Boolean, onOpen: () -> Unit) {
    JuntaToolTile(
        iconRes = R.drawable.ic_ui_signature,
        title = stringResource(R.string.local_signing_title),
        caption = stringResource(R.string.home_key_sign),
        onClick = onOpen,
        subtitle = if (unlocked) null else stringResource(R.string.local_signing_unlock),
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

private fun launchLocalSigningPicker(
    controller: LocalFileSigningController,
    token: Long,
    setPending: (Long?) -> Unit,
    launch: () -> Unit,
) {
    setPending(token)
    runCatching(launch).onFailure { setPending(null); controller.fail(token) }
}

private fun localSigningFailureRes(reason: LocalSigningFailure): Int = when (reason) {
    LocalSigningFailure.READ -> R.string.local_signing_read_failed
    LocalSigningFailure.LIMIT -> R.string.local_signing_limit
    LocalSigningFailure.SIGN -> R.string.local_signing_sign_failed
    LocalSigningFailure.SAVE -> R.string.local_signing_save_failed
    LocalSigningFailure.PICKER -> R.string.local_signing_picker_failed
}
