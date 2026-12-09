package dev.junta.firmamobile.certificate

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException

data class CertificateDocumentMetadata(
    val displayName: String?,
    val mimeType: String?,
    val size: Long?,
)

interface CertificateDocumentAccess {
    fun queryMetadata(uri: Uri): CertificateDocumentMetadata

    fun takePersistableReadPermission(uri: Uri)

    fun releasePersistableReadPermission(uri: Uri)

    fun open(uri: Uri): InputStream
}

class ContentResolverCertificateDocumentAccess(
    private val contentResolver: ContentResolver,
) : CertificateDocumentAccess {
    override fun queryMetadata(uri: Uri): CertificateDocumentMetadata = withDocument(uri) { readMetadata(uri) }

    private fun readMetadata(uri: Uri): CertificateDocumentMetadata {
        var displayName: String? = null
        var size: Long? = null
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                displayName = cursor.optionalIndex(OpenableColumns.DISPLAY_NAME)?.let(cursor::getString)
                size = cursor.optionalIndex(OpenableColumns.SIZE)?.let(cursor::getLong)?.takeIf { it >= 0 }
            }
        }
        if (size == 0L) throw FileNotFoundException()
        return CertificateDocumentMetadata(
            displayName = displayName,
            mimeType = contentResolver.getType(uri),
            size = size,
        )
    }

    override fun takePersistableReadPermission(uri: Uri): Unit = withDocument(uri) {
        contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }

    override fun releasePersistableReadPermission(uri: Uri): Unit = withDocument(uri) {
        contentResolver.releasePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }

    override fun open(uri: Uri): InputStream = withDocument(uri) {
        val descriptor = contentResolver.openAssetFileDescriptor(uri, "r") ?: throw FileNotFoundException()
        var transferred = false
        try {
            // Pipes may have unknown length. The loader independently caps the actual stream in that case.
            val length = descriptor.length
            if (length == 0L || length > Pkcs12Loader.MAX_INPUT_BYTES) throw FileNotFoundException()
            descriptor.createInputStream().also { transferred = true }
        } finally {
            if (!transferred) descriptor.close()
        }
    }

    private inline fun <T> withDocument(uri: Uri, operation: () -> T): T {
        require(isCertificateProviderDocument(uri)) { "Invalid certificate document" }
        return try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            throw SecurityException("Certificate read permission denied")
        } catch (_: Exception) {
            // A provider exception may contain a private path, certificate name or other provider data.
            certificateDocumentUnavailable()
        }
    }
}

/** Android's resolver accepts lowercase content; work profile SAF authorities can have a numeric user prefix. */
internal fun isCertificateProviderDocument(uri: Uri): Boolean =
    isValidContentUri(uri) && uri.scheme == ContentResolver.SCHEME_CONTENT && uri.isHierarchical &&
        uri.encodedAuthority?.matches(PROVIDER_AUTHORITY) == true && uri.toString().none(Char::isISOControl)

private val PROVIDER_AUTHORITY = Regex("(?:[0-9]+@)?[A-Za-z0-9._-]+")

// SQL NULL must stay unknown: getLong() can otherwise return zero for a cloud document.
private fun android.database.Cursor.optionalIndex(column: String): Int? =
    getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }

private fun certificateDocumentUnavailable(): Nothing = throw IOException("Certificate document unavailable")
