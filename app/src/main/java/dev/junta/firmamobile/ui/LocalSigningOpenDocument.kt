package dev.junta.firmamobile.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.LocalFileSigningState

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
    val size = localSigningSize(context, uri)
    controller.load(token, localSigningName(context, uri, fallback), size) {
        require(uri.scheme == "content")
        checkNotNull(context.contentResolver.openInputStream(uri))
    }
}

private fun localSigningSize(context: Context, uri: Uri): Long? = runCatching {
    require(uri.scheme == "content")
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0).takeIf { size -> size >= 0 } else null
    }
}.getOrNull()

internal fun saveLocalSigningFile(
    controller: LocalFileSigningController,
    token: Long,
    context: Context,
    uri: Uri,
    sourceUri: Uri,
) {
    val resolver = context.contentResolver
    var discardable = false
    // This URI comes only from the signature CREATE_DOCUMENT picker. Some providers
    // can offer replacement; never truncate or delete a destination known to contain data.
    val suggestedName = (controller.state.value as? LocalFileSigningState.Ready)
        ?.name?.let { "$it.csig" }.orEmpty()
    controller.save(
        token,
        discardUnfinished = { if (discardable) DocumentsContract.deleteDocument(resolver, uri) },
        retryOnFailure = true,
        destination = { LocalSigningDestination(uri.toString(), localSigningName(context, uri, suggestedName)) },
    ) {
        require(uri.scheme == "content" && uri != sourceUri)
        val size = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
            }
        }.getOrNull()
        require(size == null || size == 0L)
        val stream = checkNotNull(resolver.openOutputStream(uri, "wt"))
        discardable = size == 0L && DocumentsContract.isDocumentUri(context, uri)
        stream
    }
}
