package dev.junta.firmamobile.stampplacer

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.junta.firmamobile.afirma.servlet.NativePadesGeometry
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StampPageTest {
    private val blank = PageOccupancy(emptyList(), emptyList())
    private val size = StampSize(100, 24, margin = 0, gap = 0)

    @Test fun priorInvisibleSignatureIsNotMistakenForBrokenTextOrAnObstacle() {
        val page = PDPage(PDRectangle(100f, 24f))
        val point = NativePadesRect(0f, 0f, 0f, 0f)
        val actual = suggestStamp(page, 1, blank.copy(previousStamps = listOf(point)), size)
        assertTrue(actual is StampSuggestion.Available)
        assertSame(StampSuggestion.InvalidInput, suggestStamp(page, 1, blank.copy(text = listOf(point)), size))
        val line = point.copy(top = 12f)
        val invalid = blank.copy(previousStamps = listOf(line))
        assertSame(StampSuggestion.InvalidInput, suggestStamp(page, 1, invalid, size))
    }

    @Test fun savedPageWidgetCanUseOppositeCornerOrder() {
        val pdf = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(100f, 200f))
            page.rotation = 90
            val reversed = COSArray().apply {
                for (value in listOf(100L, 200L, 76L, 100L)) add(COSInteger.get(value))
            }
            val widget = COSDictionary().apply {
                setItem(COSName.TYPE, COSName.ANNOT)
                setItem(COSName.SUBTYPE, COSName.WIDGET)
                setItem(COSName.FT, COSName.SIG)
                setItem(COSName.RECT, reversed)
            }
            page.cosObject.setItem(COSName.ANNOTS, COSArray().apply { add(widget) })
            document.addPage(page)
            document.save(pdf)
        }
        PDDocument.load(pdf.toByteArray()).use { document ->
            val page = document.getPage(0)
            val result = suggestStamp(page, 1, blank, size) as StampSuggestion.Available
            assertEquals(NativePadesRect(76f, 0f, 100f, 100f), result.geometry.rect)
            val prior = NativePadesRect.from(page.annotations.single().rectangle)
            assertEquals(NativePadesRect(76f, 100f, 100f, 200f), prior)
        }
    }

    @Test fun inheritedRotationAndPartiallyClippedCropUseOnlyTheVisibleIntersection() {
        val parent = COSDictionary().apply {
            setItem(COSName.TYPE, COSName.PAGES)
            setItem(COSName.MEDIA_BOX, PDRectangle(50f, 50f, 100f, 200f))
            setItem(COSName.CROP_BOX, PDRectangle(0f, 80f, 130f, 200f))
            setInt(COSName.ROTATE, -90)
        }
        val page = PDPage(COSDictionary().apply { setItem(COSName.PARENT, parent) })
        val entirelyHidden = NativePadesRect(0f, 0f, 50f, 200f)
        val input = blank.copy(reserved = listOf(entirelyHidden))
        val result = suggestStamp(page, 1, input, size.copy(gap = 10)) as StampSuggestion.Available
        assertEquals(NativePadesRect(50f, 80f, 74f, 180f), result.geometry.rect)
        assertEquals(270, result.geometry.rotation)
    }

    @Test fun pageTreeCyclesAndMalformedMetadataNeverUseLibraryFallbacks() {
        val parent = COSDictionary().apply {
            setItem(COSName.TYPE, COSName.PAGES)
            setItem(COSName.PARENT, this)
        }
        val page = PDPage().apply { cosObject.setItem(COSName.PARENT, parent) }
        assertSame(StampSuggestion.InvalidInput, suggestStamp(page, 1, blank))
        for (media in listOf(PDRectangle(-1f, 0f, 14_401f, 800f), PDRectangle(14_401f, 1_000f))) {
            assertSame(StampSuggestion.InvalidInput, suggestStamp(PDPage(media), 1, blank))
        }
    }

    @Test fun negativeMediaOriginDoesNotInventAPositiveSignerFrame() {
        val page = PDPage(PDRectangle(-1f, 0f, 600f, 800f))
        val preview = suggestStamp(page, 1, blank) as StampSuggestion.PreviewOnly
        assertEquals(NativePadesRect(407f, 12f, 587f, 72f), preview.geometry.rect)
    }

    @Test fun skipsEveryUnstableColumnRatherThanReturningAnUnwritableWidget() {
        val page = PDPage(PDRectangle(7.231003f, 11.339683f, 716.0282f, 620.94366f)).apply { rotation = 270 }
        val actual = suggestStamp(page, 1, blank) as StampSuggestion.Available
        assertEquals(NativePadesVisiblePlacement(1, 387, 20, 567, 80), actual.placement)
        assertEquals(actual.geometry.rect, NativePadesRect.from(actual.geometry.rect.pdf()))
        // Every column further right, up to the margin at 440, changes /Rect on serialization.
        for (x in 388..440) {
            val unstable = NativePadesVisiblePlacement(1, x, 20, x + 180, 80)
            val rect = NativePadesGeometry.resolve(page, 0, unstable).rect
            assertTrue(rect != NativePadesRect.from(rect.pdf()))
        }
    }

    @Test fun nonIntegralOriginsRespectExactSignerFloatGeometryAndPdfSerialization() {
        val random = Random(15_309)
        repeat(2_048) { index ->
            val media = PDRectangle(
                random.nextFloat() * 100, random.nextFloat() * 100,
                500f + random.nextFloat() * 400, 500f + random.nextFloat() * 400,
            )
            val page = PDPage(media).apply { rotation = index % 4 * 90 }
            val actual = suggestStamp(page, 1, blank) as StampSuggestion.Available
            val rect = actual.geometry.rect
            assertEquals("sample $index", rect, NativePadesRect.from(rect.pdf()))
            assertTrue(rect.left.toDouble() - media.lowerLeftX >= 12)
            assertTrue(rect.bottom.toDouble() - media.lowerLeftY >= 12)
            assertTrue(media.upperRightX.toDouble() - rect.right >= 12)
            assertTrue(media.upperRightY.toDouble() - rect.top >= 12)
        }
    }
}
