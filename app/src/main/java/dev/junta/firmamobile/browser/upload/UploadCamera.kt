package dev.junta.firmamobile.browser.upload

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/** A fresh, initially empty target for one explicit camera invocation. No camera or media permission. */
internal class CaptureOutput(
    private val app: Context,
    val file: File,
    private val uri: Uri,
    val replaces: UploadPhoto?,
) {
    fun intent() = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    fun revoke(): Boolean = try {
        app.revokeUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        true
    } catch (_: RuntimeException) {
        false
    }
}

internal class UploadCamera(
    private val editor: UploadEditor,
    private val files: UploadFiles,
    private val launch: (Intent) -> Boolean,
) {
    private var pending: CaptureOutput? = null
    val active get() = pending != null

    fun take(replace: UploadPhoto? = null) {
        val pages = editor.state.pages
        val valid = if (replace == null) pages.size < UPLOAD_PAGE_LIMIT else replace in pages
        if (editor.ready && editor.canCreate && valid) {
            val storage = files
            editor.run({ storage.newCapture(replace, it) }) { output ->
                pending = output
                editor.state = editor.state.copy(busy = true)
                if (!launch(output.intent())) {
                    close()
                    editor.state = editor.state.copy(busy = false, problem = UploadProblem.CameraUnavailable)
                }
            }
        }
    }

    /** Never trust the result Intent's data, thumbnail, MIME type or URI. Only consume our output. */
    fun receive(resultCode: Int) {
        val output = pending ?: return
        pending = null
        val revoked = output.revoke()
        if (resultCode != Activity.RESULT_OK || !revoked) {
            files.discard(output.file)
            if (!revoked) editor.state = editor.state.copy(problem = UploadProblem.CameraUnavailable)
        } else {
            val storage = files
            // Also unlink if a saturated worker rejects the operation before readCapture can start.
            editor.run({ storage.readCapture(output, it) }, { files.discard(output.file) }) { photo ->
                val previous = output.replaces
                val pages = editor.state.pages
                val updated = if (previous == null) pages + photo else pages.map { if (it === previous) photo else it }
                editor.state = editor.state.withPages(updated, files)
                previous?.let { files.discard(it.jpeg) }
            }
        }
    }

    fun close() {
        pending?.let {
            pending = null
            it.revoke()
            files.discard(it.file)
        }
    }
}
