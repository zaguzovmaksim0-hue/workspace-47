package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalFileSigningState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun rememberLocalSigningSaver(
    controller: LocalFileSigningController,
    scope: CoroutineScope,
    source: () -> Uri?,
    consumePending: () -> LocalFileSigningState.AwaitingSave?,
): ManagedActivityResultLauncher<String, Uri?> {
    val context = LocalContext.current
    return rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pkcs7-signature"),
    ) { uri ->
        val pending = consumePending()
        val originalUri = source()
        if (pending != null && controller.finishSavePicker(pending, uri != null) && uri != null) {
            scope.launch(Dispatchers.IO) {
                saveLocalSigningFile(controller, pending.ready.token, context, uri, originalUri)
            }
        }
    }
}

internal fun handleLocalSigningSelection(
    token: Long?,
    uri: Uri?,
    onCancel: () -> Unit,
    onSelected: (Long, Uri) -> Unit,
) {
    if (token == null) return
    if (uri == null) onCancel() else onSelected(token, uri)
}

internal fun launchLocalSigningSavePicker(
    controller: LocalFileSigningController,
    ready: LocalFileSigningState.Ready,
    setPending: (LocalFileSigningState.AwaitingSave?) -> Unit,
    launch: () -> Unit,
) {
    val pending = controller.requestSave(ready) ?: return
    setPending(pending)
    runCatching(launch).onFailure {
        setPending(null)
        controller.fail(ready.token)
    }
}
