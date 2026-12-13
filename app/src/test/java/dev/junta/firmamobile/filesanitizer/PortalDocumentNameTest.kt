package dev.junta.firmamobile.filesanitizer

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalDocumentNameTest {
    @Test
    fun signatureAndArchiveNamesRetainTheDocumentAndMatchTheOuterType() {
        for ((suffix, mime) in envelopes) {
            val name = "Justificante.$suffix"
            val header = "attachment; filename=Justificante." + suffix.uppercase(Locale.ROOT)
            assertEquals(name, suggestDocumentName(header, mime))
            assertEquals(name, suggestDocumentName(header, null))
            assertEquals("Justificante (1).$suffix", suggestDocumentName(header, mime, listOf(name)))
            assertNull(suggestDocumentName(header, "application/pdf"))
        }
    }

    @Test
    fun onlyAnAdjacentDocumentAndEnvelopeAreAccepted() {
        for (suffix in listOf("xml.pdf", "zip.pdf", "pdf.tmp.zip", "xml.pdf.zip", "pdf.csig.zip", "html.pdf.zip")) {
            assertNull(suffix, suggestDocumentName("attachment; filename=Acta.$suffix", null))
        }
        assertNull(suggestDocumentName("attachment; filename=Acta.pdf.zip", "application/xml"))
    }

    @Test
    fun longSpanishNamesReserveTheWholeCompoundSuffixEvenOnCollision() {
        val random = Random(24_1212)
        repeat(128) {
            val (suffix, mime) = envelopes.random(random)
            val stem = List(200) { "ñçíóúae".random(random) }.joinToString("")
            val header = "inline; filename=\"$stem.$suffix\""
            val first = checkNotNull(suggestDocumentName(header, mime))
            val next = checkNotNull(suggestDocumentName(header, mime, listOf(first)))
            assertTrue(first.endsWith(".$suffix"))
            assertTrue(next.endsWith(" (1).$suffix"))
            assertTrue(first.toByteArray().size <= 180 && next.toByteArray().size <= 180)
        }
    }

    @Test
    fun reversibleUppercaseAccentsAndOrdinalsAreRepairedBeforeParsing() {
        assertEquals("RESOLUCIÓN.pdf", pdf("RESOLUCIÃ\u0093N.pdf"))
        assertEquals("ESPAÑA.pdf", pdf("ESPAÃ\u0091A.pdf"))
        assertEquals("Nº 1.pdf", pdf("NÂº 1.pdf"))
        assertEquals("RESOLUCIÓN Nº 1.pdf", pdf("RESOLUCIÃ\u0093N NÂº 1.pdf"))
        assertEquals("Nº 1.pdf", pdf("Nº 1.pdf"))
        assertEquals("Âº.pdf", pdf("Âº.pdf"))
        assertNull(pdf("N\u0093 1.pdf"))
    }

    @Test
    fun metadataAloneCanSupplyADefaultButDoesNotReplaceAnExplicitName() {
        assertEquals("documento.pdf", suggestDocumentName("attachment; size=12345", "application/pdf"))
        val dates = " Inline ; creation-date=\"Mon, 02 Mar 2026 10:00:00 GMT\"; size=123; "
        assertEquals("documento.bin", suggestDocumentName(dates, null))
        assertEquals("Recibo.pdf", suggestDocumentName(dates + "filename=\"   Recibo.pdf\"", "application/pdf"))
        assertEquals("Padrón.pdf", suggestDocumentName("inline; filename*=UTF-8''%20Padr%C3%B3n.pdf", null))
        assertEquals("Acta.pdf", pdf("\u00a0 Acta.pdf"))
    }

    @Test
    fun malformedOrAmbiguousHeadersNeverFallBackToTheGenericName() {
        for (params in listOf("size", "size=1; SIZE=2", "filename=\"\"", "filename*=UTF-8''%C3", "size=\"unfinished")) {
            assertNull(params, suggestDocumentName("attachment; $params", "application/pdf"))
        }
        assertNull(suggestDocumentName("unknown; size=123", "application/pdf"))
        assertNull(pdf("   .pdf"))
        assertNull(pdf("   CON.pdf"))
    }

    private fun pdf(value: String) = suggestDocumentName("attachment; filename=\"$value\"", "application/pdf")

    private val envelopes = listOf(
        "xml.xsig" to "application/xml",
        "pdf.csig" to "application/pkcs7-signature",
        "pdf.p7s" to "application/x-pkcs7-signature",
        "pdf.xsig" to "text/xml",
        "pdf.zip" to "application/zip",
        "xml.zip" to "application/zip",
        "xml.p7m" to "application/pkcs7-mime",
    )
}
