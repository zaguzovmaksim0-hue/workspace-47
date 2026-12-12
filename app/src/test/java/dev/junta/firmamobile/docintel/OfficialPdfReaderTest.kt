package dev.junta.firmamobile.docintel

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class OfficialPdfReaderTest {
    @Before fun ready() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun rotatedTextHasPhysicalPageNumbersAndNoRawResult() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val pdf = SyntheticOfficialPdf.create("", "Expediente: PRUEBA-45/2026\nCSV: TEST12AB34CD56EF", rotation = rotation)
            val labels = mutableListOf<String>()
            val result = inspect(pdf) { page, text ->
                assertEquals(2, page)
                labels += text.toString().trim()
            }
            assertEquals("rotation $rotation", PdfRead.Complete(2, 1), result)
            assertTrue("rotation $rotation", labels.single().contains("TEST12AB34CD56EF"))
            assertFalse(result.toString().contains("TEST12"))
        }
    }

    @Test fun aBorrowedPageIsWipedBeforeReturningAndAfterFailure() {
        val pdf = SyntheticOfficialPdf.create("Only a synthetic label")
        var borrowed: CharSequence? = null
        assertEquals(PdfRead.Complete(1, 1), inspect(pdf) { _, text -> borrowed = text })
        assertTrue(checkNotNull(borrowed).all { it == '\u0000' })
        assertEquals(PdfRead.Refusal.UNSUPPORTED, inspect(pdf) { _, text ->
            borrowed = text
            throw IOException("synthetic")
        })
        assertTrue(checkNotNull(borrowed).all { it == '\u0000' })
    }

    @Test fun encryptedEvenWhenTheDefaultPasswordWorks() {
        for (password in listOf("", "fixture-password")) {
            val bytes = ByteArrayOutputStream()
            PDDocument.load(SyntheticOfficialPdf.create("TEST LABEL")).use { doc ->
                doc.protect(StandardProtectionPolicy("owner-fixture", password, AccessPermission()))
                doc.save(bytes)
            }
            assertEquals(PdfRead.Refusal.ENCRYPTED, inspect(bytes.toByteArray()) { _, _ -> error("No delivery") })
        }
    }

    @Test fun nonTextAndWrongFilesAreNotSentToTheConsumer() {
        assertEquals(PdfRead.Refusal.NO_TEXT, inspect(SyntheticOfficialPdf.create("", "")))
        assertEquals(PdfRead.Refusal.UNSUPPORTED, inspect("test.xml\n%PDF-1.4".toByteArray()))
        assertEquals(PdfRead.Refusal.UNSUPPORTED, inspect(byteArrayOf()))
        assertEquals(PdfRead.Refusal.UNSUPPORTED, inspect("%PDF-1.4\nunfinished".toByteArray()))
    }

    @Test fun aPageNumberByItselfCannotMakeAVisuallyUnreadPageCountAsText() {
        val counters = listOf("1", "1 / 1", "Página 1 de 1", "Pàgina 1 de 1", "Páxina 1 de 1", "1. orrialdea", "Page 1 of 1")
        for (label in counters) {
            assertEquals(label, PdfRead.Refusal.NO_TEXT, inspect(SyntheticOfficialPdf.create(label)))
        }
        val body = "Plazo de un mes desde el día siguiente al de la notificación."
        val mixed = SyntheticOfficialPdf.create(body, "Pág. 2 de 2", rotation = 90)
        val delivered = mutableListOf<Int>()
        assertEquals(PdfRead.Complete(2, 1), inspect(mixed) { page, _ -> delivered += page })
        assertEquals(listOf(1), delivered)
        assertEquals(PdfRead.Complete(1, 1), inspect(SyntheticOfficialPdf.create("CSV: TestA123456789BX\n1 / 1")))
    }

    @Test fun pageOverflowIsRejectedBeforePublishingAnyText() {
        val tooMany = SyntheticOfficialPdf.create(*Array(PdfLimits.PAGES + 1) { "Test" })
        assertEquals(PdfRead.Refusal.LIMIT, inspect(tooMany) { _, _ -> error("No delivery") })
    }

    @Test fun overlongTextIsNotSilentlyTruncated() {
        val tooLong = SyntheticOfficialPdf.create("A".repeat(PdfLimits.PAGE_CHARS + 1))
        assertEquals(PdfRead.Refusal.LIMIT, inspect(tooLong))
    }

    @Test fun readsAtMostOneByteBeyondTheLimitAndClosesEvenOnRefusal() {
        val source = CountingInput()
        assertEquals(PdfRead.Refusal.LIMIT, runBlocking { OfficialPdfReader.inspect({ source }) })
        assertEquals(PdfLimits.BYTES + 1, source.consumed)
        assertTrue(source.wasClosed)
    }

    @Test fun nonPdfStreamStopsWithinOneBlockEvenWhenTheProviderNeverEnds() {
        val source = CountingInput(hasHeader = false)
        val result = runBlocking { OfficialPdfReader.inspect({ source }) }
        assertEquals(PdfRead.Refusal.UNSUPPORTED, result)
        assertTrue(source.consumed in 5..DEFAULT_BUFFER_SIZE)
        assertTrue(source.wasClosed)
    }

    @Test fun zeroLengthReadsAndShortStreamsStillProgressAndCleanUp() {
        val bytes = SyntheticOfficialPdf.create("Example receipt")
        val stream = object : ByteArrayInputStream(bytes) {
            var call = 0
            var borrowed: ByteArray? = null
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                borrowed = target
                return if (++call % 2 == 0) 0 else super.read(target, offset, minOf(17, length))
            }
        }
        val result = runBlocking { OfficialPdfReader.inspect({ stream }) }
        assertEquals(PdfRead.Complete(1, 1), result)
        assertTrue(checkNotNull(stream.borrowed).all { it == 0.toByte() })
    }

    @Test fun permissionFailureIsNotMisreportedAsUnrecognizedText() {
        val result = runBlocking { OfficialPdfReader.inspect({ throw SecurityException("synthetic") }) }
        assertEquals(PdfRead.Refusal.READ_FAILED, result)
    }

    @Test fun callerCancellationEscapesRatherThanBecomingARefusal() {
        val stream = object : ByteArrayInputStream(SyntheticOfficialPdf.create("A sample")) {
            var wasClosed = false
            override fun close() { wasClosed = true }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                OfficialPdfReader.inspect({ stream }) { _, _ -> throw CancellationException("test") }
            }
        }
        assertTrue(stream.wasClosed)
    }

    private fun inspect(bytes: ByteArray, sink: (Int, CharSequence) -> Unit = { _, _ -> }): PdfRead =
        runBlocking { OfficialPdfReader.inspect({ bytes.inputStream() }, sink) }

    private class CountingInput(private val hasHeader: Boolean = true) : InputStream() {
        var consumed = 0
        var wasClosed = false
        override fun read(): Int { consumed++; return 0 }
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (hasHeader && consumed == 0) "%PDF-".toByteArray().copyInto(bytes, offset)
            consumed += length
            return length
        }
        override fun close() { wasClosed = true }
    }
}
