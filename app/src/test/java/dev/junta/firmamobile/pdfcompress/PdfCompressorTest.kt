package dev.junta.firmamobile.pdfcompress

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.junta.firmamobile.pdfcompress.PdfCompression.Rejected
import dev.junta.firmamobile.verification.OfflinePadesVerifierTest
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
class PdfCompressorTest {
    private val small = PdfUploadLimit.MB_2

    @Before fun initialize() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun portalLimitsAreDecimalAndStrict() {
        val random = Random(1616)
        val limits = listOf(2_000_000, 5_000_000, 10_000_000)
        PdfUploadLimit.entries.forEachIndexed { index, limit ->
            val max = limits[index]
            listOf(Int.MIN_VALUE, -1, 0, 1, max - 1, max, max + 1, Int.MAX_VALUE).forEach {
                assertEquals(it > 0 && it < max, limit.fits(it))
            }
            repeat(1_024) {
                val bytes = random.nextInt(-max, max + max)
                assertEquals(bytes > 0 && bytes < max, limit.fits(bytes))
            }
        }
    }

    @Test fun realSignatureEvenIfSmallAndLaterHiddenIsNeverRewritten() = runBlocking {
        val signed = OfflinePadesVerifierTest.signedPdf()
        val hidden = OfflinePadesVerifierTest.appendRevision(
            signed, listOf(1 to "<< /Type /Catalog /Pages 2 0 R >>"), "", 6,
        )
        for (source in listOf(signed, hidden)) {
            val original = source.clone()
            assertEquals(Rejected.SIGNATURE, PdfCompressor.compress(source, small))
            assertArrayEquals(original, source)
        }
    }

    @Test fun unrelatedSignatureEvidenceBlocksEvenWithoutAFormField() = runBlocking {
        val markers = listOf(
            COSDictionary().apply { setName(COSName.TYPE, "Sig") },
            COSDictionary().apply { setName(COSName.TYPE, "DocTimeStamp") },
            COSDictionary().apply { setName(COSName.FT, "Sig") },
            COSDictionary().apply { setInt(COSName.BYTERANGE, 1) },
        )
        for (marker in markers) {
            val pdf = simplePage { it.documentCatalog.cosObject.setItem("Proof", marker) }
            assertEquals(Rejected.SIGNATURE, PdfCompressor.compress(pdf, small))
        }
    }

