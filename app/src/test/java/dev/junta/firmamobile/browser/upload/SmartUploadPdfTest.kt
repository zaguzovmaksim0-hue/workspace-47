package dev.junta.firmamobile.browser.upload

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SmartUploadPdfTest {
    @get:Rule val temp = TemporaryFolder()

    @Before fun init() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun budgetsAreStrictDecimalBytesAndNeverAcceptEmptyOutput() {
        assertEquals(listOf(2_000_000L, 5_000_000L, 10_000_000L), UploadLimit.entries.map { it.bytes })
        for (limit in UploadLimit.entries) {
            assertFalse(limit.fits(0))
            assertTrue(limit.fits(limit.bytes - 1))
            assertFalse(limit.fits(limit.bytes))
            assertFalse(limit.fits(limit.bytes + 1))
        }
    }

    @Test fun everyExifOrientationKeepsTheCorrectCornersAndDiscardsMetadata() {
        val expected = listOf("RGBY", "GRYB", "YBGR", "BYRG", "RBGY", "BRYG", "YGBR", "GYRB")
        expected.forEachIndexed { index, corners ->
            val source = photo(index + 1)
            val before = source.readBytes()
            val page = source.inputStream().use { importUploadPhoto(it, temp.root) }
            val preview = page.preview
            assertEquals(index < 4, preview.width > preview.height)
            assertEquals("orientation ${index + 1}", corners, corners(preview))
            assertFalse(page.jpeg.readBytes().toString(Charsets.ISO_8859_1).contains("synthetic-private-note"))
            assertTrue(before.contentEquals(source.readBytes()))
        }
    }

    @Test fun eachBudgetKeepsPageOrderAndOrientationWithoutCroppingOrUpscaling() {
        val pages = listOf(6, 3, 1).map { orientation ->
            photo(orientation).inputStream().use { importUploadPhoto(it, temp.root) }
        }
        for (limit in UploadLimit.entries) {
            val output = renderUploadPdf(pages, limit, temp.root)
            assertTrue(limit.fits(output.length()))
            PDDocument.load(output).use { pdf ->
                assertEquals(pages.size, pdf.numberOfPages)
                val images = pdf.pages.map { page ->
                    val resources = page.resources
                    resources.getXObject(resources.xObjectNames.single()) as PDImageXObject
                }
                assertEquals(listOf(480, 720, 720), images.map { it.width })
                assertEquals(listOf(720, 480, 480), images.map { it.height })
                assertEquals(listOf("BRYG", "YBGR", "RGBY"), images.map { corners(it.image) })
            }
        }
    }

    @Test fun rejectsUnusableSourcesAndReleasesScratchDataEvenWhenAProviderFails() {
        val failures = listOf(
            byteArrayOf(1, 2, 3) to UploadProblem.Unreadable,
            photo(1, 96, 64).readBytes() to UploadProblem.TooSmall,
        )
        val scratch = temp.newFolder()
        for ((bytes, expected) in failures) {
            val failure = assertThrows(UploadFailure::class.java) {
                importUploadPhoto(ByteArrayInputStream(bytes), scratch)
            }
            assertEquals(expected, failure.problem)
            assertTrue(scratch.listFiles().orEmpty().isEmpty())
        }
        assertThrows(IOException::class.java) {
            importUploadPhoto(object : java.io.InputStream() {
                override fun read(): Int = throw IOException("synthetic interrupted read")
            }, scratch)
        }
        assertTrue(scratch.listFiles().orEmpty().isEmpty())
    }

    @Test fun largeCameraFramesUsePowerOfTwoSubsamplingBeforeAllocatingPixels() {
        val random = Random(88219)
        repeat(2048) {
            val w = random.nextInt(480, 9500)
            val h = random.nextInt(640, 9500)
            val sample = uploadSampleSize(w, h)
            assertEquals(1, Integer.bitCount(sample))
            assertTrue(((w + sample - 1L) / sample) * ((h + sample - 1L) / sample) <= 5_000_000L)
        }
    }

    @Test fun aMissingOrTruncatedPageCannotBecomeABlankAttachment() {
        val original = photo(1)
        val first = original.inputStream().use { importUploadPhoto(it, temp.root) }
        val output = temp.newFolder()
        for (retained in listOf(0, 40)) {
            val second = original.inputStream().use { importUploadPhoto(it, temp.root) }
            second.jpeg.writeBytes(second.jpeg.readBytes().copyOf(retained))
            val failure = assertThrows(UploadFailure::class.java) {
                renderUploadPdf(listOf(first, second), UploadLimit.Small, output)
            }
            assertEquals(UploadProblem.Unreadable, failure.problem)
            assertTrue(output.listFiles().orEmpty().isEmpty())
            assertTrue(first.jpeg.length() > 0)
        }
    }

    @Test fun denseTwelvePageScanFailsAtomicallyAndCanBeRetriedAtAHigherBudget() {
        val seed = Random(75261)
        val pixels = IntArray(1120 * 1120) { seed.nextInt() or Color.BLACK }
        val input = Bitmap.createBitmap(pixels, 1120, 1120, Bitmap.Config.ARGB_8888)
        val original = temp.newFile()
        original.outputStream().use { check(input.compress(Bitmap.CompressFormat.JPEG, 96, it)) }
        input.recycle()
        val page = original.inputStream().use { importUploadPhoto(it, temp.root) }
        val pages = List(UPLOAD_PAGE_LIMIT) { page }
        val output = temp.newFolder()
        val failure = assertThrows(UploadFailure::class.java) {
            renderUploadPdf(pages, UploadLimit.Small, output)
        }
        assertEquals(UploadProblem.SizeLimit, failure.problem)
        assertTrue(output.listFiles().orEmpty().isEmpty())
        assertTrue(page.jpeg.exists())
        val recovered = renderUploadPdf(pages, UploadLimit.Large, output)
        assertTrue(UploadLimit.Large.fits(recovered.length()))
        PDDocument.load(recovered).use { assertEquals(UPLOAD_PAGE_LIMIT, it.numberOfPages) }
        assertEquals(listOf(recovered), output.listFiles().orEmpty().toList())
    }

    @Test fun aPhoneSizedJpegIsSubsampledBeforeBuildingASmallBudgetPdf() {
        val original = temp.newFile()
        val bitmap = Bitmap.createBitmap(3000, 2400, Bitmap.Config.ARGB_8888)
        val row = IntArray(bitmap.width)
        val seed = Random(9519)
        repeat(bitmap.height) { y ->
            for (x in row.indices) row[x] = seed.nextInt() or Color.BLACK
            bitmap.setPixels(row, 0, row.size, 0, y, row.size, 1)
        }
        original.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
        bitmap.recycle()
        val originalSize = original.length()
        assertTrue("expected a phone-sized JPEG, got $originalSize", originalSize in 4_000_000L..8_000_000L)
        val page = original.inputStream().use { importUploadPhoto(it, temp.root) }
        assertEquals(1500, page.width)
        assertEquals(1200, page.height)
        val pdf = renderUploadPdf(listOf(page), UploadLimit.Small, temp.root)
        assertTrue(UploadLimit.Small.fits(pdf.length()))
        assertEquals(originalSize, original.length())
        PDDocument.load(pdf).use { assertEquals(1, it.numberOfPages) }
    }

    @Test fun aSyntheticHeicIsAcceptedOnlyWhenThePlatformCanDecodeIt() {
        // One 640x480 solid green HEVC frame in a HEIF container. No names, EXIF or real photos.
        val bytes = java.util.Base64.getDecoder().decode(
            "AAAAGGZ0eXBoZWljAAAAAG1pZjFoZWljAAABQG1ldGEAAAAAAAAAIWhkbHIAAAAAAAAAAHBpY3QAAAAAAAAAAAAAAAAAAAAADnBp" +
            "dG0AAAAAAAEAAAAeaWxvYwAAAABEAAABAAEAAAABAAABYAAAAFwAAAAnaWluZgAAAAAAAQAAABlpbmZlAgAAAAABAABodmMxcGFn" +
            "ZQAAAADAaXBycAAAAKJpcGNvAAAAdmh2Y0MBAWAAAACQAAAAAABa8AD8/fj4AAAPA6AAAQAYQAEMAf//AWAAAAMAkAAAAwAAAwBa" +
            "lZQJoQABACpCAQEBYAAAAwCQAAADAAADAFqgBQIB4WWVlSkwvAWgIAAAAwAgAAADAyGiAAEABkQBwHPAiQAAABRpc3BlAAAAAAAA" +
            "AoAAAAHgAAAAEHBpeGkAAAAAAwgICAAAABZpcG1hAAAAAAAAAAEAAQOBAgMAAABkbWRhdAAAAFgoAax2JCv/ggn4aZ8Zad/ymfE0" +
            "AAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAADAAtY",
        )
        val decoder = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (decoder == null) {
            val failure = assertThrows(UploadFailure::class.java) {
                importUploadPhoto(ByteArrayInputStream(bytes), temp.root)
            }
            assertEquals(UploadProblem.Unreadable, failure.problem)
            assertTrue(temp.root.listFiles().orEmpty().isEmpty())
        } else {
            decoder.recycle()
            val page = importUploadPhoto(ByteArrayInputStream(bytes), temp.root)
            assertEquals(640, page.width)
            assertEquals(480, page.height)
            assertTrue(Color.green(page.preview.getPixel(20, 20)) > 100)
            val pdf = renderUploadPdf(listOf(page), UploadLimit.Small, temp.root)
            assertTrue(UploadLimit.Small.fits(pdf.length()))
        }
    }

    @Test fun transparentPngEdgesBecomeWhitePaperNotBlackBoxes() {
        val source = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        val data = java.io.ByteArrayOutputStream()
        Canvas(source).drawRect(180f, 100f, 460f, 380f, Paint().apply { color = Color.BLACK })
        check(source.compress(Bitmap.CompressFormat.PNG, 100, data))
        source.recycle()
        val page = importUploadPhoto(ByteArrayInputStream(data.toByteArray()), temp.root)
        assertTrue(Color.red(page.preview.getPixel(5, 5)) > 240)
        assertTrue(Color.red(page.preview.getPixel(page.preview.width / 2, page.preview.height / 2)) < 10)
    }

    private fun photo(orientation: Int, width: Int = 720, height: Int = 480): File {
        val source = temp.newFile()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).forEachIndexed { i, color ->
            val x = (i % 2) * width / 2f
            val y = (i / 2) * height / 2f
            canvas.drawRect(x, y, x + width / 2f, y + height / 2f, Paint().apply { this.color = color })
        }
        source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
        bitmap.recycle()
        ExifInterface(source.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "synthetic-private-note")
            saveAttributes()
        }
        return source
    }

    private fun corners(image: Bitmap): String = (0..3).joinToString("") {
        val pixel = image.getPixel((1 + 2 * (it % 2)) * image.width / 4, (1 + 2 * (it / 2)) * image.height / 4)
        when {
            Color.red(pixel) > 180 && Color.green(pixel) > 180 -> "Y"
            Color.red(pixel) > 180 -> "R"
            Color.green(pixel) > 180 -> "G"
            Color.blue(pixel) > 180 -> "B"
            else -> "?"
        }
    }
}
