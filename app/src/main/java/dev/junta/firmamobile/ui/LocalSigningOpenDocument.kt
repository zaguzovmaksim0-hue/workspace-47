package dev.junta.firmamobile.ui

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.openVerifiedLocalSigningDestination

private const val LOCAL_SIGNING_NAME_MAX_CHARS = 160

internal object LocalSigningOpenDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
}

internal fun localSigningName(context: Context, uri: Uri, fallback: String): String = runCatching {
    require(uri.scheme == "content")
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        cursor.getString(0)?.take(LOCAL_SIGNING_NAME_MAX_CHARS)?.filter {
            !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt()
        }?.replace('/', '_')?.replace('\\', '_')?.trim()?.ifBlank { null }
    }
}.getOrNull() ?: fallback

internal fun loadLocalSigningFile(
    controller: LocalFileSigningController,
    token: Long,
    context: Context,
    uri: Uri,
    fallback: String,
) {
    controller.load(token, localSigningName(context, uri, fallback)) {
        require(uri.scheme == "content")
        checkNotNull(context.contentResolver.openInputStream(uri))
    }
}

internal fun saveLocalSigningFile(
    controller: LocalFileSigningController,
    token: Long,
    context: Context,
    uri: Uri,
    originalUri: Uri?,
) {
    val resolver = context.contentResolver
    var discardable = false
    // A replacement may be offered by a provider. Unknown size is not proof of emptiness.
    controller.save(token, discardUnfinished = {
        if (discardable) DocumentsContract.deleteDocument(resolver, uri)
    }) {
        require(uri.scheme == "content")
        openVerifiedLocalSigningDestination(originalUri, uri, querySize = {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && cursor.getType(index) == Cursor.FIELD_TYPE_INTEGER) {
                    cursor.getLong(index).takeUnless { cursor.moveToNext() }
                } else null
            }
        }) {
            val isDocument = DocumentsContract.isDocumentUri(context, uri)
            checkNotNull(resolver.openOutputStream(uri, "wt")).also { discardable = isDocument }
        }
    }
}