    @Test fun rejectsTruncationFormsAndUncertainTrailingRevisions() = runBlocking {
        val valid = simplePage()
        val form = simplePage { it.documentCatalog.cosObject.setItem(COSName.ACRO_FORM, COSDictionary()) }
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(valid, small))
        for (input in listOf(valid.copyOf(valid.size - 9), form, valid + "other".toByteArray(), valid + valid)) {
            assertEquals(Rejected.UNSUPPORTED, PdfCompressor.compress(input, small))
        }
    }

    @Test fun compressesTwoNoisyScansWithoutFlatteningTextOrChangingVisibleBounds() = runBlocking {
        val input = scannedPages()
        val original = input.clone()
        assertTrue(input.size > 10_000_000)
        for (limit in listOf(PdfUploadLimit.MB_5, PdfUploadLimit.MB_10)) {
            val candidate = PdfCompressor.compress(input, limit)
            assertTrue(candidate is PdfCompression.Copy && limit.fits(candidate.bytes.size))
        }
        val result = PdfCompressor.compress(input, small)
        assertTrue(result.toString(), result is PdfCompression.Copy)
        val copy = result as PdfCompression.Copy
        assertTrue(copy.bytes.size in 1 until 2_000_000)
        assertArrayEquals(original, input)
        PDDocument.load(copy.bytes).use { document ->
            assertEquals(2, document.numberOfPages)
            val text = PDFTextStripper().getText(document)
            val previous = PDDocument.load(input).use { PDFTextStripper().getText(it) }
            assertEquals(previous, text)
            // Extractors can insert line breaks in rotated labels; compare the exact source above.
            assertEquals("PageAPageB", text.filterNot(Char::isWhitespace))
            assertTrue(copy.targetDpi in 96 until 180)
            assertTrue(copy.jpegQuality in 60 until 86)
            val renderer = PDFRenderer(document)
            repeat(2) { i ->
                val page = document.getPage(i)
                assertEquals(90 * i, page.rotation)
                assertEquals(720f, page.mediaBox.width)
                assertEquals(540f, page.mediaBox.height)
                assertEquals(4f, page.cropBox.lowerLeftX)
                val view = renderer.renderImage(i, 1f)
                try {
                    val center = view.getPixel(view.width / 2, view.height / 2)
                    if (i == 0) assertTrue(Color.red(center) > 230 && Color.blue(center) < 25)
                    else assertTrue(Color.blue(center) > 230 && Color.red(center) < 25)
                } finally {
                    view.recycle()
                }
            }
        }
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(copy.bytes, small))
    }

    @Test fun escapedSignatureNamesAndBlankFieldsDoNotSlipThrough() = runBlocking {
        val random = Random(1631)
        for (name in listOf("Sig", "ByteRange", "DocTimeStamp", "SigFlags", "DocMDP")) {
            repeat(64) {
                val encoded = name.map { c ->
                    if (random.nextBoolean()) "#" + c.code.toString(16) else c
                }.joinToString("")
                val input = "%PDF-1.5\n<< /Type /$encoded >>\n%%EOF".toByteArray()
                assertEquals(Rejected.SIGNATURE, PdfCompressor.compress(input, small))
            }
        }
    }

    @Test fun failureCannotDeliverAPartialPrefixAfterReachingAnyPortalCeiling() {
        val random = Random(16184)
        for (limit in PdfUploadLimit.entries) {
            val buffer = UploadBuffer(limit)
            val chunk = ByteArray(64 * 1_024)
            try {
                repeat(3) {
                    var remaining = limit.exclusiveBytes - 1
                    while (remaining > 0) {
                        val n = minOf(random.nextInt(1, chunk.size), remaining)
                        buffer.write(chunk, 0, n)
                        remaining -= n
                    }
                    assertTrue(buffer.fits())
                    buffer.write(0)
                    buffer.write(chunk)
                    assertEquals(limit.exclusiveBytes, buffer.size)
                    assertTrue(!buffer.fits())
                    assertEquals(null, buffer.verify(ScanReceipt(emptyList(), emptyList())) {})
                    buffer.restart()
                    assertTrue(!buffer.fits())
                }
            } finally {
                buffer.wipe()
            }
        }
    }

    @Test fun exactEnvelopeBudgetWithoutAnyShrinkingOpportunityFailsClosed() = runBlocking {
        val n = 2_000_000
        val size = commentPdf(n).size
        val exact = commentPdf(n - (size - n))
        assertEquals(n, exact.size)
        val original = exact.clone()
        assertEquals(Rejected.BUDGET, PdfCompressor.compress(exact, small))
        assertArrayEquals(original, exact)
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(exact, PdfUploadLimit.MB_5))
    }

    @Test fun recompressesJpegOnceAcrossSharedPagesWithoutUpscalingOrOverwriting() = runBlocking {
        val input = cameraPdf()
        assertTrue(input.size > 2_000_000)
        val original = input.clone()
        val candidate = PdfCompressor.compress(input, small)
        assertTrue(candidate.toString(), candidate is PdfCompression.Copy)
        val copy = candidate as PdfCompression.Copy
        assertTrue(copy.bytes.size in 1 until 2_000_000)
        PDDocument.load(copy.bytes).use { document ->
            assertEquals(2, document.numberOfPages)
            val images = List(2) { index ->
                val resources = document.getPage(index).resources
                resources.getXObject(resources.xObjectNames.single()) as PDImageXObject
            }
            assertTrue(images[0].cosObject === images[1].cosObject)
            // The larger page is 10 inches across and drives the downsampling of this shared scan.
            assertEquals(copy.targetDpi * 10, images.first().width)
            assertEquals(copy.targetDpi * 5, images.first().height)
            assertTrue(images.first().width <= 2_200)
        }
        assertArrayEquals(original, input)
    }

    @Test fun inconsistentImageHeadersOrTruncatedJpegsAreRejected() = runBlocking {
        for (alteration in listOf("width", "eoi", "decode")) {
            val input = cameraPdf(alteration)
            val before = input.clone()
            assertEquals(alteration, Rejected.UNSUPPORTED, PdfCompressor.compress(input, small))
            assertArrayEquals(before, input)
        }
    }

    @Test fun cancellationIsNotAnUploadOutcomeAndDoesNotConsumeTheNextRequest() = runBlocking {
        var received: PdfCompression? = null
        val input = commentPdf(2_000_000)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { received = PdfCompressor.compress(input, small) }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(null, received)
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(simplePage(), small))
    }

    private fun commentPdf(length: Int): ByteArray = simplePage { doc ->
        val stream = PDStream(doc)
        stream.createOutputStream().use {
            it.write('%'.code)
            it.write(ByteArray(length) { 'x'.code.toByte() })
            it.write('\n'.code)
        }
        doc.getPage(0).setContents(stream)
    }

    private fun simplePage(setup: (PDDocument) -> Unit = {}): ByteArray = PDDocument().use { doc ->
        doc.addPage(PDPage())
        setup(doc)
        ByteArrayOutputStream().also(doc::save).toByteArray()
    }
}

