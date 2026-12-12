package dev.junta.firmamobile.stampplacer

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StampPlacerPropertyTest {
    @Test fun agreesWithIndependentCornerRotationAndEveryOriginOnSmallCroppedPages() {
        val random = Random(15_730_054)
        var placed = 0
        var shifted = 0
        repeat(1_024) { sample ->
            val turn = sample % 4
            val style = StampSize(
                width = random.nextInt(100, 141),
                height = random.nextInt(24, 45),
                margin = random.nextInt(5),
                gap = random.nextInt(4),
            )
            val page = page(random, style, turn)
            val media = NativePadesRect.from(page.mediaBox)
            val visible = NativePadesRect.from(page.cropBox)
            val boxes = obstacles(random, visible)
            val content = PageOccupancy(boxes.take(2), boxes.drop(2), boxes.takeLast(1))
            val wanted = bruteForce(media, visible, boxes, style, turn)
            val actual = suggestStamp(page, 1, content, style)
            val label = "case $sample turn $turn"
            if (wanted == null) {
                assertSame(label, StampSuggestion.NoRoom, actual)
            } else {
                placed++
                if (wanted != bruteForce(media, visible, emptyList(), style, turn)) shifted++
                assertTrue(label, actual is StampSuggestion.Available)
                actual as StampSuggestion.Available
                assertEquals(label, wanted, actual.placement)
                val printed = NativePadesRect.from(actual.geometry.rect.pdf())
                assertEquals(label, actual.geometry.rect, printed)
                assertEquals(label, NativePadesRect(
                    wanted.lowerLeftX.toFloat(), wanted.lowerLeftY.toFloat(),
                    wanted.upperRightX.toFloat(), wanted.upperRightY.toFloat(),
                ), rotate(printed, media, turn))
            }
            val shuffled = PageOccupancy(boxes.shuffled(random), emptyList())
            assertEquals(label, actual, suggestStamp(page, 1, shuffled, style))
        }
        assertTrue("Need both free and blocked pages: $placed", placed in 100..924)
        assertTrue("Need actual collision-driven moves: $shifted", shifted > 50)
    }

    @Test fun eventSweepMatchesExhaustiveGridEvenWithDuplicatesAndSimultaneousRowChanges() {
        val random = Random(15_449)
        repeat(2_048) { id ->
            val x = random.nextInt(40)
            val y = random.nextInt(40)
            val columns = x..x + random.nextInt(25)
            val rows = y..y + random.nextInt(25)
            val sweep = OriginSweep(columns, rows)
            val blocks = List(random.nextInt(1, 23)) {
                val left = x + random.nextInt(-5, 27)
                val bottom = y + random.nextInt(-5, 27)
                (left..left + random.nextInt(15)) to (bottom..bottom + random.nextInt(15))
            }
            for ((xs, ys) in blocks + blocks.take(3)) sweep.exclude(xs, ys)
            val expected = rows.firstNotNullOfOrNull { row ->
                columns.reversed().firstOrNull { column ->
                    blocks.none { (xs, ys) -> column in xs && row in ys }
                }?.let { it to row }
            }
            assertEquals("case $id", expected, sweep.bottomRight())
        }
    }

    @Test fun theLastPossibleRowOnAMaximumPageIsNotSkippedOrLimitedByAnAttemptBudget() {
        val page = PDPage(PDRectangle(14_400f, 14_400f))
        val lines = List(16_384) { index ->
            val y = (index % 14_376).toFloat()
            NativePadesRect(0f, y, 14_400f, y + 1)
        }
        val style = StampSize(100, 24, margin = 0, gap = 0)
        val content = PageOccupancy(lines, emptyList())
        val fit = suggestStamp(page, 1, content, style) as StampSuggestion.Available
        assertEquals(NativePadesRect(14_300f, 14_376f, 14_400f, 14_400f), fit.geometry.rect)
        val oversize = content.copy(previousStamps = listOf(fit.geometry.rect))
        assertSame(StampSuggestion.TooManyAreas, suggestStamp(page, 1, oversize, style))
    }

    private fun page(random: Random, size: StampSize, turn: Int): PDPage {
        val x = random.nextInt(400) / 4f
        val y = random.nextInt(400) / 4f
        val visualW = size.width + 2 * size.margin + random.nextInt(-4, 90) / 4f
        val visualH = size.height + 2 * size.margin + random.nextInt(-4, 90) / 4f
        val w = if (turn % 2 == 0) visualW else visualH
        val h = if (turn % 2 == 0) visualH else visualW
        return PDPage(PDRectangle(x, y, w + 37f, h + 43f)).apply {
            cropBox = PDRectangle(x + 11.25f, y + 19.5f, w, h)
            rotation = 90 * turn
        }
    }

    private fun obstacles(random: Random, crop: NativePadesRect) = List(random.nextInt(6)) {
        val x = random.nextInt(-10, 70) / 4f
        val y = random.nextInt(-10, 70) / 4f
        val left = if (random.nextBoolean()) crop.left + x else crop.right - x
        val bottom = if (random.nextBoolean()) crop.bottom + y else crop.top - y
        NativePadesRect(left, bottom, left + random.nextInt(1, 25) / 4f, bottom + random.nextInt(1, 25) / 4f)
    }

    private fun bruteForce(
        media: NativePadesRect,
        crop: NativePadesRect,
        boxes: List<NativePadesRect>,
        size: StampSize,
        turn: Int,
    ): NativePadesVisiblePlacement? {
        val display = rotate(crop, media, turn)
        val visible = boxes.filter { it.intersects(crop) }.map { rotate(it, media, turn) }
        val left = ceil(display.left).toInt() + size.margin
        val right = floor(display.right).toInt() - size.margin
        val bottom = ceil(display.bottom).toInt() + size.margin
        val top = floor(display.top).toInt() - size.margin
        for (y in bottom..top - size.height) {
            for (x in right - size.width downTo left) {
                val free = visible.all { region ->
                    x + size.width + size.gap <= region.left || x >= region.right + size.gap ||
                        y + size.height + size.gap <= region.bottom || y >= region.top + size.gap
                }
                if (free) return NativePadesVisiblePlacement(1, x, y, x + size.width, y + size.height)
            }
        }
        return null
    }

    // Oracle: rotate all four corners about the centre, not the planner's signed axis search.
    private fun rotate(rect: NativePadesRect, media: NativePadesRect, turn: Int): NativePadesRect {
        val cx = (media.left + media.right) / 2
        val cy = (media.bottom + media.top) / 2
        val corners = listOf(rect.left, rect.right).flatMap { x ->
            listOf(rect.bottom, rect.top).map { y ->
                var dx = x - cx
                var dy = y - cy
                repeat(turn) {
                    val oldX = dx
                    dx = dy
                    dy = -oldX
                }
                if (turn % 2 == 0) (cx + dx) to (cy + dy) else (cy + dx) to (cx + dy)
            }
        }
        return NativePadesRect(
            corners.minOf { it.first }, corners.minOf { it.second },
            corners.maxOf { it.first }, corners.maxOf { it.second },
        )
    }
}
