package dev.junta.firmamobile.stampplacer

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNull
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class StampPageBoxesTest {
    private val blank = PageOccupancy(emptyList(), emptyList())
    private val size = StampSize(100, 24, margin = 0, gap = 0)

    @Test fun zeroAreaAnnotationsOfAnySubtypeLeaveTheOnlyFreeSlotAvailable() {
        val annotations = """
            /Annots [
                << /Type /Annot /Subtype /Line /Rect [10 5 10 12] /L [10 5 10 12] >>
                << /Type /Annot /Subtype /Popup /Rect [40 10 40 10] >>
                << /Type /Annot /Subtype /Widget /Rect [95 20 30 20] >>
                << /Type /Annot /Subtype /Link /Rect [200 24 100 0] >>
            ]
        """
        withPage("/MediaBox [0 0 200 24] $annotations") { page ->
            val result = suggestStamp(page, 1, blank, size) as StampSuggestion.Available
            assertEquals(NativePadesRect(0f, 0f, 100f, 24f), result.geometry.rect)
        }
    }

    @Test fun indirectNullCropInheritsAndIndirectNullAnnotsMeansNoAnnotations() {
        val entries = "/MediaBox [0 0 200 96] /CropBox 4 0 R /Annots 4 0 R"
        withPage(entries, parent = "/CropBox [31 13 131 37]") { page ->
            for (key in listOf(COSName.CROP_BOX, COSName.ANNOTS)) {
                val indirect = page.cosObject.getItem(key) as COSObject
                assertSame(COSNull.NULL, indirect.`object`)
            }
            val result = suggestStamp(page, 1, blank, size) as StampSuggestion.Available
            assertEquals(NativePadesRect(31f, 13f, 131f, 37f), result.geometry.rect)
        }
        withPage(entries) { page ->
            val result = suggestStamp(page, 1, blank, size) as StampSuggestion.Available
            assertEquals(NativePadesRect(100f, 0f, 200f, 24f), result.geometry.rect)
        }
    }

    @Test fun negativeAndInvertedBoxesRetainTheOriginalFrameAndClipToMedia() {
        withPage("/MediaBox [-20 100 -300 -100] /CropBox [-30 -130 -310 70]") { page ->
            val measured = requireNotNull(measurePage(page, blank))
            assertEquals(NativePadesRect(-300f, -100f, -20f, 100f), measured.media)
            assertEquals(NativePadesRect(-300f, -100f, -30f, 70f), measured.crop)
            val result = suggestStamp(page, 1, blank, size) as StampSuggestion.PreviewOnly
            assertEquals(NativePadesRect(-130f, -100f, -30f, -76f), result.geometry.rect)
        }
    }

    @Test fun nonCanonicalRawCropAloneDoesNotGrantAnUnusableSignerRequest() {
        for (crop in listOf("[112 32 12 8]", "[-20 8 112 32]")) {
            withPage("/MediaBox [0 0 200 100] /CropBox $crop") { page ->
                val result = suggestStamp(page, 1, blank, size) as StampSuggestion.PreviewOnly
                assertEquals(NativePadesRect(12f, 8f, 112f, 32f), result.geometry.rect)
            }
        }
    }

    @Test fun translatedPreviewsMatchTheRealSignerInEveryRotationWithoutMovingObstacles() {
        val random = Random(15_783)
        repeat(64) { index ->
            val x = random.nextInt(-800, 0)
            val y = random.nextInt(-800, 0)
            val turn = (index % 4) * 90
            val canonical = "/MediaBox [0 0 320 300] /CropBox [10 20 310 270] /Rotate $turn"
            val moved = "/MediaBox ${box(x, y, 320, 300)} /CropBox ${box(x + 10, y + 20, 300, 250)} /Rotate $turn"
            val obstacle = NativePadesRect(95f, 20f, 310f, 150f)
            val occupied = blank.copy(text = listOf(obstacle))
            withPage(canonical) { original ->
                val actual = suggestStamp(original, 1, occupied, size) as StampSuggestion.Available
                val expected = actual.geometry.rect.shift(x, y)
                val content = blank.copy(text = listOf(obstacle.shift(x, y)))
                withPage(moved) { page ->
                    val result = suggestStamp(page, 1, content, size) as StampSuggestion.PreviewOnly
                    assertEquals("case $index", actual.geometry.copy(rect = expected), result.geometry)
                    val full = content.copy(reserved = listOf(obstacle.copy(top = 270f, left = 10f).shift(x, y)))
                    assertSame(StampSuggestion.NoRoom, suggestStamp(page, 1, full, size))
                }
            }
        }
    }

    @Test fun nullInsideAnArrayOrMalformedOrExcessiveCoordinatesAreNotAnEmptyRectangle() {
        val entries = listOf(
            "/Annots [4 0 R]",
            "/Annots [<< /Subtype /Popup /Rect [1 2 1 4 0 R] >>]",
            "/Annots [<< /Subtype /Line /Rect [5 5 5] >>]",
            "/Annots [<< /Subtype /Widget /Rect [-14401 0 -14401 0] >>]",
            "/CropBox [4 4 4 5]",
            "/CropBox [200 200 400 400]",
        )
        for (entry in entries) {
            withPage("/MediaBox [0 0 200 100] $entry") { page ->
                assertSame(entry, StampSuggestion.InvalidInput, suggestStamp(page, 1, blank, size))
            }
        }
    }

    private fun box(x: Int, y: Int, width: Int, height: Int) = "[$x $y ${x + width} ${y + height}]"

    private fun NativePadesRect.shift(x: Int, y: Int) = NativePadesRect(left + x, bottom + y, right + x, top + y)

    // Keep explicit indirect nulls and raw corner order: a PDF writer could canonicalize either.
    private fun withPage(entries: String, parent: String = "", check: (PDPage) -> Unit) {
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 $parent >>",
            "<< /Type /Page /Parent 2 0 R $entries >>",
            "null",
        )
        val pdf = buildString {
            append("%PDF-1.7\n")
            val offsets = objects.mapIndexed { index, value ->
                val offset = length
                append("${index + 1} 0 obj\n$value\nendobj\n")
                offset
            }
            val xref = length
            append("xref\n0 5\n0000000000 65535 f \n")
            offsets.forEach { append("${it.toString().padStart(10, '0')} 00000 n \n") }
            append("trailer\n<< /Size 5 /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        }
        PDDocument.load(pdf.toByteArray(Charsets.US_ASCII)).use { check(it.getPage(0)) }
    }
}
