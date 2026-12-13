package dev.junta.firmamobile.pdfcompress

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.Color
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import dev.junta.firmamobile.pdfcompress.PdfCompression.Rejected
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ModernScanTest {
    private val small = PdfUploadLimit.MB_2

    @Before fun loadPdfBox() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun readsStrictXrefStreamsWithOrWithoutCompressedObjects() = runBlocking {
        for (packed in listOf(true, false)) {
            val input = modernPdf(packPage = packed)
            PDDocument.load(input).use {
                assertTrue(it.document.isXRefStream)
                assertEquals(packed, it.document.xrefTable.values.any { offset -> offset < 0 })
                assertEquals(1, it.numberOfPages)
            }
            assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(input, small))
        }
    }

    @Test fun respectsPredictedXrefRowsAndDoesNotTrustStaleRevisions() = runBlocking {
        val modern = modernPdf(predictIndex = true)
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(modern, small))
        assertEquals(Rejected.UNSUPPORTED, PdfCompressor.compress(modern + modern, small))
    }

    @Test fun noOpFlateDefaultsAreValidEvenForRgbButInvalidRowsCannotBeRewritten() = runBlocking {
        val normal = flateScan(3, 1, columns = 1, colors = 1)
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(normal, small))
        val malformed = encodedScan(1, byteArrayOf(8).deflated()) {
            setItem(COSName.FILTER, COSName.FLATE_DECODE)
            setItem(COSName.DECODE_PARMS, COSDictionary().apply {
                setInt(COSName.PREDICTOR, 15)
                setInt(COSName.COLUMNS, 80)
            })
        }
        readStrictPdf(malformed) { doc ->
            val scan = doc.scanPlan().scans.single()
            val buffer = UploadBuffer(small)
            val failure = runCatching { scan.transcode(ScanProfile(96, 65), buffer) {} }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals(0, buffer.size)
        }
    }

    @Test fun rewritesLargeModernGrayScanAsAnActualReadableJpegCopy() = runBlocking {
        val input = modernPdf(large = true)
        assertTrue(input.size > small.exclusiveBytes)
        val before = input.clone()
        val result = PdfCompressor.compress(input, small)
        assertArrayEquals(before, input)
        assertTrue(result.toString(), result is PdfCompression.Copy)
        val copy = (result as PdfCompression.Copy).bytes
        assertTrue(small.fits(copy.size))
        readStrictPdf(copy) { document ->
            assertEquals(1, document.numberOfPages)
            checkRewritten(document.scanPlan().scans.single(), 55)
        }
        assertEquals(PdfCompression.AlreadyFits, PdfCompressor.compress(copy, small))
    }

    @Test fun evenUnreferencedCompressedObjectsAndNestedSignatureNamesAreChecked() = runBlocking {
        for (proof in listOf("<< /FT /Sig >>", "<< /Proof [ << /Byte#52ange [0 1 2 3] >> ] >>", "/DocTimeStamp")) {
            for (packed in listOf(false, true)) {
                val input = modernPdf(packPage = packed, unused = proof)
                assertFalse(input.toString(Charsets.ISO_8859_1).contains(proof))
                val before = input.clone()
                assertEquals(Rejected.SIGNATURE, PdfCompressor.compress(input, small))
                assertArrayEquals(before, input)
            }
        }
    }

    @Test fun unindexedObjectStreamsAndEncryptionStayBlocked() = runBlocking {
        val unindexed = modernPdf(packPage = false, unused = "<< /Type /Example >>", indexed = false)
        assertEquals(Rejected.UNSUPPORTED, PdfCompressor.compress(unindexed, small))
        val protected = PDDocument.load(modernPdf()).use { doc ->
            doc.protect(StandardProtectionPolicy(UUID.randomUUID().toString(), "", AccessPermission()))
            ByteArrayOutputStream().also(doc::save).toByteArray()
        }
        assertEquals(Rejected.UNSUPPORTED, PdfCompressor.compress(protected, small))
    }

    @Test fun singletonJpegFilterAllowsOnlyWhitespaceAfterTheFirstActualEoi() = runBlocking {
        for (channels in listOf(1, 3)) {
            val jpeg = sampleJpeg(channels == 1)
            // An APP segment may itself contain a thumbnail with an end marker.
            val withApp = jpeg.copyOf(2) + byteArrayOf(-1, -31, 0, 4, -1, -39) + jpeg.copyOfRange(2, jpeg.size)
            fun pdf(bytes: ByteArray) = encodedScan(channels, bytes) {
                setItem(COSName.FILTER, COSArray().apply { add(COSName.DCT_DECODE) })
            }
            for (tail in listOf("", "\r\n", "\r\n \t\u000c")) {
                val result = PdfCompressor.compress(pdf(withApp + tail.toByteArray()), small)
                assertEquals(PdfCompression.AlreadyFits, result)
            }
            for (broken in listOf(jpeg + jpeg, withApp + 1.toByte(), jpeg.copyOf(jpeg.size - 2) + 32.toByte())) {
                assertEquals(Rejected.UNSUPPORTED, PdfCompressor.compress(pdf(broken), small))
            }
        }
    }

    @Test fun seededTiffAndPngPredictorsReconstructBothGrayAndRgbRows() {
        for (channels in listOf(1, 3)) for (predictor in listOf(1, 2, 10, 11, 12, 13, 14, 15)) {
            val pdf = flateScan(channels, predictor)
            readStrictPdf(pdf) { doc ->
                val scan = doc.scanPlan().scans.single()
                val buffer = UploadBuffer(small)
                try {
                    val changed = scan.transcode(ScanProfile(96, 65), buffer) {}
                    assertTrue("channels=$channels predictor=$predictor", changed)
                    checkRewritten(scan, 125)
                } finally {
                    buffer.wipe()
                }
            }
        }
    }

    @Test fun rejectsMismatchedAndUnsupportedDecodeSettingsAndFilterChains() = runBlocking {
        for (source in listOf(
            flateScan(1, 12, columns = 81),
            flateScan(3, 2, colors = 1),
            flateScan(1, 8),
            flateScan(1, 1, bits = 4),
            encodedScan(1, ByteArray(80 * 60).deflated()) {
                setItem(COSName.FILTER, COSArray().apply { repeat(2) { add(COSName.FLATE_DECODE) } })
            },
        )) {
            assertEquals(Rejected.UNSUPPORTED, PdfCompressor.compress(source, small))
        }
    }

    private fun checkRewritten(scan: ScanImage, expected: Int) {
        assertEquals(COSName.DEVICERGB, scan.stream.getDictionaryObject(COSName.COLORSPACE))
        assertEquals(COSName.DCT_DECODE, scan.stream.getDictionaryObject(COSName.FILTER))
        assertFalse(scan.stream.containsKey(COSName.DECODE_PARMS))
        val bitmap = scan.stream.createRawInputStream().use { requireNotNull(BitmapFactory.decodeStream(it)) }
        try {
            val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            for (channel in listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))) {
                assertEquals(expected.toDouble(), channel.toDouble(), 6.0)
            }
        } finally {
            bitmap.recycle()
        }
    }
}

