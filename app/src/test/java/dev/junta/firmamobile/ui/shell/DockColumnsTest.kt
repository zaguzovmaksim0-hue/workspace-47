package dev.junta.firmamobile.ui.shell

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockColumnsTest {
    @Test
    fun narrowSpanishDockBorrowsRoomForDocumentsInsteadOfDroppingEveryLabel() {
        // 320dp minus two gutters (16) and two seat insets (4).
        assertEquals(listOf(67, 67, 80, 66), dockColumns(280, listOf(48, 56, 80, 62)))
        assertEquals(listOf(90, 90, 90, 90), dockColumns(360, listOf(48, 56, 80, 62)))
        assertNull(dockColumns(280, listOf(72, 100, 143, 113)))
    }

    @Test
    fun localizedMinimumsFitExactlyWhenPossibleAndNeverStealAnotherTouchTarget() {
        val random = Random(4706)
        repeat(5000) {
            val width = random.nextInt(280, 1600)
            val minimums = List(4) { random.nextInt(48, 300) }
            val columns = dockColumns(width, minimums)
            if (minimums.sum() > width) {
                assertNull(columns)
            } else {
                requireNotNull(columns)
                assertEquals(minimums.size, columns.size)
                assertEquals(width, columns.sum())
                assertTrue(columns.indices.all { columns[it] >= minimums[it] })
                val flexible = columns.filterIndexed { i, column -> column > minimums[i] }
                if (flexible.isNotEmpty()) assertTrue(flexible.max() - flexible.min() <= 1)
            }
        }
    }
}
