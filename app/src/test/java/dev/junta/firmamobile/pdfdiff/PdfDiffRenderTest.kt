package dev.junta.firmamobile.pdfdiff

import android.app.Application
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import dev.junta.firmamobile.afirma.servlet.NativePadesEngine
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
class PdfDiffRenderTest {
    @Before fun init() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun realPdfPairsChangedReceiptEvenWithInsertedPageAndBlank() = runBlocking {
        val old = letters("Portada", "Pagar 25,75 EUR el 31/12/2026", "", "Anexo")
        val new = letters("Portada", "Nota", "Pagar 52,57 EUR el 01/01/2027", "", "Anexo")
        val copy1 = old.clone()
        val copy2 = new.clone()
        val result = PdfDiff.compare(old, new) as PdfDiffResult.Compared
        assertEquals(5, result.pages.size)
        assertEquals(PageChange.INSERTED, result.pages[1].kind)
        val receipt = result.pages[2]
        assertEquals(2, receipt.before?.number)
        assertEquals(3, receipt.after?.number)
        assertEquals(listOf("25,75", "31/12/2026"), receipt.text.map { it.before })
        assertEquals(listOf("52,57", "01/01/2027"), receipt.text.map { it.after })
        assertEquals(setOf(EditHint.POSSIBLE_AMOUNT, EditHint.POSSIBLE_DATE), receipt.text.flatMap { it.hints }.toSet())
        assertFalse(result.pages[3].before!!.hasExtractedWords)
        assertEquals(3, result.pages.count { it.kind == PageChange.NO_CHANGE_DETECTED })
        assertArrayEquals(copy1, old)
        assertArrayEquals(copy2, new)
    }

    @Test fun nativeImageOnlyPagesRevealADifferenceWithoutInventingText() = runBlocking {
        val old = scanned(false)
        val new = scanned(true)
        val result = PdfDiff.compare(old, new) as PdfDiffResult.Compared
        val page = result.pages.single()
        assertEquals(PageChange.CHANGED, page.kind)
        assertTrue(page.text.isEmpty())
        assertFalse(page.after!!.hasExtractedWords)
        assertTrue(page.regions.size in 1..36)
        assertTrue(page.regions.all { it.column in 6..11 && it.samples in 1..144 })
        assertEquals(result.pages, (PdfDiff.compare(old, new) as PdfDiffResult.Compared).pages)
        val same = PdfDiff.compare(old, old) as PdfDiffResult.Compared
        assertEquals(PageChange.NO_CHANGE_DETECTED, same.pages.single().kind)
    }

    @Test fun aRotationIsReportedEvenWhenTheRenderedPageIsBlank() = runBlocking {
        val old = letters("")
        val new = pdf { it.addPage(PDPage(PDRectangle.A4).apply { rotation = 90 }) }
        val result = PdfDiff.compare(old, new) as PdfDiffResult.Compared
        assertTrue(result.pages.single().geometryChanged)
        assertEquals(PageChange.CHANGED, result.pages.single().kind)
    }

    @Test fun unsupportedAndPartialDocumentsCannotProduceAMatch() = runBlocking {
        val old = letters("Original")
        val form = pdf {
            it.addPage(PDPage())
            it.documentCatalog.cosObject.setItem(COSName.ACRO_FORM, COSDictionary())
        }
        val longPdf = pdf { doc -> repeat(25) { doc.addPage(PDPage()) } }
        val empty = ByteArray(0)
        val tooBig = ByteArray(12_000_001)
        assertEquals(PdfDiffResult.Unavailable.UNSUPPORTED, PdfDiff.compare(old, form))
        assertEquals(PdfDiffResult.Unavailable.LIMIT_EXCEEDED, PdfDiff.compare(old, longPdf))
        assertEquals(PdfDiffResult.Unavailable.LIMIT_EXCEEDED, PdfDiff.compare(old, letters("x ".repeat(1025))))
        assertEquals(PdfDiffResult.Unavailable.LIMIT_EXCEEDED, PdfDiff.compare(old, tooBig))
        for (input in listOf(empty, old.copyOf(old.size - 25), "No PDF".toByteArray())) {
            assertTrue(PdfDiff.compare(input, old) is PdfDiffResult.Unavailable)
        }
    }

