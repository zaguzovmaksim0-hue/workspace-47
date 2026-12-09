package dev.junta.firmamobile.ui.offlineverification

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException

/** Reads SIZE only, never a display name. Used exclusively on the worker dispatcher. */
internal class SafOfflineDocument(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : OfflineDocumentSource {
    override fun declaredSize(): Long? {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        // SIZE is optional; unsupported metadata must not prevent a bounded stream read.
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                val hasValue = column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)
                val isInteger = hasValue && cursor.getType(column) == Cursor.FIELD_TYPE_INTEGER
                if (isInteger) {
                    cursor.getLong(column).takeIf { it >= 0L }
                } else {
                    null
                }
            }
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    override fun open(): OfflineOpenedDocument {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val descriptor = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException()
        var transferred = false
        return try {
            // getLength() may fall back to stat, even when the provider declares UNKNOWN_LENGTH.
            // Only explicit asset lengths are authoritative; unknown assets use the stream cap.
            val size = descriptor.declaredLength.takeIf { it >= 0L }
            // The asset's AutoCloseInputStream owns and closes its ParcelFileDescriptor.
            val document = OfflineOpenedDocument(size, descriptor.createInputStream())
            transferred = true
            document
        } finally {
            if (!transferred) descriptor.close()
        }
    }
}
