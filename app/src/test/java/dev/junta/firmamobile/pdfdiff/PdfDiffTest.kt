package dev.junta.firmamobile.pdfdiff

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfDiffTest {
    @Test fun separatesSpanishMoneyAndDateWithoutLabelingReferenceNumbers() {
        val old = words("Modelo 303 Total 1.234,56 € fecha 29/02/2024 desde el día")
        val new = words("Modelo 130 Total 1.240,56 € fecha 01/03/2024 desde el día")
        val edits = wordDiff(old, new)
        assertEquals(listOf("303", "1.234,56", "29/02/2024"), edits.map { it.before })
        assertEquals(listOf("130", "1.240,56", "01/03/2024"), edits.map { it.after })
        assertEquals(listOf(1, 3, 6), edits.map { it.beforeIndex })
        assertTrue(edits[0].hints.isEmpty())
        assertEquals(setOf(EditHint.POSSIBLE_AMOUNT), edits[1].hints)
        assertEquals(setOf(EditHint.POSSIBLE_DATE), edits[2].hints)
        assertFalse(edits.toString().contains("1.234,56"))
    }

    @Test fun insertionAndDeletionAreNotLostAroundRepeatedWords() {
        val old = words("la copia de la oficina")
        val new = words("solo la copia de la")
        val edits = wordDiff(old, new)
        assertEquals(listOf("", "oficina"), edits.map { it.before })
        assertEquals(listOf("solo", ""), edits.map { it.after })
        assertTrue(wordDiff(words("uno\ndos"), words("uno\u00a0 dos")).isEmpty())
    }

    @Test fun dateAndCurrencyHintsRecognizeAdjacentSymbolsButNeverValidate() {
        val cases = listOf(
            "Fecha 2026-02-28" to EditHint.POSSIBLE_DATE,
            "al 1.3.2026" to EditHint.POSSIBLE_DATE,
            "Importe: -20 EUR" to EditHint.POSSIBLE_AMOUNT,
            "Total: 2.000€" to EditHint.POSSIBLE_AMOUNT,
            "Saldo: 5,40" to EditHint.POSSIBLE_AMOUNT,
        )
        for ((phrase, tag) in cases) {
            assertEquals(phrase, setOf(tag), wordDiff(emptyList(), words(phrase)).single().hints)
        }
        val amount = wordDiff(words("abono 10 EUR"), words("abono 12 EUR")).single()
        assertEquals(setOf(EditHint.POSSIBLE_AMOUNT), amount.hints)
    }

    @Test fun highlightsADayWithinAWrittenSpanishDateNotASeparateFileNumber() {
        val old = words("Expediente 30 el 10 de enero de 2026")
        val new = words("Expediente 31 el 12 de enero de 2026")
        val edits = wordDiff(old, new)
        assertEquals(2, edits.size)
        assertEquals(setOf(EditHint.POSSIBLE_DATE), edits.last().hints)
        assertTrue(edits.first().hints.isEmpty())
        assertTrue(wordDiff(words("Centro 2 Europa"), words("Centro 3 Europa")).single().hints.isEmpty())
        assertEquals(
            setOf(EditHint.POSSIBLE_DATE),
            wordDiff(words("10 de abril de 2026"), words("10 de mayo de 2026")).single().hints,
        )
    }

    @Test fun seededEditsReconstructTheNewSequenceInOrderWithoutOverlappingRanges() {
        val random = Random(20012)
        repeat(1_024) {
            fun sample() = List(random.nextInt(24)) { "w" + random.nextInt(8) }
            val old = sample()
            val new = sample()
            val result = mutableListOf<String>()
            var head = 0
            for (change in wordDiff(old, new)) {
                assertTrue(change.beforeIndex >= head)
                result += old.subList(head, change.beforeIndex)
                assertEquals(change.afterIndex, result.size)
                val removed = words(change.before)
                val appended = words(change.after)
                head = change.beforeIndex + removed.size
                assertEquals(removed, old.subList(change.beforeIndex, head))
                assertTrue(removed.isNotEmpty() || appended.isNotEmpty())
                result += appended
            }
            result += old.subList(head, old.size)
            assertEquals(new, result)
        }
    }

    @Test fun anchorsSurviveMixedInsertionRemovalAndChanges() {
        val old = listOf("a", "b", "c", "total 50", "e").map(::sample)
        val new = listOf("b", "c", "x", "total 51", "e").map(::sample)
        val edits = comparePages(old, new)
        assertEquals(listOf(1, 2, 3, null, 4, 5), edits.map { it.before?.number })
        assertEquals(listOf(null, 1, 2, 3, 4, 5), edits.map { it.after?.number })
        assertEquals(PageChange.REMOVED, edits.first().kind)
        assertEquals(PageChange.INSERTED, edits[3].kind)
        assertEquals(PageChange.CHANGED, edits[4].kind)
        assertEquals("51", edits[4].text.single().after)
        assertEquals(3, edits.count { it.kind == PageChange.NO_CHANGE_DETECTED })
    }

    @Test fun sampledGridCountsEveryChangedPixelIncludingScanMarginAndColor() {
        val old = IntArray(144 * 144) { -1 }
        val new = old.clone()
        new[0] = 0xff123456.toInt()
        new[143] = 0xff123456.toInt()
        new[142] = 0xff654321.toInt()
        new[new.lastIndex] = 0xff123456.toInt()
        val delta = comparePages(listOf(scan(old)), listOf(scan(new))).single()
        assertEquals(PageChange.CHANGED, delta.kind)
        assertTrue(delta.text.isEmpty())
        assertFalse(checkNotNull(delta.after).hasExtractedWords)
        assertEquals(listOf(GridCell(0, 0, 1), GridCell(0, 11, 2), GridCell(11, 11, 1)), delta.regions)
    }

    @Test fun seededPageEditsPreserveCoverageAndOrderIncludingDuplicates() {
        val random = Random(20020)
        val originals = List(15) { sample("página $it") }
        val insert = sample("extra")
        repeat(512) {
            val n = random.nextInt(2, 14)
            val old = originals.take(n)
            val place = random.nextInt(n + 1)
            val new = old.toMutableList().apply { add(place, insert) }
            val result = comparePages(old, new)
            assertEquals(place, result.indexOfFirst { it.kind == PageChange.INSERTED })
            assertEquals(n, result.count { it.kind == PageChange.NO_CHANGE_DETECTED })
            assertEquals((1..n).toList(), result.mapNotNull { it.before?.number })
            assertEquals((1..n + 1).toList(), result.mapNotNull { it.after?.number })
            val repeated = List(n) { insert }
            val fewer = comparePages(repeated, repeated.dropLast(1))
            assertEquals(PageChange.REMOVED, fewer.last().kind)
            assertEquals((1 until n).toList(), fewer.mapNotNull { it.after?.number })
        }
    }

    @Test fun changedScanDoesNotPairWithUnrelatedInsertedImage() {
        val first = IntArray(144 * 144) { if (it % 11 == 0) -16777216 else -1 }
        val edited = first.clone().also { it[0] = -1 }
        val changes = comparePages(listOf(scan(first)), listOf(scan(IntArray(first.size) { -1 }), scan(edited)))
        assertEquals(listOf(PageChange.INSERTED, PageChange.CHANGED), changes.map { it.kind })
        assertEquals(1, changes.last().regions.single().samples)
    }

    @Test fun seededGridPartitionsAlwaysRecoverPixelChanges() {
        val random = Random(20031)
        repeat(256) {
            val left = IntArray(144 * 144) { random.nextInt() }
            val right = left.clone()
            val modified = List(random.nextInt(1, 400)) { random.nextInt(right.size) }.toSet()
            modified.forEach { right[it] = right[it].inv() }
            val cells = comparePages(listOf(scan(left)), listOf(scan(right))).single().regions
            assertEquals(modified.size, cells.sumOf { it.samples })
            assertEquals(cells.size, cells.distinctBy { it.row to it.column }.size)
            assertTrue(cells.all { it.row in 0..11 && it.column in 0..11 && it.samples in 1..144 })
        }
    }

    private val blank = IntArray(144 * 144) { -1 }
    private val box = PageGeometry(0f, 0f, 300f, 400f, 0)

    private fun scan(pixels: IntArray) = PageSample("", pixels, box)
    private fun sample(text: String) = PageSample(text, blank, box)
}
