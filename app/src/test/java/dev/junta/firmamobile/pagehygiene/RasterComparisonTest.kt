package dev.junta.firmamobile.pagehygiene

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RasterComparisonTest {
    private val width = 128
    private val height = 192

    @Test fun blankBacksDoNotFloodTheDuplicateListOrSuggestRotation() {
        val index = PageComparison()
        val white = IntArray(width * height) { -1 }
        repeat(3) { i ->
            val result = index.add(width, height, white)
            assertEquals(i + 1, result.number)
            assertEquals(PreviewInk.WHITE, result.ink)
            assertNull(result.match)
            assertNull(result.correctClockwise)
        }
        val speckles = IntArray(width * height) { gray(249) }
        speckles[537] = gray(43)
        assertEquals(PreviewInk.SPARSE, index.add(width, height, speckles).ink)
        assertNull(index.add(width, height, speckles).match)
    }

    @Test fun uniformDarkOrPastelSheetsAreNotWhiteAndAnInkMarkCannotBeErasedByAWhiteAverage() {
        val index = PageComparison()
        for (value in listOf(0, 176, 232)) {
            val sheet = IntArray(width * height) { gray(value) }
            assertEquals(PreviewInk.PRESENT, index.add(width, height, sheet).ink)
        }
        val mark = IntArray(width * height) { -1 }
        for (x in 4 until 12) for (y in 7 until 15) mark[width * y + x] = 0xff2020ff.toInt()
        assertEquals(PreviewInk.PRESENT, index.add(width, height, mark).ink)
    }

    @Test fun exactMatchesPreferEarliestIdenticalPreviewOverAnEarlierRescan() {
        val index = PageComparison()
        val data = page(Random(19))
        val untouched = data.copyOf()
        index.add(width, height, rescan(data, Random(331)))
        index.add(width, height, data)
        assertEquals(2, index.add(width, height, data).match?.earlierPage)
        val repeated = index.add(width, height, data)
        assertEquals(2, repeated.match?.earlierPage)
        assertEquals(Resemblance.IDENTICAL_PREVIEW, repeated.match?.kind)
        assertTrue(untouched.contentEquals(data))
    }

    @Test fun seededRescansMatchAtAllQuarterTurnsWithoutInventingAnAbsoluteOrientation() {
        val random = Random(19_513)
        repeat(128) { sample ->
            val index = PageComparison()
            val original = page(random)
            index.add(width, height, original)
            var image = rescan(original, random)
            var w = width
            var h = height
            repeat(4) { n ->
                val check = index.add(w, h, image)
                assertNull(check.correctClockwise)
                assertEquals("sample $sample turn $n", 1, check.match?.earlierPage)
                assertEquals(Resemblance.SIMILAR_PREVIEW, check.match?.kind)
                assertEquals((360 - n * 90) % 360, check.match?.alignClockwise)
                w = if (n % 2 == 0) height else width
                h = if (n % 2 == 0) width else height
                image = rescan(original, random).rotated(n + 1)
            }
        }
    }

    @Test fun seededDifferentLayoutsAndAspectRatiosDoNotMatch() {
        val random = Random(97)
        repeat(256) {
            val index = PageComparison()
            val sample = page(random)
            index.add(width, height, sample)
            assertNull(index.add(width, height, page(random)).match)
            assertNull(index.add(width * 2, height, IntArray(sample.size * 2) { sample[it / 2] }).match)
        }
    }

    @Test fun aSmallFeederShiftIsStillSimilarButUnrelatedRegionsAreNot() {
        val random = Random(6412)
        repeat(64) { trial ->
            val index = PageComparison()
            val first = page(random)
            val shifted = IntArray(first.size) { i ->
                if (i % width >= 2 && i / width >= 2) first[i - 2 - 2 * width] else -1
            }
            index.add(width, height, first)
            val match = index.add(width, height, rescan(shifted, random)).match
            assertEquals("case $trial", PageMatch(1, Resemblance.SIMILAR_PREVIEW, 0), match)
        }
    }

    @Test fun scanWithSimilarLayoutButDifferentInkColourIsNotAnExactOrNearMatch() {
        val index = PageComparison()
        val page = page(Random(5647))
        fun colored(ink: Int) = IntArray(page.size) { if (page[it] == -1) -1 else ink }
        index.add(width, height, colored(0xff0000ff.toInt()))
        assertNull(index.add(width, height, colored(0xffff0000.toInt())).match)
    }

    @Test fun aSymmetricRescanMayMatchButDoesNotResolveWhichEndIsUp() {
        val index = PageComparison()
        val original = page(Random(982))
        val symmetric = IntArray(original.size) { minOf(original[it], original[original.lastIndex - it]) }
        index.add(width, height, symmetric)
        val check = index.add(width, height, rescan(symmetric, Random(4567)))
        assertEquals(PageMatch(1, Resemblance.SIMILAR_PREVIEW, null), check.match)
        assertNull(check.correctClockwise)
    }

    @Test fun dominantLinesMaySuggestAnAxisButNotTopOrBottom() {
        val index = PageComparison()
        val page = page(Random(131))
        repeat(4) { n ->
            val w = if (n % 2 == 0) width else height
            val check = index.add(w, page.size / w, page.rotated(n))
            assertNull(check.correctClockwise)
            assertEquals(if (n % 2 == 0) LineAxis.HORIZONTAL else LineAxis.VERTICAL, check.lineAxis)
        }
        assertNull(index.add(width, height, IntArray(width * height) { gray(15) }).lineAxis)
    }

    @Test fun identicalWhiteBacksDoNotCountAgainstPageNumberingOrExceedBound() {
        val index = PageComparison()
        val white = IntArray(width * height) { -1 }
        repeat(64) { index.add(width, height, white) }
        val extra = runCatching { index.add(width, height, white) }
        assertTrue(extra.exceptionOrNull() is IllegalArgumentException)
    }

    private fun IntArray.rotated(turns: Int): IntArray {
        var data = this
        repeat(turns) { turn ->
            val w = if (turn % 2 == 0) width else height
            val h = size / w
            data = IntArray(size) { i -> data[(h - 1 - i % h) * w + i / h] }
        }
        return data
    }

    private fun page(random: Random) = IntArray(width * height) { -1 }.also { pixels ->
        repeat(12) { line ->
            val start = random.nextInt(8, 45)
            val end = random.nextInt(54, 120)
            val top = random.nextInt(5, 9) + 15 * line
            for (x in start..end) {
                for (y in top..top + 3) pixels[y * width + x] = gray(45)
            }
        }
    }

    private fun rescan(original: IntArray, random: Random) = IntArray(original.size) { i ->
        gray(((original[i] and 255) + random.nextInt(-14, 4)).coerceIn(0, 255))
    }

    private fun gray(value: Int) = (255 shl 24) or value * 65_793
}
