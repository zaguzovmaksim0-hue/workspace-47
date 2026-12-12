package dev.junta.firmamobile.filesanitizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentNameBoundaryTest {
    @Test
    fun normalizedAndTemporarySuffixesCannotConcealAConflictingMediaType() {
        assertNull(pdf("Recibo.ＸＭＬ"))
        assertNull(pdf("Recibo．xml"))
        assertNull(pdf("Recibo.xml.tmp"))
        assertNull(pdf("Recibo.xml.pdf"))
        assertNull(pdf("Recibo.xml.pdf.tmp"))
        assertEquals("Recibo.pdf", pdf("Recibo.pdf.tmp"))
        assertEquals("Recibo.pdf", pdf("Recibo.ＰＤＦ"))
        assertEquals("Recibo.pdf", pdf("Recibo.PDF.pdf"))
    }

    @Test
    fun ordinaryAbbreviationsAndDatesDoNotGetMistakenForExtensions() {
        assertEquals("Núm. 012.pdf", pdf("Núm. 012"))
        assertEquals("Justificante exp. 20.01.2026.pdf", pdf("Justificante exp. 20.01.2026.pdf"))
        val envelope = "attachment; filename=Original.p7m"
        assertEquals("Original.p7m", suggestDocumentName(envelope, "application/pkcs7-mime"))
        assertEquals("Original.p7m", suggestDocumentName(envelope, "application/pkcs7-signature"))
    }

    @Test
    fun fullOccupiedSetLeavesRoomForFourDigitCounterAndExtension() {
        val stem = "f".repeat(181)
        val occupied = List(4_096) { number ->
            val suffix = if (number == 0) ".pdf" else " ($number).pdf"
            "F".repeat(180 - suffix.length) + suffix
        }
        val actual = suggestDocumentName("inline; filename=$stem", "application/pdf", occupied)
        assertEquals("f".repeat(169) + " (4096).pdf", actual)
        assertEquals(180, checkNotNull(actual).toByteArray().size)
    }

    @Test
    fun totalSnapshotWorkIsBoundedEvenForDuplicateEntries() {
        val excess = List(1_025) { "a".repeat(1_024) }
        assertNull(suggestDocumentName("inline", "application/pdf", excess))
    }

    private fun pdf(raw: String) = suggestDocumentName("inline; filename=\"$raw\"", "application/pdf")
}
