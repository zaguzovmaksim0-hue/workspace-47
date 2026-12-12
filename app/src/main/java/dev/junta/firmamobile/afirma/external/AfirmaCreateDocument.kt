package dev.junta.firmamobile.afirma.external

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContract
import dev.junta.firmamobile.afirma.servlet.AfirmaDocumentOutput
import dev.junta.firmamobile.afirma.servlet.FileChoice
import dev.junta.firmamobile.afirma.servlet.SignedFileDestination
import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.ui.history.openEmptyJournalTarget
import java.io.InputStream
import java.io.OutputStream

/** An inert result: the callback itself neither resolves nor opens the document. */
internal class AfirmaCreateDocument(
    context: Context,
    private val output: AfirmaDocumentOutput,
) : ActivityResultContract<Unit, FileChoice>() {
    private val app = context.applicationContext

    // Some SAF providers append .xml or .p7s to a name with a non-standard extension.
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .setType(if (output.mimeType == "application/pdf") output.mimeType else "application/octet-stream")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .putExtra(Intent.EXTRA_TITLE, output.fileName)

    override fun parseResult(resultCode: Int, intent: Intent?): FileChoice = when (resultCode) {
        Activity.RESULT_CANCELED -> FileChoice.Cancelled
        Activity.RESULT_OK -> selectedDocument(intent, writing = true)?.let {
            FileChoice.Selected(SafSignatureFile(app, it, output.fileName.substringAfterLast('.')))
        } ?: FileChoice.Failed
        else -> FileChoice.Failed
    }
}

/** Read only the framework result envelope. Never decode arbitrary extras or take a persistent grant. */
internal fun selectedDocument(result: Intent?, writing: Boolean): Uri? = runCatching {
    val granted = requireNotNull(result).flags
    val required = Intent.FLAG_GRANT_READ_URI_PERMISSION or
        (if (writing) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    require(granted and required == required && granted and Intent.FLAG_GRANT_PREFIX_URI_PERMISSION == 0)
    require(result.clipData == null && result.selector == null)
    val uri = requireNotNull(result.data)
    require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
    require(uri.encodedQuery == null && uri.encodedFragment == null && uri.userInfo == null && uri.port == -1)
    require(uri.pathSegments.size == 2 && uri.pathSegments.first() == "document")
    require(uri.pathSegments.last().isNotBlank())
    uri
}.getOrNull()

/** Checked only after fresh foreground consent, not when an ActivityResult arrives. */
internal fun Context.requireExternalDocument(uri: Uri) {
    require(DocumentsContract.isDocumentUri(this, uri))
    val provider = checkNotNull(packageManager.resolveContentProvider(checkNotNull(uri.authority), 0))
    require(provider.applicationInfo.uid != Process.myUid())
}

/** Do not overwrite an existing document or try to delete a provider's file on failure. */
private class SafSignatureFile(
    private val app: Context,
    private val uri: Uri,
    private val extension: String,
) : SignedFileDestination {
    override fun openOutput(): OutputStream {
        app.requireExternalDocument(uri)
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val size = checkNotNull(app.contentResolver.query(uri, columns, null, null, null)).use { cursor ->
            require(cursor.count == 1 && cursor.moveToFirst())
            val name = checkNotNull(cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
            require(name == DownloadFileName.safe(name) && name.endsWith(".$extension", ignoreCase = true))
            require(name.split('.').drop(1).none(DownloadFileName::dangerousSuffix))
            val index = cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)
            require(cursor.getType(index) == Cursor.FIELD_TYPE_INTEGER)
            cursor.getLong(index)
        }
        // Metadata can already be stale. Never truncate, and check the actual handle before writing.
        return checkNotNull(openEmptyJournalTarget(
            size, { app.contentResolver.openFileDescriptor(uri, "wa") }, { it.statSize },
        ) { ParcelFileDescriptor.AutoCloseOutputStream(it) })
    }

    override fun openReadback(): InputStream = checkNotNull(app.contentResolver.openInputStream(uri))
}
