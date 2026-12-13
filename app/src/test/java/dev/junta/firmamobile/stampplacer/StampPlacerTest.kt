package dev.junta.firmamobile.stampplacer

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.junta.firmamobile.afirma.servlet.NativePadesGeometry
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StampPlacerTest {
    private val blank = PageOccupancy(text = emptyList(), previousStamps = emptyList())
    private val style = StampSize(width = 100, height = 24, margin = 10, gap = 4)

    @Test fun bottomRightIsVisualAndUsesTheCropRatherThanTheMediaOrigin() {
        val expected = listOf(
            NativePadesRect(440f, 70f, 540f, 94f),
            NativePadesRect(516f, 250f, 540f, 350f),
            NativePadesRect(60f, 326f, 160f, 350f),
            NativePadesRect(60f, 70f, 84f, 170f),
        )
        val origins = listOf(440 to 70, 250 to 100, 480 to 110, 290 to 60)
        for (turn in 0..3) {
            val page = PDPage(PDRectangle(20f, 30f, 600f, 400f)).apply {
                cropBox = PDRectangle(50f, 60f, 500f, 300f)
                rotation = turn * 90
            }
            val actual = suggestStamp(page, 7, blank, style) as StampSuggestion.Available
            val (x, y) = origins[turn]
            assertEquals(NativePadesVisiblePlacement(7, x, y, x + 100, y + 24), actual.placement)
            assertEquals(expected[turn], actual.geometry.rect)
            assertEquals(NativePadesGeometry.resolve(page, 6, actual.placement), actual.geometry)
        }
    }

    @Test fun anInteriorSlotExactlyBetweenAWordAStampAndTwoBordersIsFound() {
        val page = PDPage(PDRectangle(210f, 120f))
        val blocked = PageOccupancy(
            text = listOf(NativePadesRect(0f, 0f, 39f, 120f)),
            previousStamps = listOf(NativePadesRect(147f, 0f, 210f, 120f)),
            reserved = listOf(NativePadesRect(0f, 0f, 210f, 32f), NativePadesRect(0f, 64f, 210f, 120f)),
        )
        val actual = suggestStamp(page, 1, blocked, style) as StampSuggestion.Available
        assertEquals(NativePadesRect(43f, 36f, 143f, 60f), actual.geometry.rect)
        val encroaching = blocked.copy(text = listOf(blocked.text.single().copy(right = 39.001f)))
        assertSame(StampSuggestion.NoRoom, suggestStamp(page, 1, encroaching, style))
    }

    @Test fun successiveSignersCanFillThePageButCannotOverwritePreviousSignatures() {
        val page = PDPage(PDRectangle(224f, 72f))
        val placed = mutableListOf<NativePadesRect>()
        val content = blank.copy(previousStamps = placed)
        val expected = listOf(114 to 10, 10 to 10, 114 to 38, 10 to 38)
        for ((x, y) in expected) {
            val actual = suggestStamp(page, 1, content, style) as StampSuggestion.Available
            assertEquals(NativePadesRect(x.toFloat(), y.toFloat(), x + 100f, y + 24f), actual.geometry.rect)
            assertFalse(placed.any { it.intersects(actual.geometry.rect) })
            placed += actual.geometry.rect
        }
        assertSame(StampSuggestion.NoRoom, suggestStamp(page, 1, content, style))
        assertEquals(4, placed.size)
    }

    @Test fun reservesExistingPageWidgetsAndLinksEvenWhenNotInMeasuredContent() {
        val page = PDPage(PDRectangle(328f, 44f))
        val annotations = COSArray().apply {
            add(annotation(COSName.WIDGET, PDRectangle(218f, 10f, 100f, 24f)))
            add(annotation(COSName.getPDFName("Link"), PDRectangle(114f, 10f, 100f, 24f)))
            add(annotation(COSName.WIDGET, PDRectangle(0f, 0f)))
        }
        page.cosObject.setItem(COSName.ANNOTS, annotations)
        val before = page.cosObject.toString()
        val result = suggestStamp(page, 1, blank, style) as StampSuggestion.Available
        assertEquals(NativePadesRect(10f, 10f, 110f, 34f), result.geometry.rect)
        assertSame(annotations, page.cosObject.getItem(COSName.ANNOTS))
        assertEquals(before, page.cosObject.toString())
        annotations.add(annotation(COSName.WIDGET, PDRectangle(96f, 19f, 1f, 1f)))
        assertSame(StampSuggestion.NoRoom, suggestStamp(page, 1, blank, style))
    }

    @Test fun emptyWidgetsDoNotHideThePageOrBypassTheAreaBudget() {
        val page = PDPage(PDRectangle(120f, 44f))
        val empty = annotation(COSName.WIDGET, PDRectangle(0f, 50f))
        val annotations = COSArray().apply { add(empty) }
        page.cosObject.setItem(COSName.ANNOTS, annotations)
        assertTrue(suggestStamp(page, 1, blank, style) is StampSuggestion.Available)
        repeat(16_384) { annotations.add(empty) }
        assertSame(StampSuggestion.TooManyAreas, suggestStamp(page, 1, blank, style))
    }

    @Test fun exactFitIsAllowedButNoRoomNeverShrinksTheStampOrChangesPages() {
        val exact = PDPage(PDRectangle(120f, 44f))
        assertTrue(suggestStamp(exact, 1, blank, style) is StampSuggestion.Available)
        exact.cropBox = PDRectangle(0f, 0f, 119.99f, 44f)
        assertSame(StampSuggestion.NoRoom, suggestStamp(exact, 1, blank, style))
        assertSame(StampSuggestion.NoRoom, suggestStamp(PDPage(PDRectangle(2f, 2f)), 1, blank, style))
    }

    @Test fun incompleteMeasurementsOrUnusableGeometryNeverClaimSafePlacement() {
        val page = PDPage(PDRectangle(200f, 100f))
        assertSame(StampSuggestion.Unmeasured, suggestStamp(page, 1, null, style))
        for (number in listOf(-1, 0, 2_001, Int.MAX_VALUE)) {
            assertSame(StampSuggestion.InvalidInput, suggestStamp(page, number, blank, style))
        }
        for (invalid in listOf(style.copy(width = -1), style.copy(height = 0), style.copy(width = 480),
            style.copy(gap = -1), style.copy(margin = Int.MAX_VALUE))) {
            assertSame(StampSuggestion.InvalidInput, suggestStamp(page, 1, blank, invalid))
        }
        for (edge in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -1f, Float.MAX_VALUE)) {
            val bad = blank.copy(text = listOf(NativePadesRect(0f, 0f, edge, 4f)))
            assertSame(StampSuggestion.InvalidInput, suggestStamp(page, 1, bad, style))
        }
        val tooMany = blank.copy(text = List(100_000) { NativePadesRect(0f, 0f, 2f, 2f) })
        assertSame(StampSuggestion.TooManyAreas, suggestStamp(page, 1, tooMany, style))
    }

    @Test fun malformedRotationUnitsPageBoxesAndAnnotationGeometryCannotBecomeBlankSpace() {
        val pages = listOf(
            PDPage().apply { rotation = 45 },
            PDPage().apply { cosObject.setFloat(COSName.getPDFName("UserUnit"), 2f) },
            PDPage().apply { cosObject.removeItem(COSName.MEDIA_BOX) },
            PDPage().apply { cosObject.setItem(COSName.CROP_BOX, COSArray()) },
            PDPage().apply { cosObject.setItem(COSName.ANNOTS, COSInteger.ZERO) },
            PDPage().apply { cosObject.setItem(COSName.ANNOTS, COSArray().apply { add(COSDictionary()) }) },
            PDPage().apply { cosObject.setItem(COSName.ANNOTS, COSArray().apply {
                add(annotation(COSName.WIDGET, PDRectangle(0f, 14_401f)))
            }) },
        )
        for (page in pages) {
            assertSame(StampSuggestion.InvalidInput, suggestStamp(page, 1, blank, style))
        }
    }

    private fun annotation(kind: COSName, rect: PDRectangle) = COSDictionary().apply {
        setItem(COSName.SUBTYPE, kind)
        if (kind == COSName.WIDGET) setItem(COSName.FT, COSName.getPDFName("Sig"))
        setItem(COSName.RECT, rect)
    }
}
