package dev.junta.firmamobile.pagehygiene

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class PageHygieneTest {
    @Before fun setUp() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun rendersMixedDocumentWithoutModifyingItOrCallingTwoBackSidesDuplicates() = runBlocking {
        val pdf = document {
            addPage(PDPage())
            scan(0)
            addPage(PDPage())
            scan(0)
            scan(412)
        }
        val original = pdf.clone()
        val pages = report(pdf)
        assertArrayEquals(original, pdf)
        assertEquals(listOf(1, 3), pages.filter { it.ink == PreviewInk.WHITE }.map { it.number })
        assertNull(pages[2].match)
        assertEquals(PageMatch(2, Resemblance.IDENTICAL_PREVIEW, 0), pages[3].match)
        assertEquals(PageMatch(2, Resemblance.SIMILAR_PREVIEW, 0), pages[4].match)
        assertTrue(pages.all { it.correctClockwise == null })
    }

    @Test fun imageOnlyQuarterTurnsGiveRelativeHintsNotAbsoluteRecommendations() = runBlocking {
        val checks = report(document { repeat(4) { scan(0, it * 90) } })
        assertEquals(listOf(0, 90, 180, 270), checks.map { it.declaredClockwise })
        assertEquals(listOf(null, 270, 180, 90), checks.map { it.match?.alignClockwise })
        assertTrue(checks.all { it.correctClockwise == null })
    }

    @Test fun textDirectionIncludesDeclaredRotationExactlyOnce() = runBlocking {
        val checks = report(document {
            repeat(4) { n -> lettering(n * 90, 0) }
            repeat(4) { n -> lettering(n * 90, n * 90) }
            repeat(4) { n -> lettering(0, n * 90) }
        })
        assertTrue(checks.all { it.ink == PreviewInk.PRESENT })
        val expected = listOf(0, 270, 180, 90, 0, 0, 0, 0, 0, 90, 180, 270)
        assertEquals(expected, checks.map { it.correctClockwise })
    }

    @Test fun noOrientationOnSparseMixedOrInvisibleText() = runBlocking {
        val checks = report(document {
            lettering(90, 0, "NIF")
            lettering(180, 0, visible = false)
            val page = PDPage()
            addPage(page)
            PDPageContentStream(this, page).use {
                it.drawText(90)
                it.drawText(180)
            }
        })
        assertTrue(checks.all { it.correctClockwise == null })
    }

    @Test fun sizePageAndSourceImageBudgetsRejectEntireReportNotJustATail() = runBlocking {
        assertEquals(PageReview.Failure.UNREADABLE, PageHygiene.inspect(byteArrayOf(0, 1, 2)))
        assertEquals(PageReview.Failure.UNREADABLE, PageHygiene.inspect(byteArrayOf()))
        val long = document { repeat(65) { addPage(PDPage()) } }
        assertEquals(PageReview.Failure.LIMIT, PageHygiene.inspect(long))
        val poster = document { addPage(PDPage(PDRectangle(300f, 30_000f))) }
        assertEquals(PageReview.Failure.LIMIT, PageHygiene.inspect(poster))
        val tooManyPixels = document { scan(0, declaredWidth = 120_000) }
        assertEquals(PageReview.Failure.LIMIT, PageHygiene.inspect(tooManyPixels))
    }

    @Test fun imageBudgetIncludesSeparateSoftMasksAndRejectsMissingPixelData() {
        PDDocument().use { pdf ->
            val budget = PageBudget {}
            val scan = PDImageXObject(pdf).apply {
                width = 32
                height = 32
            }
            val missing = runCatching { budget.image(scan) }
            assertTrue(missing.exceptionOrNull() is IllegalArgumentException)
            scan.cosObject.createOutputStream().use { it.write(ByteArray(32 * 32)) }
            val mask = PDImageXObject(pdf).apply {
                width = 4000
                height = 4001
            }
            scan.cosObject.setItem(COSName.SMASK, mask)
            val oversized = runCatching { budget.image(scan) }
            assertTrue(oversized.exceptionOrNull() is ReviewLimit)
        }
    }

    @Test fun pageAndInputBudgetsHaveInclusiveUpperBounds() = runBlocking {
        val boundary = document { repeat(64) { addPage(PDPage()) } }
        assertEquals(64, report(boundary).last().number)
        val bytes = 16 * 1024 * 1024
        assertEquals(PageReview.Failure.UNREADABLE, PageHygiene.inspect(ByteArray(bytes)))
        assertEquals(PageReview.Failure.LIMIT, PageHygiene.inspect(ByteArray(bytes + 1)))
    }

    @Test fun passwordProtectionDoesNotBecomeABlankPreview() = runBlocking {
        val locked = document {
            addPage(PDPage())
            val password = java.util.UUID.randomUUID().toString()
            protect(StandardProtectionPolicy(password, password, AccessPermission()))
        }
        assertEquals(PageReview.Failure.LOCKED, PageHygiene.inspect(locked))
    }

    @Test fun cancellationIsNotReportedAsACorruptPdf() = runBlocking {
        val job = launch {
            cancel()
            try {
                PageHygiene.inspect(byteArrayOf())
                error("Returned a document result from an already cancelled review")
            } catch (_: CancellationException) {
                // Cancellation must reach the caller.
            }
        }
        job.join()
        assertTrue(job.isCancelled)
    }

    private suspend fun report(pdf: ByteArray): List<PageCheck> {
        val result = PageHygiene.inspect(pdf)
        assertTrue(result.toString(), result is PageReview.Report)
        return (result as PageReview.Report).pages
    }

    private fun document(block: PDDocument.() -> Unit) = PDDocument().use {
        it.block()
        ByteArrayOutputStream().also(it::save).toByteArray()
    }

    private fun PDDocument.lettering(
        rotation: Int,
        angle: Int,
        value: String = "Registro de entrada 2026",
        visible: Boolean = true,
    ) {
        val page = PDPage(PDRectangle(512f, 512f))
        page.rotation = rotation
        addPage(page)
        PDPageContentStream(this, page).use {
            if (!visible) it.setRenderingMode(RenderingMode.NEITHER)
            it.drawText(angle, value)
        }
    }

    private fun PDPageContentStream.drawText(angle: Int, value: String = "Registro de entrada 2026") {
        beginText()
        setFont(PDType1Font.HELVETICA, 16f)
        setTextMatrix(Matrix.getRotateInstance(Math.toRadians(angle.toDouble()), 256f, 256f))
        showText(value)
        endText()
    }

    private fun PDDocument.scan(noiseSeed: Int, rotation: Int = 0, declaredWidth: Int = 256) {
        val page = PDPage(PDRectangle(256f, 512f))
        page.rotation = rotation
        addPage(page)
        val image = PDImageXObject(this).apply {
            width = declaredWidth
            height = 512
            bitsPerComponent = 8
            colorSpace = PDDeviceRGB.INSTANCE
        }
        val random = Random(noiseSeed)
        image.cosObject.createOutputStream(COSName.FLATE_DECODE).use { output ->
            val row = ByteArray(256 * 3)
            repeat(512) { y ->
                for (x in 0 until 256) {
                    val black = y in 35..337 && y % 29 < 11 && x in 25..(135 + y % 67)
                    val base = if (black) 44 else 255
                    val value = if (noiseSeed == 0) base else base - random.nextInt(12)
                    row.fill(value.toByte(), x * 3, x * 3 + 3)
                }
                output.write(row)
            }
        }
        PDPageContentStream(this, page).use { it.drawImage(image, 0f, 0f, 256f, 512f) }
    }
}
