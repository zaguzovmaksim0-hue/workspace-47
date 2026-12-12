package dev.junta.firmamobile.browser.upload

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.webkit.WebChromeClient.FileChooserParams
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

private const val MAX_HINTS = 64
private const val MAX_HINT_CHARS = 4096
private const val MAX_DOCUMENT_ATTACHMENTS = 8

internal class UploadOwner(
    val current: () -> Boolean,
    val launch: (Intent) -> Boolean,
    val useFile: () -> Unit,
    val reply: (Uri?) -> Unit,
)

/** Unknown file types are not the same as an unrestricted input. Never narrow the original SAF picker. */
internal fun admitsUploadPdf(params: FileChooserParams): Boolean {
    val hints = params.acceptTypes.orEmpty()
    val bounded = hints.size <= MAX_HINTS && hints.sumOf { it?.length?.toLong() ?: 0L } <= MAX_HINT_CHARS
    return !params.isCaptureEnabled && bounded && (hints.all { it.isNullOrBlank() } || hints.any { raw ->
        raw.orEmpty().split(',', ';').any { it.trim().lowercase() in pdfTypes }
    })
}

private val pdfTypes = setOf("application/pdf", ".pdf", "application/*", "*/*")

/** The document owns successful attachments until its navigation epoch ends, not just until the callback. */
internal class SmartUploadAssistant(
    context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val granted: (Uri) -> Boolean = readGrant(context.applicationContext),
) {
    private val app = context.applicationContext
    val authority = app.uploadAuthority
    private val held = mutableListOf<UploadFiles>()
    var current by mutableStateOf<UploadEditor?>(null)
        private set

    fun begin(owner: UploadOwner) {
        check(current == null)
        val files = UploadFiles(app, io, granted)
        current = UploadEditor(owner, files, io, held.size < MAX_DOCUMENT_ATTACHMENTS) { success ->
            current = null
            if (success) held.add(files)
            files.clear(keepAttachment = success)
        }
    }

    fun clear() {
        current?.cancel(chooserSettles = true)
        held.forEach { it.clear() }
        held.clear()
    }
}

private fun readGrant(context: Context): (Uri) -> Boolean = { uri ->
    context.checkUriPermission(
        uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION,
    ) == PackageManager.PERMISSION_GRANTED
}
