package dev.junta.firmamobile.ui

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPreviewPageNavigationTest {
    @Test fun singlePageHasNoNavigation() {
        val state = PdfPreviewPagePolicy.initial().withPageCount(1)
        assertFalse(state.canGoPrev)
        assertFalse(state.canGoNext)
        PdfPreviewPageAction.entries.forEach { assertEquals(state, state.move(it)) }
    }

    @Test fun zeroAndInvalidPageCountsUseSafeSentinel() {
        for (count in listOf(0, -1, Int.MIN_VALUE)) {
            val state = PdfPreviewPagePolicy.initial().withPageCount(12)
                .move(PdfPreviewPageAction.LAST).withPageCount(count)
            assertEquals(0, state.pageCount)
            assertEquals(0, state.page)
            assertFalse(state.canGoPrev)
            assertFalse(state.canGoNext)
            PdfPreviewPageAction.entries.forEach { assertEquals(state, state.move(it)) }
        }
    }

    @Test fun multiplePagesSupportAllDirectionsAndClamping() {
        val first = PdfPreviewPagePolicy.initial().withPageCount(5)
        assertFalse(first.canGoPrev)
        assertTrue(first.canGoNext)
        val second = first.move(PdfPreviewPageAction.NEXT)
        assertEquals(1, second.page)
        assertEquals(first, second.move(PdfPreviewPageAction.PREVIOUS))
        val last = second.move(PdfPreviewPageAction.LAST)
        assertEquals(4, last.page)
        assertFalse(last.canGoNext)
        assertEquals(last, last.move(PdfPreviewPageAction.NEXT))
        assertEquals(first, last.move(PdfPreviewPageAction.FIRST))
        assertEquals(1, last.withPageCount(2).page)
    }

    @Test fun retryKeepsPageAndNewSourceStartsFromZero() {
        val state = PdfPreviewPagePolicy.initial().withPageCount(9)
            .move(PdfPreviewPageAction.LAST).retry().retry()
        assertEquals(8, state.page)
        assertEquals(2L, state.attempt)
        assertEquals(3L, state.retry().attempt)
        assertEquals(state.page, state.retry().page)
        val newSource = PdfPreviewPagePolicy.initial()
        assertEquals(0, newSource.page)
        assertEquals(0L, newSource.attempt)
        assertEquals(0, newSource.pageCount)
    }

    @Test fun seededRandomActionsPreserveBoundsAndAttemptTokens() {
        val random = Random(1205)
        repeat(500) {
            var state = PdfPreviewPagePolicy.initial().withPageCount(random.nextInt(-5, 2001))
            repeat(100) {
                val before = state
                when (random.nextInt(8)) {
                    0, 1, 2, 3 -> {
                        val action = PdfPreviewPageAction.entries.random(random)
                        state = before.move(action)
                        assertEquals(before.attempt, state.attempt)
                        assertEquals(before.pageCount, state.pageCount)
                    }
                    4 -> {
                        state = before.retry()
                        assertEquals(before.attempt + 1, state.attempt)
                        assertEquals(before.page, state.page)
                        assertEquals(before.pageCount, state.pageCount)
                    }
                    5, 6 -> {
                        val count = random.nextInt(-5, 2001)
                        state = before.withPageCount(count)
                        assertEquals(count.coerceAtLeast(0), state.pageCount)
                        assertEquals(before.page.coerceIn(0, (state.pageCount - 1).coerceAtLeast(0)), state.page)
                        assertEquals(before.attempt, state.attempt)
                    }
                    else -> {
                        state = PdfPreviewPagePolicy.initial()
                        assertEquals(0, state.page)
                        assertEquals(0L, state.attempt)
                    }
                }
                if (state.pageCount > 0) {
                    assertTrue(state.page in 0 until state.pageCount)
                } else {
                    assertEquals(0, state.page)
                }
                assertEquals(state.pageCount > 0 && state.page > 0, state.canGoPrev)
                assertEquals(state.pageCount > 0 && state.page < state.pageCount - 1, state.canGoNext)
            }
        }
    }
}
