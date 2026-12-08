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
    override fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use(::readDisplayName)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    override fun open(uri: Uri): OutputStream? = resolver.openOutputStream(uri, "wt")

    private fun readDisplayName(cursor: Cursor): String? {
        if (!cursor.moveToFirst()) return null
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        return if (index >= 0) cursor.getString(index)?.takeIf(::safeDisplayName) else null
    }

    private fun safeDisplayName(name: String): Boolean =
        name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name.codePoints().noneMatch {
            Character.isISOControl(it) || Character.getType(it) in
                setOf(Character.FORMAT.toInt(), Character.SURROGATE.toInt())
        }

    private companion object { const val MAX_NAME_LENGTH = 512 }
}
