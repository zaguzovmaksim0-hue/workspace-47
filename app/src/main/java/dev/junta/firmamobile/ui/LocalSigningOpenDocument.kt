package dev.junta.firmamobile.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.OperationCanceledException
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSigningDestination
import kotlinx.coroutines.CancellationException

private const val DESTINATION_NAME_MAX_CHARS = 165
private const val DESTINATION_NAME_MAX_BYTES = 255
// Reserve five UTF-16 units and UTF-8 bytes for the .csig suffix added by the picker.
private const val SOURCE_NAME_MAX_CHARS = DESTINATION_NAME_MAX_CHARS - 5
private const val SOURCE_NAME_MAX_BYTES = DESTINATION_NAME_MAX_BYTES - 5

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
        sanitizeDestinationName(cursor.getString(0))
    }
}.getOrNull() ?: sanitizeDestinationName(fallback) ?: "unnamed"

private fun sanitizeDestinationName(name: String?): String? =
    sanitizeLocalSigningName(name, DESTINATION_NAME_MAX_CHARS, DESTINATION_NAME_MAX_BYTES)

private fun sanitizeLocalSigningName(
    name: String?,
    maxChars: Int = SOURCE_NAME_MAX_CHARS,
    maxBytes: Int = SOURCE_NAME_MAX_BYTES,
): String? {
    val raw = name.orEmpty()
    val result = StringBuilder()
    var index = 0
    var bytes = 0
    while (index < raw.length && result.length < maxChars) {
        val codePoint = raw.codePointAt(index)
        index += Character.charCount(codePoint)
        val type = Character.getType(codePoint)
        if (!Character.isISOControl(codePoint) && type != Character.FORMAT.toInt() &&
            type != Character.SURROGATE.toInt()
        ) {
            val part =
                if (codePoint == '/'.code || codePoint == '\\'.code) "_" else String(Character.toChars(codePoint))
            val partBytes = part.toByteArray(Charsets.UTF_8).size
            if (result.length + part.length > maxChars ||
                bytes + partBytes > maxBytes
            ) break
            result.append(part)
            bytes += partBytes
        }
    }
    return result.toString().trimStart().trimEnd { it == '.' || it.isWhitespace() }.ifBlank { null }
}

internal data class LocalSigningMetadata(val name: String, val size: Long?)

internal fun localSigningMetadata(context: Context, uri: Uri, fallback: String): LocalSigningMetadata {
    val safeFallback = sanitizeLocalSigningName(fallback) ?: "unnamed"
    val unknown = LocalSigningMetadata(safeFallback, null)
    if (uri.scheme != "content") return unknown
    val resolver = context.contentResolver
    return runCatching {
        try {
            resolver.queryLocalSigningMetadata(
                uri, safeFallback, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            )
        } catch (_: IllegalArgumentException) {
            resolver.queryLocalSigningMetadata(uri, safeFallback, arrayOf(OpenableColumns.DISPLAY_NAME))
        } catch (_: UnsupportedOperationException) {
            resolver.queryLocalSigningMetadata(uri, safeFallback, arrayOf(OpenableColumns.DISPLAY_NAME))
        } ?: unknown
    }.getOrElse { error ->
        when (error) {
            is SecurityException, is CancellationException, is OperationCanceledException -> throw error
            is RuntimeException -> unknown
            else -> throw error
        }
    }
}

// One retry at most. Prefer the display name; an omitted size remains unknown.
private fun ContentResolver.queryLocalSigningMetadata(
    uri: Uri,
    fallback: String,
    projection: Array<String>,
): LocalSigningMetadata? =
    query(uri, projection, null, null, null)?.use { it.readLocalSigningMetadata(fallback) }

private fun Cursor.readLocalSigningMetadata(fallback: String): LocalSigningMetadata {
    if (!moveToFirst()) return LocalSigningMetadata(fallback, null)
    val nameIndex = getColumnIndex(OpenableColumns.DISPLAY_NAME)
    val sizeIndex = getColumnIndex(OpenableColumns.SIZE)
    val name = if (nameIndex >= 0) sanitizeLocalSigningName(getString(nameIndex)) else null
    val size = if (sizeIndex >= 0 && getType(sizeIndex) == Cursor.FIELD_TYPE_INTEGER) {
        getLong(sizeIndex).takeIf { it >= 0L }
    } else {
        null
    }
    return LocalSigningMetadata(name ?: fallback, size)
}

internal fun loadLocalSigningFile(
    controller: LocalFileSigningController,
    token: Long,
    context: Context,
    uri: Uri,
    fallback: String,
) {
    val metadata = runCatching { localSigningMetadata(context, uri, fallback) }.getOrElse { error ->
        when (error) {
            is SecurityException, is OperationCanceledException -> {
                // Claim the selection through load, including its stale/duplicate-token guard.
                controller.load(token, fallback) { throw error }
                return
            }
            else -> throw error
        }
    }
    controller.load(token, metadata.name, metadata.size) {
        require(uri.scheme == "content")
        checkNotNull(context.contentResolver.openInputStream(uri))
    }
}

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