    @Test fun cancellationIsNotAnUnreadableResultAndDoesNotPoisonLaterCalls() = runBlocking {
        val input = letters("Acuse")
        var propagated = false
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            cancel()
            try {
                PdfDiff.compare(input, input)
            } catch (_: CancellationException) {
                propagated = true
            }
        }
        task.join()
        assertTrue(task.isCancelled && propagated)
        assertTrue(PdfDiff.compare(input, input) is PdfDiffResult.Compared)
    }

    @Test fun pageAndGeometryCapsAreInclusiveAndNeverReturnAPartialReport() = runBlocking {
        val within = pdf { doc -> repeat(24) { doc.addPage(PDPage(PDRectangle(128f, 128f))) } }
        val accepted = PdfDiff.compare(within, within) as PdfDiffResult.Compared
        assertEquals((1..24).toList(), accepted.pages.map { it.before?.number })
        val oversized = pdf { it.addPage(PDPage(PDRectangle(4097f, 2000f))) }
        assertEquals(PdfDiffResult.Unavailable.LIMIT_EXCEEDED, PdfDiff.compare(oversized, within))
    }

    @Test fun comparesSignedPagesWithoutChangingTheInputOrAssessingSignatures() = runBlocking {
        val original = letters("Importe (100 EUR)")
        val identity = freshSyntheticIdentity()
        val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val signed = NativePadesEngine(clock).sign(original, identity, SigningAlgorithm.SHA256_WITH_RSA)
        val input = (signed as LocalSignatureResult.Success).signature.use { it.withBytes { bytes -> bytes.copyOf() } }
        val copy = input.clone()
        val compared = PdfDiff.compare(input, letters("Importe (120 EUR)")) as PdfDiffResult.Compared
        val delta = compared.pages.single()
        assertEquals(PageChange.CHANGED, delta.kind)
        assertEquals(setOf(EditHint.POSSIBLE_AMOUNT), delta.text.single().hints)
        assertArrayEquals(copy, input)
    }

    @Test fun staticFormsCanBeReadButXfaIsNotRendered() = runBlocking {
        fun form(xfa: Boolean) = pdf { doc ->
            doc.addPage(PDPage())
            val form = COSDictionary().apply {
                setItem(COSName.FIELDS, COSArray())
                if (xfa) setItem(COSName.XFA, COSArray())
            }
            doc.documentCatalog.cosObject.setItem(COSName.ACRO_FORM, form)
        }
        val plain = form(false)
        assertTrue(PdfDiff.compare(plain, plain) is PdfDiffResult.Compared)
        assertEquals(PdfDiffResult.Unavailable.UNSUPPORTED, PdfDiff.compare(plain, form(true)))
    }

    @Test fun transparencyMasksRenderInsteadOfRejectingTheWholeReceipt() = runBlocking {
        for (mask in listOf("soft", "stencil", "colorKey")) {
            val page = imagePdf { doc ->
                val image = PDImageXObject(doc, ByteArray(192).inputStream(), null, 8, 8, 8, PDDeviceRGB.INSTANCE)
                val alpha = ByteArray(64) { if (it < 32) 0 else -1 }
                val gray = PDImageXObject(doc, alpha.inputStream(), null, 8, 8, 8, PDDeviceGray.INSTANCE)
                val colorKey = COSArray().apply { repeat(6) { add(COSInteger.get(255L)) } }
                when (mask) {
                    "soft" -> image.cosObject.setItem(COSName.SMASK, gray)
                    "stencil" -> {
                        val bits = ByteArray(8) { 15 }
                        val stencil = PDImageXObject(doc, bits.inputStream(), null, 8, 8, 1, PDDeviceGray.INSTANCE)
                        stencil.cosObject.removeItem(COSName.COLORSPACE)
                        stencil.isStencil = true
                        image.cosObject.setItem(COSName.MASK, stencil)
                    }
                    else -> image.cosObject.setItem(COSName.MASK, colorKey)
                }
                image
            }
            val delta = (PdfDiff.compare(page, page) as PdfDiffResult.Compared).pages.single()
            assertEquals(PageChange.NO_CHANGE_DETECTED, delta.kind)
        }
    }

    @Test fun maskBudgetIncludesTheCompositedImageSizeBeforeDecoding() {
        PDDocument().use { doc ->
            val image = PDImageXObject(doc).apply { width = 4096; height = 10 }
            val mask = PDImageXObject(doc).apply { width = 10; height = 4096 }
            image.cosObject.setItem(COSName.SMASK, mask)
            val failure = runCatching { ReadingBudget {}.image(image) }.exceptionOrNull()
            assertEquals(PdfDiffResult.Unavailable.LIMIT_EXCEEDED, (failure as? ComparisonFailure)?.reason)
        }
    }

    @Test fun jpegRecompressionDoesNotProduceAFalsePageEdit() = runBlocking {
        fun jpeg(quality: Float) = imagePdf { doc ->
            val bitmap = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
            try {
                bitmap.setHasAlpha(false)
                bitmap.eraseColor(0xfffafafa.toInt())
                val pixels = IntArray(112 * 24) {
                    val shade = 24 + (it % 112) / 3
                    0xff000000.toInt() or (shade * 0x010101)
                }
                bitmap.setPixels(pixels, 0, 112, 16, 32, 112, 24)
                JPEGFactory.createFromImage(doc, bitmap, quality)
            } finally {
                bitmap.recycle()
            }
        }
        val result = PdfDiff.compare(jpeg(0.92f), jpeg(0.80f)) as PdfDiffResult.Compared
        assertEquals(PageChange.NO_CHANGE_DETECTED, result.pages.single().kind)
    }

    private fun imagePdf(create: (PDDocument) -> PDImageXObject): ByteArray = pdf { doc ->
        val page = PDPage(PDRectangle(144f, 144f))
        doc.addPage(page)
        val image = create(doc)
        PDPageContentStream(doc, page).use { it.drawImage(image, 0f, 0f, 144f, 144f) }
    }

    private fun scanned(changed: Boolean): ByteArray = pdf { doc ->
        val page = PDPage(PDRectangle(144f, 144f))
        doc.addPage(page)
        val bytes = ByteArray(144 * 144 * 3) { -1 }
        for (y in 12..23) for (x in 0..143) {
            if (x in 10..40 || (changed && x in 100..114)) {
                val offset = (y * 144 + x) * 3
                bytes.fill(0, offset, offset + 3)
            }
        }
        val image = PDImageXObject(doc, bytes.inputStream(), null, 144, 144, 8, PDDeviceRGB.INSTANCE)
        PDPageContentStream(doc, page).use { it.drawImage(image, 0f, 0f, 144f, 144f) }
    }

    private fun letters(vararg lines: String) = pdf { doc ->
        for (line in lines) {
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            if (line.isNotEmpty()) PDPageContentStream(doc, page).use {
                it.beginText()
                it.setFont(PDType1Font.HELVETICA, 16f)
                it.newLineAtOffset(50f, 650f)
                it.showText(line)
                it.endText()
            }
        }
    }

    private fun pdf(fill: (PDDocument) -> Unit): ByteArray = PDDocument().use { doc ->
        fill(doc)
        ByteArrayOutputStream().use { bytes ->
            doc.save(bytes)
            bytes.toByteArray()
        }
    }
}