private fun flateScan(
    channels: Int,
    predictor: Int,
    columns: Int = 80,
    colors: Int = channels,
    bits: Int = 8,
): ByteArray {
    val params = COSDictionary().apply {
        setInt(COSName.PREDICTOR, predictor)
        setInt(COSName.COLUMNS, columns)
        setInt(COSName.COLORS, colors)
        setInt(COSName.BITS_PER_COMPONENT, bits)
    }
    val random = Random(160071)
    val out = ByteArrayOutputStream()
    var previous = IntArray(80 * channels)
    repeat(60) { y ->
        val row = IntArray(80 * channels) { if (y in 15..45 && it / channels in 20..60) 125 else random.nextInt(256) }
        val filter = when (predictor) {
            2 -> 1
            15 -> y % 5
            in 10..14 -> predictor - 10
            else -> 0
        }
        if (predictor >= 10) out.write(filter)
        row.forEachIndexed { index, pixel ->
            val left = row.getOrElse(index - channels) { 0 }
            val upper = previous[index]
            val ul = previous.getOrElse(index - channels) { 0 }
            val delta = when (filter) {
                1 -> left
                2 -> upper
                3 -> (left + upper) / 2
                4 -> listOf(left, upper, ul).minBy { kotlin.math.abs(left + upper - ul - it) }
                else -> 0
            }
            out.write(pixel - delta)
        }
        previous = row
    }
    return encodedScan(channels, out.toByteArray().deflated()) {
        setItem(COSName.FILTER, COSArray().apply { add(COSName.FLATE_DECODE) })
        setItem(COSName.DECODE_PARMS, COSArray().apply { add(params) })
    }
}
