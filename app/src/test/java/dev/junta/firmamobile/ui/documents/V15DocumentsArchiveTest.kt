package dev.junta.firmamobile.ui.documents

import android.app.Application
import android.net.Uri
import dev.junta.firmamobile.afirma.servlet.nativePadesFixture
import dev.junta.firmamobile.pdfcompress.PdfUploadLimit
import dev.junta.firmamobile.shareintake.FIRST
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class V15DocumentsArchiveTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC)

    @Test
    fun archiveAndFilingCopiesPreserveTheSelectedBytesAndAreWipedOnDismissal() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val bytes = nativePadesFixture()
        val file = DocumentFile(Uri.parse(FIRST), "Documento.pdf", bytes.copyOf())
        val copyTask = DocumentTask(DocumentAction.FILE_COPY, listOf(file), "AEAT", PdfUploadLimit.MB_2)
        val copy = context.runTool(copyTask, clock)
        val renamed = checkNotNull(copy.output)
        assertTrue(renamed.name.contains("2026-12-13"))
        assertArrayEquals(bytes, renamed.bytes)
        copy.close()
        assertTrue(renamed.bytes.all { it == 0.toByte() })
        val zipTask = DocumentTask(DocumentAction.ZIP, listOf(file), "", PdfUploadLimit.MB_2)
        context.runTool(zipTask, clock).use { archive ->
            val output = checkNotNull(archive.output)
            ZipInputStream(output.bytes.inputStream()).use { input ->
                val entries = generateSequence { input.nextEntry }.associate { it.name to input.readBytes() }
                assertTrue(entries.size >= 2)
                assertArrayEquals(bytes, entries.filterKeys { it.endsWith(".pdf") }.values.single())
            }
        }
        assertArrayEquals(bytes, file.bytes)
        file.close()
    }

    @Test
    fun searchOnlyUsesDisplayNamesAndUnconfirmedFilingsStaySeparate() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val files = listOf("Trámite.pdf", "Recibo.pdf").map {
            DocumentFile(Uri.parse(FIRST), it, ByteArray(0))
        }
        val search = DocumentTask(DocumentAction.FIND, files, "recib", PdfUploadLimit.MB_2)
        context.runTool(search, clock).use { result ->
            assertTrue(result.summary.contains(files.last().name))
            assertFalse(result.summary.contains(files.first().name))
        }
        val row = "2026-12-01|Tesorería|REG-123|Revisión"
        val report = DocumentTask(DocumentAction.ACTIVITY, emptyList(), row, PdfUploadLimit.MB_2)
        context.runTool(report, clock).use { result ->
            val csv = checkNotNull(result.output)
            assertEquals("text/csv", csv.mime)
            assertTrue(csv.bytes.decodeToString().contains("REG-123"))
        }
        files.forEach(DocumentFile::close)
    }
}
