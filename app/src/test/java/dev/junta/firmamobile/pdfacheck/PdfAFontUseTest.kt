package dev.junta.firmamobile.pdfacheck

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDOutputIntent
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PdfAFontUseTest {
    @Before fun initialize() = PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())

    private fun withBase14(operators: String): PdfAReport {
        val bytes = fixture { page ->
            page.resources = PDResources().apply { put(COSName.getPDFName("F"), PDType1Font.HELVETICA) }
            page.setContents(content(operators))
        }
        return PdfAPreflight.inspect(bytes)
    }

    @Test fun standardFontsAreNotExemptButUnusedResourcesAndInvisibleOcrAre() {
        for (command in listOf("(hola) Tj", "[(h) 1 (ola)] TJ", "(hola) '", "1 1 (hola) \"")) {
            val report = withBase14("BT /F 12 Tf $command ET")
            assertTrue(report.toString(), PdfAIssue.UNEMBEDDED_FONT in report.issues)
        }
        for (operators in listOf("", "BT /F 12 Tf ET", "BT /F 12 Tf 3 Tr (invisible) Tj ET")) {
            val report = withBase14(operators)
            assertEquals(report.toString(), PdfAVerdict.NO_ISSUES_DETECTED, report.verdict)
        }
    }

    @Test fun textStateSurvivesStreamBoundariesAndRestoresGraphicsState() {
        val pdf = fixture { page ->
            page.resources = PDResources().apply { put(COSName.getPDFName("F"), PDType1Font.HELVETICA) }
            page.setContents(listOf(content("BT /F 12 Tf q 3 Tr (ocr) Tj Q "), content("(visible) Tj ET")))
        }
        assertTrue(PdfAIssue.UNEMBEDDED_FONT in PdfAPreflight.inspect(pdf).issues)
        val report = withBase14("BT /F 10 Tf 3 Tr (ocr) Tj 0 Tr (visible) Tj ET")
        assertTrue(PdfAIssue.UNEMBEDDED_FONT in report.issues)
    }

    @Test fun checksRealEmbeddedDescendantFontAndOutputProfile() {
        val pdf = fixture(partTwo) { page ->
            val file = "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf"
            val font = RuntimeEnvironment.getApplication().assets.open(file).use { PDType0Font.load(this, it) }
            PDPageContentStream(this, page).use { writer ->
                writer.beginText()
                writer.setFont(font, 12f)
                writer.showText("Justificante del año")
                writer.endText()
            }
            val bytes = ICC_Profile.getInstance(ColorSpace.CS_sRGB).data
            val output = PDOutputIntent(this, ByteArrayInputStream(bytes))
            output.outputConditionIdentifier = "sRGB"
            documentCatalog.addOutputIntent(output)
        }
        val report = PdfAPreflight.inspect(pdf)
        assertEquals(report.toString(), PdfAVerdict.NO_ISSUES_DETECTED, report.verdict)
    }

    @Test fun formXObjectUsesItsOwnResources() {
        val pdf = fixture { page ->
            val form = content("BT /F 10 Tf (form) Tj ET")
            val resources = PDResources().apply { put(COSName.getPDFName("F"), PDType1Font.COURIER) }
            form.cosObject.apply {
                setName("Type", "XObject")
                setName("Subtype", "Form")
                setItem("Resources", resources)
                setItem("BBox", COSArray().apply { setFloatArray(floatArrayOf(0f, 0f, 150f, 75f)) })
            }
            page.cosObject.setItem("Resources", COSDictionary().apply {
                setItem("XObject", COSDictionary().apply { setItem("X", form) })
            })
            page.setContents(content("/X Do"))
        }
        val report = PdfAPreflight.inspect(pdf)
        assertTrue(report.toString(), PdfAIssue.UNEMBEDDED_FONT in report.issues)
    }

    @Test fun unknownFontAndUnresolvableFormAreNotGivenACleanBill() {
        for (ops in listOf("BT /Bad 12 Tf (unknown) Tj ET", "/Missing Do")) {
            assertEquals(PdfAVerdict.CANNOT_ASSESS, withBase14(ops).verdict)
        }
    }
}
