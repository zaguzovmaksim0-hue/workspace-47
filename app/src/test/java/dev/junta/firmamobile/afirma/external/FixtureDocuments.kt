package dev.junta.firmamobile.afirma.external

import android.content.Intent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ResolveInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

/** Synthetic DocumentsProvider: no system picker, user files, real credential or portal. */
internal class FixtureDocuments(context: Context) : ContentProvider(), Closeable {
    private val folder = Files.createTempDirectory("afirma-flow-").toFile()
    private val input = File(folder, "input-provider.xml").apply { writeText(SyntheticFacturae.invoice()) }
    val output = File(folder, "Firma.xsig").apply { check(createNewFile()) }
    var outputSize: () -> Long? = { output.length() }
    var rejectAppend = false
    val outputModes = mutableListOf<String>()
    val reads = AtomicInteger()
    val writes = AtomicInteger()
    val checks = AtomicInteger()
    val inputUri: Uri = DocumentsContract.buildDocumentUri(AUTHORITY, "input")
    val outputUri: Uri = DocumentsContract.buildDocumentUri(AUTHORITY, "output")

    init {
        val app = ApplicationInfo().apply {
            packageName = "example.synthetic.documents"
            uid = Process.myUid() + 100
            enabled = true
            flags = ApplicationInfo.FLAG_INSTALLED
        }
        val info = ProviderInfo().apply {
            name = "example.synthetic.documents.Provider"
            packageName = app.packageName
            applicationInfo = app
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
        }
        val pm = shadowOf(context.packageManager)
        pm.installPackage(PackageInfo().apply {
            packageName = app.packageName
            applicationInfo = app
            providers = arrayOf(info)
        })
        pm.addOrUpdateProvider(info)
        pm.addResolveInfoForIntent(Intent(DocumentsContract.PROVIDER_INTERFACE),
            ResolveInfo().apply { providerInfo = info })
        attachInfo(context, info)
        ShadowContentResolver.registerProviderInternal(AUTHORITY, this)
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/octet-stream"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?,
    ): MatrixCursor {
        val file = if (uri == inputUri) input else output
        val columns = checkNotNull(projection)
        if (uri == inputUri) check(columns.toList() == listOf(OpenableColumns.SIZE))
        return MatrixCursor(columns).apply {
            val size = if (uri == outputUri) outputSize() else file.length()
            addRow(columns.map { if (it == OpenableColumns.SIZE) size else file.name })
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        val file = if (uri == inputUri) input else output
        if (uri == outputUri) outputModes += mode
        if (uri == outputUri && mode == "wa" && rejectAppend) throw FileNotFoundException("No append support")
        when {
            uri == inputUri && mode == "r" -> reads.incrementAndGet()
            uri == outputUri && mode == "wa" -> writes.incrementAndGet()
            uri == outputUri && mode == "r" -> checks.incrementAndGet()
            else -> error("Unexpected synthetic access")
        }
        val flags = if (mode == "r") ParcelFileDescriptor.MODE_READ_ONLY else
            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_APPEND
        val fd = ParcelFileDescriptor.open(file, flags)
        val length = if (mode == "r") file.length() else AssetFileDescriptor.UNKNOWN_LENGTH
        return AssetFileDescriptor(fd, 0, length)
    }

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("No deletion")
    override fun insert(uri: Uri, values: ContentValues?) = error("No insert")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) =
        error("No updates")

    override fun close() {
        input.delete()
        output.delete()
        folder.delete()
    }

    private companion object { const val AUTHORITY = "example.synthetic.documents" }
}
