package dev.junta.firmamobile.catastroref

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CadastralReferenceTest {
    @Test
    fun publicUrbanExampleSplitsBlockPlotMapAndUnit() {
        // Dirección General del Catastro, "La referencia catastral", example 1.
        val reference = checked("9872023VH5797S0001WX")
        val urban = reference.layout as ParcelLayout.Urban
        assertEquals("98720", urban.block)
        assertEquals("23", urban.plot)
        assertEquals("VH5797S", urban.mapSheet)
        assertFalse(urban.isDiseminado)
        assertEquals("9872023VH5797S", reference.parcelKey)
        assertEquals("0001", reference.unit)
        assertEquals("WX", reference.controlLetters)
    }

    @Test
    fun secondPublishedVectorUsesTheSpanishAlphabetAfterEnye() {
        // Independent weighted sums: 151 % 23 = 13 (D), 674 % 23 = 7 (U).
        val reference = checked("4117004VP3141E0001DU")
        val urban = reference.layout as ParcelLayout.Urban
        assertEquals("41170", urban.block)
        assertEquals("04", urban.plot)
        assertEquals("VP3141E", urban.mapSheet)
        assertEquals("DU", reference.controlLetters)
    }

    @Test
    fun ruralExamplePreservesLeadingZerosAndTheZeroUnit() {
        // DGC CSGC, Bloque VI, tema 25, figure 25.2. The sums are 138 and 265, not the FP on the FAQ.
        val reference = checked("13077A018000390000MS")
        val rural = reference.layout as ParcelLayout.Rural
        assertEquals("13", rural.delegation)
        assertEquals("077", rural.municipality)
        assertEquals('A', rural.sector)
        assertEquals("018", rural.polygon)
        assertEquals("00039", rural.plot)
        assertEquals("0000", reference.unit)
        assertEquals("MS", reference.controlLetters)
        assertEquals(ReferenceIssue.CHECKSUM_MISMATCH, CadastralReference.parse("13077A018000390000FP"))
    }

    @Test
    fun olderScatteredUrbanFormatIsNotMistakenForRural() {
        // DGC CSGC, Bloque VI, tema 25: urbano en diseminado.
        val reference = checked("002500400PH18B0001JS")
        val urban = reference.layout as ParcelLayout.Urban
        assertTrue(urban.isDiseminado)
        assertEquals("00250", urban.block)
        assertEquals("04", urban.plot)
        assertEquals("00PH18B", urban.mapSheet)
    }

    @Test
    fun sectorEnyeFallsBetweenNAndOAndCaseFoldingIsLocaleIndependent() {
        // Synthetic substitutions in the public rural example; all leave DC2 unchanged.
        val letters = mapOf('I' to "ZS", 'N' to "FS", 'Ñ' to "IS", 'O' to "WS", 'Z' to "TS")
        for ((letter, controls) in letters) {
            val expected = "13077" + letter + "018000390000" + controls
            val parsed = checked(expected.lowercase(Locale.ROOT))
            assertEquals(expected, parsed.canonical)
            assertEquals(letter, (parsed.layout as ParcelLayout.Rural).sector)
        }
    }

    @Test
    fun sameParcelComparesAllFourteenCharactersNotTheUnitOrTheControls() {
        val reference = checked("9872023VH5797S0001WX")
        val otherUnit = checked("9872023vh5797s0002em")
        val differentBlock = checked("9770409VH5797S0001DX")
        assertTrue(reference.sameParcelAs(otherUnit))
        assertTrue(otherUnit.sameParcelAs(reference))
        assertTrue(reference.sameParcelAs(reference))
        assertFalse(reference.sameParcelAs(differentBlock))
        assertFalse(reference.sameParcelAs(checked("13077A018000390000MS")))
    }

    @Test
    fun onlyCompleteUngroupedTwentyCharacterInputIsAccepted() {
        val full = "9872023VH5797S0001WX"
        val inputs = listOf(
            "", full.take(14), full.take(18), full.dropLast(1), full + "X", " $full", "$full\n",
            "9872023 VH5797S 0001 WX", "13 077 A 018 00039 0000 MS", "1".repeat(1_000_000),
        )
        for (input in inputs) assertEquals(ReferenceIssue.WRONG_LENGTH, CadastralReference.parse(input))
    }

    @Test
    fun rejectConfusableOrHiddenCharactersBeforeFoldingEvenAtControlPositions() {
        val base = "13077I018000390000ZS"
        val forbidden = listOf(
            'ı', 'İ', 'ſ', 'K', 'ß', 'Ó', 'Н', '９', '٩', ' ', '-', '\u0000', '\n', '\t', '\u00A0',
            '\u0303', '\u200B', '\u202E', '\u2066', '\uFEFF', '\uD800', '\uDC00',
        )
        for (index in base.indices) {
            for (ch in forbidden) {
                val input = base.replaceRange(index, index + 1, ch.toString())
                assertEquals(ReferenceIssue.UNSUPPORTED_CHARACTER, CadastralReference.parse(input))
            }
        }
    }

    @Test
    fun noRawParcelOrUnitLeaksThroughModelOrErrorRendering() {
        for (raw in listOf("9872023VH5797S0001WX", "13077A018000390000MS")) {
            val reference = checked(raw)
            val display = "$reference / " + reference.layout + " / " + CadastralReference.parse(raw + "!")
            assertFalse(display.contains(reference.parcelKey))
            assertFalse(display.contains(reference.unit))
            assertFalse(display.contains(raw.take(5)))
        }
    }

    private fun checked(input: String): CadastralReference {
        val result = CadastralReference.parse(input)
        check(result is CadastralReference) { "Expected a supported reference; got $result" }
        return result
    }
}