internal fun scannedPages(): ByteArray = PDDocument().use { doc ->
    val random = Random(160012)
    for (i in 0..1) {
        val box = PDRectangle(720f, 540f)
        val page = PDPage(box).apply {
            rotation = 90 * i
            cropBox = PDRectangle(4f, 2f, 712f, 536f)
        }
        doc.addPage(page)
        val scan = PDImageXObject(doc).apply {
            width = 1_600
            height = 1_200
            bitsPerComponent = 8
            colorSpace = PDDeviceRGB.INSTANCE
        }
        scan.cosObject.createOutputStream(COSName.FLATE_DECODE).use { pixels ->
            val rgb = ByteArray(scan.width * 3)
            repeat(scan.height) { y ->
                random.nextBytes(rgb)
                if (y in 450..750) for (x in 650..950) {
                    rgb[x * 3] = if (i == 0) -1 else 0
                    rgb[x * 3 + 1] = 0
                    rgb[x * 3 + 2] = if (i == 0) 0 else -1
                }
                pixels.write(rgb)
            }
        }
        PDPageContentStream(doc, page).use {
            it.drawImage(scan, 0f, 0f, box.width, box.height)
            it.beginText()
            it.setFont(PDType1Font.HELVETICA, 16f)
            it.newLineAtOffset(12f, 12f)
            it.showText(if (i == 0) "Page A" else "Page B")
            it.endText()
        }
    }
    ByteArrayOutputStream().also(doc::save).toByteArray()
}

internal fun cameraPdf(alteration: String = ""): ByteArray = PDDocument().use { doc ->
    val w = 2_200
    val h = 1_100
    val image = PDImageXObject(doc).apply {
        width = if (alteration == "width") w - 1 else w
        height = h
        bitsPerComponent = 8
        colorSpace = PDDeviceRGB.INSTANCE
    }
    val random = Random(160040)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    try {
        val row = IntArray(w)
        repeat(h) { y ->
            for (x in row.indices) row[x] = random.nextInt() or Color.BLACK
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
        image.cosObject.setItem(COSName.FILTER, COSName.DCT_DECODE)
        if (alteration == "decode") image.cosObject.setItem(COSName.DECODE_PARMS, COSDictionary())
        val stream = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 99, stream))
        image.cosObject.createRawOutputStream().use {
            val bytes = stream.toByteArray()
            if (alteration == "eoi") bytes[bytes.lastIndex] = 0
            it.write(bytes)
        }
    } finally {
        bitmap.recycle()
    }
    for (size in listOf(360f, 720f)) {
        val page = PDPage(PDRectangle(size, size / 2))
        doc.addPage(page)
        PDPageContentStream(doc, page).use { it.drawImage(image, 0f, 0f, size, size / 2) }
    }
    ByteArrayOutputStream().also(doc::save).toByteArray()
}
