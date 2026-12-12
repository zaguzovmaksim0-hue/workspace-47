package dev.junta.firmamobile.safeshare

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafeShareCopyTest {
    private val date = LocalDate.of(2026, 12, 12)
    private val recipient = "ENTIDAD SINTÉTICA"
    private val topLeft = SafeShareRegion(0.0, 0.0, 0.20, 0.20)

    @Before fun initPdfBox() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun selectedPagesAreFlattenedInOrderAndRotatedMasksDestroyRatherThanCover() = runBlocking {
        val source = samplePdf()
        val original = source.clone()
        PDDocument.load(source).use {
            assertTrue(PDFTextStripper().getText(it).contains("ORIGINAL"))
            assertTrue(it.documentCatalog.names.embeddedFiles.names.isNotEmpty())
        }
        val request = SafeShareRequest(
            recipient, date,
            listOf(
                SafeSharePage(2, listOf(SafeShareRegion(0.8, 0.0, 1.0, 0.2))),
                SafeSharePage(0, listOf(topLeft)),
            ),
        )
        val result = checkNotNull(SafeShare.protect(source, request))
        assertArrayEquals(original, source)
        val serialized = result.toString(Charsets.ISO_8859_1)
        listOf("ORIGINAL", "SYNTHETIC_SECRET", "ENTIDAD", "2026-12-12").forEach {
            assertFalse(serialized.contains(it))
        }
        PDDocument.load(result).use { doc ->
            assertEquals(2, doc.numberOfPages)
            assertTrue(PDFTextStripper().getText(doc).isBlank())
            assertTrue(doc.signatureDictionaries.isEmpty())
            assertNull(doc.documentCatalog.acroForm)
            assertNull(doc.documentCatalog.names)
            assertNull(doc.documentCatalog.metadata)
            assertNull(doc.documentCatalog.openAction)
            assertNull(doc.document.trailer.getDictionaryObject(COSName.INFO))
            for (index in 0..1) {
                val page = doc.getPage(index)
                assertEquals(0, page.rotation)
                assertTrue(page.annotations.isEmpty())
                assertFalse(page.resources.fontNames.any())
                val operators = PDFStreamParser(page).run { parse(); tokens.filterIsInstance<Operator>().map { it.name } }
                assertEquals(listOf("q", "cm", "Do", "Q"), operators)
                val image = onlyImage(page)
                assertNull(image.mask)
                assertNull(image.softMask)
                assertNull(image.metadata)
                assertEquals(index == 0, image.width > image.height)
                // Read the actual lossless RGB stream, not just the page appearance.
                val rgb = image.createInputStream().use { it.readBytes() }
                assertEquals(3 * image.width * image.height, rgb.size)
                assertAllBlack(image, rgb, if (index == 0) 0.8 else 0.0)
                val blueX = if (index == 0) image.width / 10 else image.width * 9 / 10
                assertEquals(Color.BLUE, rgbAt(rgb, image.width, blueX, image.height * 9 / 10))
                val display = PDFRenderer(doc).renderImage(index, 1f)
                try {
                    assertDiagonalMark(display)
                } finally {
                    display.recycle()
                }
            }
        }
    }

    @Test fun transparentPngBecomesOpaqueAndGrayscaleOnlyWhenRequested() = runBlocking {
        val source = sampleImage(Bitmap.CompressFormat.PNG)
        val original = source.clone()
        val page = SafeSharePage(0, emptyList())
        for (gray in listOf(false, true)) {
            val result = checkNotNull(SafeShare.protect(source, SafeShareRequest(recipient, date, listOf(page), gray)))
            PDDocument.load(result).use { pdf ->
                val image = onlyImage(pdf.getPage(0))
                assertNull(image.softMask)
                val display = PDFRenderer(pdf).renderImage(0)
                try {
                    val rgb = image.createInputStream().use { it.readBytes() }
                    val color = rgbAt(rgb, image.width, image.width / 10, image.height / 10)
                    if (gray) {
                        assertEquals(Color.red(color), Color.green(color))
                        assertEquals(Color.red(color), Color.blue(color))
                        assertTrue(Color.red(color) in 1..254)
                    } else {
                        assertEquals(Color.RED, color)
                    }
                    assertEquals(Color.WHITE, display.getPixel(display.width - 2, display.height - 2))
                    assertDiagonalMark(display)
                } finally {
                    display.recycle()
                }
            }
        }
        assertArrayEquals(original, source)
    }

    @Test fun exifRotationIsAppliedBeforeMaskingAndNoJpegOrExifSurvives() = runBlocking {
        val original = sampleImage(Bitmap.CompressFormat.JPEG)
        val source = orientedJpeg(original, 6)
        val copied = source.clone()
        val page = SafeSharePage(0, listOf(SafeShareRegion(0.8, 0.0, 1.0, 0.2)))
        val result = checkNotNull(SafeShare.protect(source, SafeShareRequest(recipient, date, listOf(page))))
        assertArrayEquals(copied, source)
        assertFalse(result.toString(Charsets.ISO_8859_1).contains("Exif"))
        PDDocument.load(result).use { doc ->
            val image = onlyImage(doc.getPage(0))
            assertTrue(image.height > image.width)
            assertEquals(COSName.FLATE_DECODE, image.cosObject.getDictionaryObject(COSName.FILTER))
            assertAllBlack(image, image.createInputStream().use { it.readBytes() }, 0.8)
        }
    }

    @Test fun invalidSelectionsAndOverBudgetSourcesNeverReturnAPartialDocument() = runBlocking {
        val valid = SafeShareRequest(recipient, date, listOf(SafeSharePage(0, emptyList())))
        val unselected = SafeShareRequest(recipient, date, listOf(SafeSharePage(0, emptyList()), SafeSharePage(4, emptyList())))
        assertNull(SafeShare.protect(samplePdf(), unselected))
        assertNull(SafeShare.protect(sampleImage(Bitmap.CompressFormat.PNG), unselected))
        for (invalid in listOf(ByteArray(0), "bad".toByteArray(), "%PDF-?!".toByteArray(), ByteArray(8 * 1024 * 1024 + 1))) {
            assertNull(SafeShare.protect(invalid, valid))
        }
        val excess = PDDocument().use { doc ->
            repeat(49) { doc.addPage(PDPage()) }
            ByteArrayOutputStream().also(doc::save).toByteArray()
        }
        assertNull(SafeShare.protect(excess, valid))
    }

    // Check PDF DeviceRGB channels directly, independent of the host's native Skia byte order.
    private fun rgbAt(rgb: ByteArray, width: Int, x: Int, y: Int): Int {
        val p = (y * width + x) * 3
        return Color.rgb(rgb[p].toInt() and 255, rgb[p + 1].toInt() and 255, rgb[p + 2].toInt() and 255)
    }

    private fun assertAllBlack(image: PDImageXObject, rgb: ByteArray, start: Double) {
        val offset = (start * image.width).toInt()
        for (y in 0 until image.height / 5) {
            val first = (y * image.width + offset) * 3
            val end = first + (image.width / 5) * 3
            assertTrue((first until end).all { rgb[it] == 0.toByte() })
        }
    }

    private fun onlyImage(page: PDPage): PDImageXObject =
        page.resources.getXObject(page.resources.xObjectNames.single()) as PDImageXObject

    private fun assertDiagonalMark(display: Bitmap) {
        // All synthetic backgrounds are white through the central strip. The watermark must
        // cross both sides, rise to the right and contain real, contrasted ink on each side.
        val left = mutableListOf<Int>()
        val right = mutableListOf<Int>()
        for (y in display.height / 5 until display.height * 4 / 5 step 2) {
            for (x in display.width / 5 until display.width * 4 / 5 step 2) {
                if (Color.red(display.getPixel(x, y)) < 210) {
                    if (x < display.width * 2 / 5) left += y
                    if (x > display.width * 3 / 5) right += y
                }
            }
        }
        assertTrue(left.size > 12 && right.size > 12)
        assertTrue(left.average() - right.average() > display.height * 0.06)
    }

    private fun samplePdf(): ByteArray = PDDocument().use { doc ->
        val sentinel = "SYNTHETIC_SECRET"
        doc.documentInformation.author = sentinel
        val catalog = doc.documentCatalog
        catalog.metadata = PDMetadata(doc).apply { importXMPMetadata(sentinel.toByteArray()) }
        val attachment = PDComplexFileSpecification().apply {
            file = "demo.txt"
            embeddedFile = PDEmbeddedFile(doc, sentinel.byteInputStream())
        }
        catalog.names = PDDocumentNameDictionary(catalog).apply {
            embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { names = mapOf("demo" to attachment) }
        }
        for (degrees in listOf(90, 0, 180)) {
            val page = PDPage(PDRectangle(600f, 400f)).also { it.rotation = degrees }
            doc.addPage(page)
            PDPageContentStream(doc, page).use { c ->
                c.setNonStrokingColor(1f, 0f, 0f)
                c.addRect(0f, 0f, 120f, 80f)
                c.fill()
                c.setNonStrokingColor(0f, 0f, 1f)
                c.addRect(480f, 320f, 120f, 80f)
                c.fill()
                c.beginText()
                c.setFont(PDType1Font.HELVETICA, 10f)
                c.newLineAtOffset(5f, 20f)
                c.showText("ORIGINAL")
                c.endText()
            }
            page.annotations.add(PDAnnotationText().apply {
                isHidden = true
                rectangle = PDRectangle(2f, 2f, 4f, 4f)
                contents = sentinel
            })
        }
        ByteArrayOutputStream().also(doc::save).toByteArray()
    }

    private fun sampleImage(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(if (format == Bitmap.CompressFormat.PNG) Color.TRANSPARENT else Color.WHITE)
            bitmap.setPixels(IntArray(120 * 80) { Color.RED }, 0, 120, 0, 0, 120, 80)
            return ByteArrayOutputStream().also { check(bitmap.compress(format, 100, it)) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun orientedJpeg(jpeg: ByteArray, orientation: Int): ByteArray {
        val exif = byteArrayOf(
            -1, -31, 0, 34, 69, 120, 105, 102, 0, 0, 73, 73, 42, 0, 8, 0, 0, 0, 1, 0,
            18, 1, 3, 0, 1, 0, 0, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0, 0,
        )
        return jpeg.copyOfRange(0, 2) + exif + jpeg.copyOfRange(2, jpeg.size)
    }
}
