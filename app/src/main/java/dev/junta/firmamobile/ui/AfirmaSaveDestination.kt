package dev.junta.firmamobile.ui

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import java.io.OutputStream
import kotlinx.coroutines.CancellationException

/** SAF does not prove that the selected document was newly created. Never delete it,
 * even after a partial write; disclose the selected name when the provider supplies it. */
internal interface AfirmaSaveDestination {
    fun displayName(uri: Uri): String?
    fun open(uri: Uri): OutputStream?
}

internal class ContentResolverSaveDestination(private val resolver: ContentResolver) : AfirmaSaveDestination {
    override fun displayName(uri: Uri): String? {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use(::readDisplayName)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    override fun open(uri: Uri): OutputStream? {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
        return resolver.openOutputStream(uri, "wt")
    }

    private fun readDisplayName(cursor: Cursor): String? {
        if (!cursor.moveToFirst()) return null
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        return if (index >= 0) afirmaSelectedFileName(cursor.getString(index)) else null
    }
}

// Only show the provider's actual display name, never a guessed name from the URI.
internal fun afirmaSelectedFileName(name: String?): String? = name?.takeIf {
    it.isNotBlank() && it.length <= MAX_DISPLAY_NAME_LENGTH && it.codePoints().noneMatch { point ->
        Character.isISOControl(point) || Character.getType(point) in UNSAFE_NAME_CATEGORIES
    }
}

private const val MAX_DISPLAY_NAME_LENGTH = 512
private val UNSAFE_NAME_CATEGORIES = setOf(
    Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
    Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
)
