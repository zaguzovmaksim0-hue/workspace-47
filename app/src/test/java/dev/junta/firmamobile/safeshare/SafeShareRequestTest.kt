package dev.junta.firmamobile.safeshare

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeShareRequestTest {
    private val date = LocalDate.of(2026, 12, 12)
    private val region = SafeShareRegion(0.15, 0.21, 0.39, 0.49)
    private fun page(index: Int) = SafeSharePage(index, emptyList())

    @Test fun recipientIsExplicitAndOnlyAppearsInTheRenderedCopy() {
        val request = SafeShareRequest("CAFE\u0301 EJEMPLO", date, listOf(page(0)))
        assertEquals("CAFÉ EJEMPLO", request.recipient)
        assertFalse(request.toString().contains("EJEMPLO"))
        listOf(
            "", "  ", " ... ", "A".repeat(49), "A\nB", "A\rB", "A\u0000B", "A\u00adB", "A\u200bB",
            "A\u202eB", "A\u2066B", "A\u2028B", "A\uFEFFB", "A\uD800B", "A\u3164B",
        ).forEach { bad ->
            val error = assertThrows(IllegalArgumentException::class.java) {
                SafeShareRequest(bad, date, listOf(page(0)))
            }
            if (bad.isNotEmpty()) assertFalse(error.message.orEmpty().contains(bad))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafeShareRequest("Demo", LocalDate.MAX, listOf(page(0)))
        }
    }

    @Test fun pageOrderAndExplicitMasksAreFrozenBeforeRendering() {
        val masks = mutableListOf(region)
        val selected = mutableListOf(SafeSharePage(2, masks), page(0))
        val request = SafeShareRequest("Demo", date, selected)
        masks.clear()
        selected.clear()
        assertEquals(listOf(2, 0), request.pages.map { it.index })
        assertEquals(listOf(region), request.pages.first().masks)
        assertTrue(request.pages.last().masks.isEmpty())
        assertThrows(UnsupportedOperationException::class.java) {
            (request.pages as MutableList).removeAt(0)
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (request.pages.first().masks as MutableList).clear()
        }
    }

    @Test fun ambiguousOrOverBudgetPlansAreNotSilentlyTruncated() {
        for (pages in listOf(emptyList(), listOf(page(1), page(1)), List(7) { page(it) })) {
            assertThrows(IllegalArgumentException::class.java) { SafeShareRequest("Demo", date, pages) }
        }
        assertThrows(IllegalArgumentException::class.java) { page(-1) }
        assertThrows(IllegalArgumentException::class.java) { page(48) }
        assertThrows(IllegalArgumentException::class.java) { SafeSharePage(0, List(33) { region }) }
    }

    @Test fun nonFiniteOutOfBoundsAndEmptyRectsFailClosed() {
        listOf(-1.0, 1.00001, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { SafeShareRegion(bad, 0.0, 1.0, 1.0) }
            assertThrows(IllegalArgumentException::class.java) { SafeShareRegion(0.0, bad, 1.0, 1.0) }
            assertThrows(IllegalArgumentException::class.java) { SafeShareRegion(0.0, 0.0, bad, 1.0) }
            assertThrows(IllegalArgumentException::class.java) { SafeShareRegion(0.0, 0.0, 1.0, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { SafeShareRegion(0.7, 0.0, 0.7, 1.0) }
        assertThrows(IllegalArgumentException::class.java) { SafeShareRegion(0.0, 0.8, 1.0, 0.4) }
    }

    @Test fun evenSubpixelRectsAlwaysCoverEveryTouchedPixelWithoutCrossingEdges() {
        val rng = Random(0x5353)
        repeat(4_096) {
            val x = rng.nextDouble()
            val y = rng.nextDouble()
            val endX = (x + rng.nextDouble() * rng.nextDouble()).coerceAtMost(1.0)
            val endY = (y + rng.nextDouble() * rng.nextDouble()).coerceAtMost(1.0)
            val w = rng.nextInt(1, 1_801)
            val h = rng.nextInt(1, 1_801)
            val box = SafeShareRegion(x, y, endX, endY).cover(w, h)
            assertTrue(box.left in 0 until box.right && box.right <= w)
            assertTrue(box.top in 0 until box.bottom && box.bottom <= h)
            assertTrue(box.left <= x * w && box.right >= endX * w)
            assertTrue(box.top <= y * h && box.bottom >= endY * h)
        }
    }
}
