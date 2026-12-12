package dev.junta.firmamobile.ui.docintel

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import dev.junta.firmamobile.docintel.SyntheticOfficialPdf
import java.io.Closeable
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowContentResolver

/** Local, synthetic and disposable. Neither a real portal nor a user file is involved. */
internal class DocumentFixture : ContentProvider(), Closeable {
    private val authority = "docintel.synthetic.invalid"
    val inputUri: Uri = Uri.parse("content://$authority/source")
    val outputUri: Uri = Uri.parse("content://$authority/export")
    val reads = AtomicInteger()
    val writes = AtomicInteger()
    val mainThreadIo = AtomicBoolean()
    val input = Files.createTempFile("docintel-input-", ".pdf").toFile()
    val output = Files.createTempFile("docintel-export-", ".ics").toFile()

    fun install() {
        input.writeBytes(SyntheticOfficialPdf.create(
            "REQUERIMIENTO\nCSV: TestA123456789BX\nExpediente: DEMO-2026-00124\n" +
                "Plazo de 3 días hábiles desde el día siguiente al de la notificación.",
        ))
        attachInfo(RuntimeEnvironment.getApplication(), ProviderInfo().apply { authority = this@DocumentFixture.authority })
        ShadowContentResolver.registerProviderInternal(authority, this)
    }

    override fun onCreate(): Boolean = true
    override fun getType(uri: Uri): String = "application/pdf"

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        if (Looper.myLooper() == Looper.getMainLooper()) mainThreadIo.set(true)
        if (uri == inputUri && mode == "r") {
            reads.incrementAndGet()
            val fd = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)
            return AssetFileDescriptor(fd, 0, input.length())
        }
        check(uri == outputUri && mode == "wa")
        writes.incrementAndGet()
        val flags = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_APPEND
        return AssetFileDescriptor(ParcelFileDescriptor.open(output, flags), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): MatrixCursor {
        check(projection?.toList() == listOf(OpenableColumns.SIZE))
        val size = if (uri == inputUri) input.length() else output.length()
        return MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>(size)) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = error("No insert")
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?): Int = error("No update")
    override fun delete(uri: Uri, where: String?, args: Array<out String>?): Int = error("No delete")
    override fun close() {
        input.delete()
        output.delete()
    }
}
