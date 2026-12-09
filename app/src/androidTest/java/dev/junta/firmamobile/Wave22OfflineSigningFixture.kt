package dev.junta.firmamobile

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateDocumentAccess
import dev.junta.firmamobile.certificate.CertificateDocumentMetadata
import dev.junta.firmamobile.certificate.CertificateReferenceStore
import dev.junta.firmamobile.certificate.CertificateRepository
import dev.junta.firmamobile.certificate.Pkcs12Loader
import dev.junta.firmamobile.certificate.StoredCertificateReference
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.InputStream
import java.util.UUID

internal const val WAVE22_PASSWORD = "test-password-123"
internal const val WAVE22_SIGNATURE_MIME = "application/pkcs7-signature"

internal class Wave22OfflineSigningFixture {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val prefix = "wave22-${UUID.randomUUID()}"
    val pdf = nativeInstrumentedPdf()

    fun <T> withIdentity(block: (CertificateRepository) -> T): T {
        val bytes = instrumentation.context.assets.open("synthetic-identity.p12.b64").bufferedReader()
            .use { Base64.decode(it.readText(), Base64.DEFAULT) }
        return wave22WithCleanup({ bytes.fill(0) }) {
            val uri = Uri.parse("content://dev.junta.firmamobile.tests/$prefix.p12")
            val reference = StoredCertificateReference(
                uri, "synthetic-identity.p12", CertificateRepository.MIME_X_PKCS12,
                bytes.size.toLong(), null,
            )
            val access = object : CertificateDocumentAccess {
                override fun queryMetadata(uri: Uri) = CertificateDocumentMetadata(
                    reference.displayName, CertificateRepository.MIME_X_PKCS12, bytes.size.toLong(),
                )

                override fun takePersistableReadPermission(uri: Uri) = Unit
                override fun releasePersistableReadPermission(uri: Uri) = Unit
                override fun open(uri: Uri): InputStream {
                    check(uri == reference.uri)
                    return ByteArrayInputStream(bytes)
                }
            }
            val store = object : CertificateReferenceStore {
                private var current: StoredCertificateReference? = reference
                override suspend fun read() = current
                override suspend fun write(reference: StoredCertificateReference) { current = reference }
                override suspend fun clear() { current = null }
            }
            block(CertificateRepository(documentAccess = access, referenceStore = store, loader = Pkcs12Loader()))
        }
    }

    // App-owned pending Downloads rows are real content URIs, invisible to other apps.
    // Each insertion establishes its own cleanup before any further I/O can fail.
    fun <T> withPdf(block: (Uri) -> T): T =
        withDocument("$prefix.pdf", "application/pdf") { uri ->
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(pdf) }
            block(uri)
        }

    fun <T> withSignature(block: (Uri) -> T): T =
        // Generic storage MIME preserves the .csig suffix even on providers mapping PKCS#7 to .p7s.
        // The UI's actual CREATE_DOCUMENT MIME and suggested name are asserted separately.
        withDocument("$prefix.pdf.csig", "application/octet-stream") { uri ->
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { }
            check(name(uri).endsWith(".csig")) { "Expected a .csig destination" }
            block(uri)
        }

    private fun <T> withDocument(name: String, mime: String, block: (Uri) -> T): T {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(downloads, values))
        return wave22WithCleanup({ deleteDocument(uri) }) { block(uri) }
    }

    private fun deleteDocument(uri: Uri) {
        // These E2E tests run on API 36; the app itself supports API 26.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("Pending-aware cleanup requires API 30+")
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        wave22DeleteDocument(
            uri = uri,
            delete = { includePending ->
                if (includePending) resolver.delete(uri, args) else resolver.delete(uri, null, null)
            },
            isAbsent = {
                checkNotNull(resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null)) {
                    "Cannot verify absence of fixture URI: $uri"
                }.use { !it.moveToFirst() }
            },
        )
    }

    fun name(uri: Uri): String =
        checkNotNull(resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)).use {
            check(it.moveToFirst())
            it.getString(0)
        }

    fun read(uri: Uri): ByteArray = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

    fun assertNoSignatureRow() {
        val query = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("$prefix%"))
        }
        checkNotNull(resolver.query(
            downloads, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), query, null,
        )).use {
            check(it.count == 1 && it.moveToFirst() && it.getString(0) == "$prefix.pdf") {
                "Only the original synthetic PDF may exist"
            }
        }
    }

    fun <T> withLargeFont(block: () -> T): T {
        val original = shell("settings get system font_scale")
        check(original == "null" || original.toFloatOrNull()?.let { it.isFinite() && it > 0 } == true)
        val restore = if (original == "null") "settings delete system font_scale"
            else "settings put system font_scale $original"
        return wave22WithCleanup({
            shell(restore)
            check(shell("settings get system font_scale") == original) { "font_scale restoration failed" }
        }) {
            shell("settings put system font_scale 2.0")
            check(shell("settings get system font_scale").toFloatOrNull() == 2.0f)
            block()
        }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText().trim() }
        }
}

/** A zero-row delete is not proof of absence: pending rows may be hidden by default. */
internal fun wave22DeleteDocument(uri: Uri, delete: (Boolean) -> Int, isAbsent: () -> Boolean) {
    val deleted = delete(false).let { if (it == 0) delete(true) else it }
    check(deleted >= 1 || (deleted == 0 && isAbsent())) { "Fixture URI not deleted: $uri" }
}

/** Cleanup failures never replace the original assertion/exception. Nested scopes clean independently. */
internal fun <T> wave22WithCleanup(cleanup: () -> Unit, block: () -> T): T {
    var primary: Throwable? = null
    try {
        return block()
    } catch (failure: Throwable) {
        primary = failure
        throw failure
    } finally {
        try {
            cleanup()
        } catch (cleanupFailure: Throwable) {
            val original = primary
            if (original == null) throw cleanupFailure
            if (original !== cleanupFailure) original.addSuppressed(cleanupFailure)
        }
    }
}
