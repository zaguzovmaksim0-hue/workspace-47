package dev.junta.firmamobile.browser.download

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import dev.junta.firmamobile.docintel.OfficialPdfSource
import java.io.IOException

internal enum class SavedDownloadAction { OPEN, SHARE }

/** A completed SAF write in this process, never a URL or a durable permission. */
internal class SavedDownloadActions private constructor(
    private val uri: Uri,
    val displayName: String?,
    val bytes: Long,
    private val mime: String,
) {
    // The MIME type controls visibility only. Read actual bytes on demand; never replay the download.
    fun pdfSource(resolver: ContentResolver): OfficialPdfSource? {
        if (mime != "application/pdf" || bytes <= 0) return null
        return OfficialPdfSource { resolver.openInputStream(uri) ?: throw IOException() }
    }

    fun launch(action: SavedDownloadAction, start: (Intent) -> Unit): Boolean = try {
        val safeMime = DownloadMimePolicy.safe(mime)
        val target = when (action) {
            SavedDownloadAction.OPEN -> Intent(Intent.ACTION_VIEW).setDataAndType(uri, safeMime)
            SavedDownloadAction.SHARE -> Intent(Intent.ACTION_SEND).setType(safeMime).putExtra(Intent.EXTRA_STREAM, uri)
        }
        target.clipData = ClipData.newRawUri(null, uri)
        target.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(if (action == SavedDownloadAction.SHARE) Intent.createChooser(target, null) else target)
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    companion object {
        private const val FALLBACK = DownloadMimePolicy.FALLBACK
        private const val MAX_DISPLAY_NAME = 512

        fun isDocumentUri(uri: Uri): Boolean =
            uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank() && !uri.path.isNullOrBlank()

        /** Called on I/O after closing and checking the destination write. Metadata is optional. */
        fun read(resolver: ContentResolver, uri: Uri, bytes: Long): SavedDownloadActions? {
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                }
            }.getOrNull()
            val type = runCatching { resolver.getType(uri) }.getOrNull()
            return confirmed(uri, name, type, bytes)
        }

        fun confirmed(uri: Uri, name: String?, type: String?, bytes: Long): SavedDownloadActions? {
            if (!isDocumentUri(uri) || bytes !in 0..DocumentDownloadPlan.MAX_BYTES) return null
            val normalized = DownloadMimePolicy.parse(type)
            // A provider display name is a label, not a suggested path to rewrite.
            val displayName = name?.takeIf {
                it.isNotBlank() && it.length <= MAX_DISPLAY_NAME && it.none(::unsafeLabel)
            }
            val resolvedMime = when {
                normalized != null && DownloadMimePolicy.isActive(normalized) -> FALLBACK
                normalized != null && normalized != FALLBACK -> normalized
                else -> viewerHint(displayName)
            }
            return SavedDownloadActions(uri, displayName, bytes, resolvedMime)
        }

        // PDF receipts are the only inferred viewer type. The provider label is never a path,
        // and the hint neither verifies the file contents nor changes the saved document.
        private fun viewerHint(name: String?): String {
            val plainName = name != null && name == name.trim()
            val hasPathSeparator = name?.any { it == '/' || it == '\\' } == true
            if (name == null || !plainName || hasPathSeparator) return FALLBACK
            val parts = name.split('.')
            return if (parts.size >= 2 && parts.all { it.isNotBlank() } &&
                parts.last().equals("pdf", ignoreCase = true)
            ) "application/pdf" else FALLBACK
        }

        private val hiddenCategories = setOf(CharCategory.FORMAT, CharCategory.LINE_SEPARATOR,
            CharCategory.PARAGRAPH_SEPARATOR)

        private fun unsafeLabel(c: Char): Boolean = c.isISOControl() || c.category in hiddenCategories
    }
}
