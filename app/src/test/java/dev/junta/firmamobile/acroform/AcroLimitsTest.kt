package dev.junta.firmamobile.acroform

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AcroLimitsTest {
    @Test fun encryptedIncludingEmptyUserPasswordIsNotPreviewed() {
        for (password in listOf("", UUID.randomUUID().toString())) {
            val bytes = ByteArrayOutputStream()
            PDDocument.load(formPdf("<< /FT /Tx /T (test) >>")).use {
                val policy = StandardProtectionPolicy(UUID.randomUUID().toString(), password, AccessPermission())
                policy.encryptionKeyLength = 128
                it.protect(policy)
                it.save(bytes)
            }
            assertEquals(FormInspection.Encrypted, inspect(bytes.toByteArray()))
        }
    }

    @Test fun closedOnceOnShortReadsFailureTooLargeAndUnreadablePdf() {
        val valid = formPdf("<< /FT /Sig /T (firma) >>")
        val source = Probe(valid, chunk = 7)
        assertTrue(AcroFormInspector.inspect(source) is FormInspection.Preview)
        assertEquals(1, source.closes)
        val failed = Probe(valid, error = IOException("unavailable"))
        assertEquals(FormInspection.Unreadable, AcroFormInspector.inspect(failed))
        assertEquals(1, failed.closes)
        val invalid = Probe("not a PDF".toByteArray())
        assertEquals(FormInspection.Unreadable, AcroFormInspector.inspect(invalid))
        assertEquals(1, invalid.closes)
        val large = Probe(ByteArray(8 * 1024 * 1024 + 2))
        assertEquals(FormInspection.LimitExceeded, AcroFormInspector.inspect(large))
        assertEquals(8 * 1024 * 1024 + 1, large.offset)
        assertEquals(1, large.closes)
    }

    @Test fun acceptsExactlyEightMiBAndDoesNotRelyOnAvailable() {
        val target = 8 * 1024 * 1024
        val bytes = paddedFormPdf(target)
        PDDocument.load(bytes).use { assertEquals(1, it.numberOfPages) }
        val source = Probe(bytes)
        assertEquals(target, bytes.size)
        assertEquals(0, source.available())
        assertTrue(AcroFormInspector.inspect(source) is FormInspection.Preview)
        assertEquals(1, source.closes)
    }

    @Test fun aZeroProgressReadRecoversWithoutSpinningOrTruncating() {
        val source = Probe(formPdf("<< /FT /Tx /T (datos) >>"), chunk = 0)
        assertTrue(AcroFormInspector.inspect(source) is FormInspection.Preview)
        assertEquals(1, source.closes)
    }

    @Test fun cancellationStillClosesTheSourceButIsNotAFormError() {
        val source = Probe(byteArrayOf(), error = CancellationException())
        assertThrows(CancellationException::class.java) { AcroFormInspector.inspect(source) }
        assertEquals(1, source.closes)
    }

    @Test fun noPartialPreviewForMalformedFieldsOrSharedNodes() {
        val valid = "<< /FT /Tx /T (one) >>"
        val invalid = listOf(
            formPdf(valid, "<< /T (noType) >>"),
            formPdf(valid, "<< /FT /Tx /Ff (not flags) >>"),
            formPdf(valid, "<< /FT /Ch /Opt [[(lonely)]] >>"),
            formPdf(valid, roots = listOf(5, 5)),
            formPdf("<< /T (group) /Kids [6 0 R] >>", "<< /T (child) /Kids [5 0 R] >>", roots = listOf(5)),
            formPdf("<< /FT /Tx /Kids [6 0 R 7 0 R] >>", "<< /Subtype /Widget >>", valid, roots = listOf(5)),
        )
        for (pdf in invalid) assertEquals(FormInspection.Unreadable, inspect(pdf))
    }

    @Test fun depthCountAndFieldLengthBoundsApplyToTheWholeReport() {
        fun nested(depth: Int): ByteArray {
            val groups = List(depth - 1) { "<< /T (g) /Kids [${it + 6} 0 R] >>" }
            return formPdf(*groups.toTypedArray(), "<< /FT /Tx /T (leaf) >>", roots = listOf(5))
        }
        fun flat(count: Int) = formPdf(*Array(count) { "<< /FT /Tx /T (f$it) >>" })
        assertTrue(inspect(nested(16)) is FormInspection.Preview)
        assertEquals(FormInspection.LimitExceeded, inspect(nested(17)))
        assertEquals(512, (inspect(flat(512)) as FormInspection.Preview).fields.size)
        assertEquals(FormInspection.LimitExceeded, inspect(flat(513)))
        val tooLong = "a".repeat(513)
        assertEquals(FormInspection.LimitExceeded, inspect(formPdf("<< /FT /Tx /T ($tooLong) >>")))
    }

    @Test fun choicesAndWidgetsHaveAggregateLimitsIndependentOfFieldCount() {
        val labels = "(x) ".repeat(1024)
        val field = "<< /FT /Ch /T (big) /Opt [$labels] >>"
        assertTrue(inspect(formPdf(field, field)) is FormInspection.Preview)
        val extra = "<< /FT /Ch /Opt [(one)] >>"
        assertEquals(FormInspection.LimitExceeded, inspect(formPdf(field, field, extra)))
        val kids = (6..2053).joinToString(" ") { "$it 0 R" }
        val tooMany = formPdf("<< /FT /Btn /Kids [$kids] >>", roots = listOf(5))
        assertEquals(FormInspection.LimitExceeded, inspect(tooMany))
    }

    private fun inspect(bytes: ByteArray) = AcroFormInspector.inspect(bytes.inputStream())

    private class Probe(
        private val bytes: ByteArray,
        private val chunk: Int = 8192,
        private val error: Exception? = null,
    ) : InputStream() {
        var offset = 0
        var closes = 0
        override fun read(): Int = if (offset == bytes.size) -1 else bytes[offset++].toInt() and 255

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (error != null) throw error
            if (offset == bytes.size) return -1
            val size = minOf(chunk, len, bytes.size - offset)
            bytes.copyInto(b, off, offset, offset + size)
            offset += size
            return size
        }

        override fun close() {
            closes++
        }
    }
}
