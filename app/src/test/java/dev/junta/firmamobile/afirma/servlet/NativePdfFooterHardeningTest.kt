package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream
import java.util.Locale
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class NativePdfFooterHardeningTest {
    @Test
    fun acceptsPdfFooterWithFormFeedNulCommentsAndLongWhitespace() {
        val variants = listOf(
            "\u000C",
            "\u0000",
            " ".repeat(100) + "\n",
            "\n% comment between startxref and offset\n",
        )
        for (separator in variants) {
            val pdf = buildSingleRevisionPdf(
                afterStartXref = separator,
                beforeEof = "\n% comment before eof\u000C\n",
            )
            PDDocument.load(pdf).use { document ->
                val history = NativePdfSignatureHistory.inspect(pdf, document)
                assertNotNull(history)
                assertTrue(history!!.isEmpty())
            }
        }
    }

    @Test
    fun detectsEarlierRevisionHiddenBehindFormFeedAndCommentFooter() {
        val firstRevision = buildSingleRevisionPdf(
            afterStartXref = "\u000C% hidden revision comment\n",
            beforeEof = "\u0000" + " ".repeat(80) + "\n",
        )
        // Append an incremental update on top of the obfuscated first revision.
        val twoRevisions = ByteArrayOutputStream().use { out ->
            PDDocument.load(firstRevision).use { document ->
                document.documentInformation.title = "Second revision"
                document.documentInformation.cosObject.isNeedToBeUpdated = true
                document.saveIncremental(out)
            }
            out.toByteArray()
        }
        PDDocument.load(twoRevisions).use { document ->
            val history = NativePdfSignatureHistory.inspect(twoRevisions, document)
            assertNotNull(history)
            assertTrue(history!!.isEmpty())
        }

        // Corrupt the earlier revision's xref offset while keeping the obfuscated footer:
        // the scanner must still find it and reject the PDF.
        val firstText = String(twoRevisions, Charsets.ISO_8859_1)
        val startXrefPos = firstText.indexOf("startxref")
        assertTrue(startXrefPos > 0)
        val corrupted = twoRevisions.copyOf()
        var offsetPos = startXrefPos + "startxref".length
        while (offsetPos < corrupted.size && corrupted[offsetPos].toInt() !in '0'.code..'9'.code) {
            offsetPos++
        }
        assertTrue(offsetPos < corrupted.size)
        corrupted[offsetPos] = if (corrupted[offsetPos] == '1'.code.toByte()) '2'.code.toByte() else '1'.code.toByte()
        PDDocument.load(corrupted).use { document ->
            assertNull(NativePdfSignatureHistory.inspect(corrupted, document))
        }
    }

    @Test
    fun rejectsUnmatchedEofMarkerWithoutPrecedingStartXref() {
        val base = buildSingleRevisionPdf(afterStartXref = "\n", beforeEof = "\n")
        val withStrayEof = base + "\n%%EOF\n".toByteArray(Charsets.US_ASCII)
        PDDocument.load(withStrayEof).use { document ->
            assertNull(NativePdfSignatureHistory.inspect(withStrayEof, document))
        }
    }

    @Test
    fun rejectsFooterExceedingBoundedWhitespaceGap() {
        val oversizedGapPdf = buildSingleRevisionPdf(
            afterStartXref = " ".repeat(5_000) + "\n",
            beforeEof = "\n",
        )
        PDDocument.load(oversizedGapPdf).use { document ->
            assertNull(NativePdfSignatureHistory.inspect(oversizedGapPdf, document))
        }
    }

    @Test
    fun acceptsNormalPdfContainingLiteralEofAndStartxrefInContentAndMetadata() {
        val streamBody = "BT (Note about %%EOF and startxref) Tj ET\n% inline comment with %%EOF\n"
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /Title (Guide to %%EOF) >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R >>\nendobj\n",
            "4 0 obj\n<< /Length ${streamBody.length} >>\nstream\n${streamBody}endstream\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        val pdf = body.toString().toByteArray(Charsets.ISO_8859_1)

        PDDocument.load(pdf).use { document ->
            val history = NativePdfSignatureHistory.inspect(pdf, document)
            assertNotNull(history)
            assertTrue(history!!.isEmpty())
        }
    }

    @Test
    fun acceptsVerifiedContentStreamContainingStandaloneEof() {
        val streamBody = "BT\n(Line 1\n%%EOF\nLine 2) Tj\n%%EOF\nET\n"
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /Title (Inline %%EOF text) >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R >>\nendobj\n",
            "4 0 obj\n<< /Length ${streamBody.length} >>\nstream\n${streamBody}endstream\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        val pdf = body.toString().toByteArray(Charsets.ISO_8859_1)

        PDDocument.load(pdf).use { document ->
            val history = NativePdfSignatureHistory.inspect(pdf, document)
            assertNotNull(history)
            assertTrue(history!!.isEmpty())
        }
    }

    @Test
    fun rejectsOversizedCommentBetweenStartXrefAndOffset() {
        val pdf = buildSingleRevisionPdf(
            afterStartXref = "\n% " + "x".repeat(5_000) + "\n",
            beforeEof = "\n",
        )
        PDDocument.load(pdf).use { document ->
            assertNull(NativePdfSignatureHistory.inspect(pdf, document))
        }
    }

    @Test
    fun handlesUnverifiedStreamStartWithoutCrashingAndFailsClosedOnEmbeddedEof() {
        val oversizedNote = "a".repeat(5_000)
        val cleanPdf = buildPdfWithStreamDict(
            dictExtra = "/Note ($oversizedNote)",
            streamBody = "BT (normal payload) Tj ET\n",
        )
        PDDocument.load(cleanPdf).use { document ->
            val history = NativePdfSignatureHistory.inspect(cleanPdf, document)
            assertNotNull(history)
            assertTrue(history!!.isEmpty())
        }

        val eofInUnverifiedStream = buildPdfWithStreamDict(
            dictExtra = "/Note ($oversizedNote)",
            streamBody = "BT\n%%EOF\nET\n",
        )
        PDDocument.load(eofInUnverifiedStream).use { document ->
            assertNull(NativePdfSignatureHistory.inspect(eofInUnverifiedStream, document))
        }
    }

    private fun buildPdfWithStreamDict(dictExtra: String, streamBody: String): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R >>\nendobj\n",
            "4 0 obj\n<< $dictExtra /Length ${streamBody.length} >>\nstream\n${streamBody}endstream\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun buildSingleRevisionPdf(afterStartXref: String, beforeEof: String): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        body.append("startxref").append(afterStartXref).append(xref).append(beforeEof).append("%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
