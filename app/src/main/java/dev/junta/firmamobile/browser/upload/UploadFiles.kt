package dev.junta.firmamobile.browser.upload

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import dev.junta.firmamobile.browser.readableUri
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class PreparedUpload(val file: File, val limit: UploadLimit, val bytes: Long)

/** One private directory per chooser request. Never retain the caller, the View, or the provider URI. */
internal class UploadFiles(
    private val app: Context,
    private val io: CoroutineDispatcher,
    private val granted: (Uri) -> Boolean,
) {
    private val id = UUID.randomUUID().toString()
    @Volatile private var discarded = false
    private val privateDir get() = uploadDirectory(app, "work", id)
    private val attachments get() = uploadDirectory(app, "pdf", id)
    private val captures get() = uploadDirectory(app, "capture", id)

    fun newCapture(replace: UploadPhoto?, checkpoint: () -> Unit): CaptureOutput {
        checkpoint()
        val file = File.createTempFile("page-", ".jpg", captures.apply { mkdirs() })
        var prepared = false
        return try {
            val uri = FileProvider.getUriForFile(app, app.uploadAuthority, file)
            checkpoint()
            prepared = true
            CaptureOutput(app, file, uri, replace)
        } finally {
            if (!prepared || discarded) file.delete()
        }
    }

    fun readCapture(output: CaptureOutput, checkpoint: () -> Unit): UploadPhoto {
        return try {
            checkpoint()
            if (output.file.length() <= 0) throw UploadFailure(UploadProblem.CameraEmpty)
            output.file.inputStream().use {
                importUploadPhoto(it, privateDir.apply { mkdirs() }, checkpoint)
            }
        } finally {
            output.file.delete()
        }
    }

    fun readPhotos(uris: List<Uri>, checkpoint: () -> Unit): List<UploadPhoto> {
        val pages = mutableListOf<UploadPhoto>()
        var complete = false
        try {
            for (uri in uris) {
                checkpoint()
                if (uri.authority == app.uploadAuthority || !readableUri(uri, granted)) {
                    throw UploadFailure(UploadProblem.Unreadable)
                }
                val input = app.contentResolver.openInputStream(uri) ?: throw UploadFailure(UploadProblem.Unreadable)
                input.use { pages += importUploadPhoto(it, privateDir.apply { mkdirs() }, checkpoint) }
            }
            checkpoint()
            complete = true
        } finally {
            if (!complete || discarded) pages.forEach { it.jpeg.delete() }
        }
        return pages
    }

    fun prepare(photos: List<UploadPhoto>, limit: UploadLimit, checkpoint: () -> Unit): PreparedUpload {
        val pdf = renderUploadPdf(photos, limit, privateDir, checkpoint)
        return PreparedUpload(pdf, limit, pdf.length())
    }

    /** Check our exact draft and provider, not just a scheme or a self-reported MIME type. */
    fun publish(draft: PreparedUpload, checkpoint: () -> Unit): Uri {
        checkpoint()
        val file = File(attachments, "${UUID.randomUUID()}/document.pdf")
        var published = false
        return try {
            val result = copyApprovedPdf(draft, file)
            checkpoint()
            published = true
            result
        } finally {
            if (!published || discarded) file.parentFile?.deleteRecursively()
        }
    }

    private fun copyApprovedPdf(draft: PreparedUpload, file: File): Uri {
        val valid = draft.file.parentFile == privateDir && draft.limit.fits(draft.bytes) &&
            draft.file.length() == draft.bytes
        if (!valid) throw UploadFailure(UploadProblem.Processing)
        draft.file.copyTo(file)
        val result = FileProvider.getUriForFile(app, app.uploadAuthority, file)
        val readable = readableUri(result) { uri ->
            app.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize == draft.bytes } == true
        }
        if (!readable) throw UploadFailure(UploadProblem.Processing)
        return result
    }

    fun discard(file: File) {
        CoroutineScope(io).launch { file.delete() }
    }

    fun clear(keepAttachment: Boolean = false) {
        if (!keepAttachment) discarded = true
        CoroutineScope(io).launch {
            privateDir.deleteRecursively()
            captures.deleteRecursively()
            if (!keepAttachment) attachments.deleteRecursively()
        }
    }
}
