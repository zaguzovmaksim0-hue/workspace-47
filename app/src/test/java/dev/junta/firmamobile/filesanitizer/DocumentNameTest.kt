package dev.junta.firmamobile.filesanitizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentNameTest {
    @Test
    fun legacySpanishWordMisreadAsLatin1IsRecoveredExactlyOnce() {
        assertEquals("Resolución.pdf", name("ResoluciÃ³n.pdf"))
        assertEquals("Año de emisión.pdf", name("AÃ±o de emisiÃ³n"))
        assertEquals("Deducción.pdf", suggestDocumentName("attachment; filename=DeducciÃ³n.pdf;", PDF))
        assertEquals("Inscripció.pdf", name("InscripciÃ³.pdf"))
    }

    @Test
    fun correctOrAmbiguousLegacyTextAndExplicitCharsetsAreNotSecondGuessed() {
        assertEquals("MÃE.pdf", name("MÃE.pdf"))
        assertEquals("Río y año.pdf", name("Río y año.pdf"))
        assertEquals("Río y aÃ±o.pdf", name("Río y aÃ±o.pdf"))
        assertEquals("Ã©.pdf", name("Ã©.pdf"))
        assertEquals("Río.pdf", name("Ri\u0301o.pdf"))
        val explicit = "attachment; filename*=UTF-8''Resoluci%C3%83%C2%B3n.pdf"
        assertEquals("ResoluciÃ³n.pdf", suggestDocumentName(explicit, PDF))
    }

    @Test
    fun extendedNameWinsAndOnlyOnePercentEncodingLayerIsDecoded() {
        val header = "attachment; filename=plain.txt; FILENAME* = \"UTF-8'es'Alt%2Ba%20N%C2%BA%201\"; "
        assertEquals("Alt+a Nº 1.pdf", suggestDocumentName(header, PDF))
        assertEquals("B+%20.pdf", name("B+%20.pdf"))
        assertEquals("B+%20.pdf", suggestDocumentName("inline; filename*=UTF-8''B+%2520.pdf", PDF))
        assertEquals("Sección.pdf", suggestDocumentName("inline; filename*=iso-8859-1'es'Secci%F3n.pdf", PDF))
        val broken = "attachment; filename=\"A; B.pdf\"; filename*=UTF-8''%C3"
        assertEquals("A; B.pdf", suggestDocumentName(broken, PDF))
    }

    @Test
    fun confirmedMediaFillsGapsAndRetainsCompatibleSignatureSuffixes() {
        assertEquals("documento.pdf", suggestDocumentName(null, " APPLICATION/PDF ; version=1.7"))
        assertEquals("documento.bin", suggestDocumentName("inline", null))
        assertEquals("factura.xsig", name("factura.XSIG", "application/xml"))
        assertEquals("acta.xml", name("acta", "text/xml; charset=utf-8"))
        assertEquals("acta.csig", name("acta.bin", "application/pkcs7-signature"))
        assertEquals("acta.p7s", name("acta.p7s", "application/pkcs7-signature"))
        assertEquals("foto.jpeg", name("foto.jpeg", "image/jpeg"))
        assertEquals("foto.jpg", name("foto.tmp", "image/jpeg"))
        assertEquals("alta.2026.pdf", name("alta.2026"))
        assertEquals("alta.pdf", name("alta.PDF", "application/octet-stream"))
        assertEquals("dato.bin", name("dato", null))
        assertEquals("datos.zip", name("datos", "application/zip"))
    }

    @Test
    fun contradictoryOrActiveTypesAreNotRenamedAsDocuments() {
        assertNull(name("factura.pdf", "application/xml"))
        assertNull(name("acta.zip", PDF))
        assertNull(name("acta.pdf", "text/html"))
        assertNull(name("acta.pdf", "malformed"))
        assertNull(name("acta.pdf", "application/unknown"))
        assertNull(name("acta.pdf", "application/pdf\r"))
        assertNull(name("factura.exe"))
        assertNull(name("informe.html.pdf"))
        assertNull(name("CON.pdf"))
    }

    @Test
    fun riskyNamesDoNotTurnIntoASuggestionOrCompeteWithTheDefault() {
        for (raw in listOf("../recibo", "dir/recibo", "dir\\recibo", "a\uff0fb", ".oculto", "a\u202eb", "a\u0000b")) {
            assertNull(name(raw))
        }
        for (header in listOf(
            "inline; filename=A; FILENAME=B", "attachment; filename*=UTF-8''dir%2Frecibo",
            "attachment; filename*=UTF-8''%00", "inline; filename=uno; x", "inline; filename*=UTF-8''%C3",
        )) {
            assertNull(suggestDocumentName(header, PDF))
        }
        assertNull(name("a\uD83D.pdf"))
        assertNull(name("\uFFFD.pdf"))
    }

    @Test
    fun occupiedNamesFoldCaseNormalizationAndTrailingProviderPadding() {
        val names = listOf("RESOLUCIO\u0301N.PDF ", "resolución (1).pdf.", "Resolución (３).pdf")
        val header = "attachment; filename=\"ResoluciÃ³n.pdf\""
        assertEquals("Resolución (2).pdf", suggestDocumentName(header, PDF, names))
        assertEquals("Resolución (2).pdf", suggestDocumentName(header, PDF, names.reversed()))
        assertEquals("Resolución.pdf", suggestDocumentName(header, PDF))
    }

    @Test
    fun collisionAfterTruncationPreservesSuffixAndUnicodeClusters() {
        val stem = "ñ".repeat(86) + "📄" + "ó".repeat(128)
        val header = "attachment; filename=\"$stem.pdf\""
        val first = "ñ".repeat(86) + "📄.pdf"
        assertEquals(first, suggestDocumentName(header, PDF))
        assertEquals("ñ".repeat(86) + " (1).pdf", suggestDocumentName(header, PDF, listOf(first)))
        val cluster = "a".repeat(175) + "q\u0307x"
        assertEquals("a".repeat(175) + ".pdf", name(cluster))
    }

    @Test
    fun refusesOversizedSnapshotsAndNamesInsteadOfIgnoringACollision() {
        val names = List(4_096) { "libre $it.pdf" }
        val header = "inline; filename=acta.pdf"
        assertEquals("acta.pdf", suggestDocumentName(header, PDF, names))
        assertNull(suggestDocumentName(header, PDF, names + "acta.pdf"))
        assertNull(suggestDocumentName(header, PDF, listOf("a".repeat(1_025))))
        assertNull(name("a".repeat(16_384)))
        assertNull(name("x".repeat(4_097)))
    }

    private fun name(raw: String, mime: String? = PDF) = suggestDocumentName("attachment; filename=\"$raw\"", mime)

    private companion object {
        const val PDF = "application/pdf"
    }
}
