package dev.junta.firmamobile.pdfacheck

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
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
class PdfAEdgeTest {
    @Before fun initialize() = PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())

    @Test fun inspectAnnotationAppearanceFontsAndOpacityEvenWithoutOptionalType() {
        val data = fixture { page ->
            val stream = content("BT /Local 12 Tf (stamp) Tj ET")
            stream.cosObject.apply {
                setName("Subtype", "Form")
                setItem("Resources", PDResources().apply {
                    put(COSName.getPDFName("Local"), PDType1Font.COURIER)
                })
            }
            val annotation = COSDictionary().apply {
                setName("Subtype", "Stamp")
                setFloat("CA", 0.7f)
                setItem("AP", COSDictionary().apply { setItem("N", stream) })
            }
            page.cosObject.setItem("Annots", COSArray().apply { add(annotation) })
        }
        val report = PdfAPreflight.inspect(data)
        assertTrue(report.toString(), PdfAIssue.A1_TRANSPARENCY in report.issues)
        assertTrue(report.toString(), PdfAIssue.UNEMBEDDED_FONT in report.issues)
    }

    @Test fun onlyAWrongOutputIntentFollowingARealOneIsNotIgnored() {
        val data = fixture(partTwo) {
            val rgb = ICC_Profile.getInstance(ColorSpace.CS_sRGB).data
            documentCatalog.addOutputIntent(PDOutputIntent(this, ByteArrayInputStream(rgb)))
            val intents = documentCatalog.cosObject.getDictionaryObject("OutputIntents") as COSArray
            intents.add(COSDictionary().apply { setName("S", "GTS_PDFA1") })
        }
        assertTrue(PdfAIssue.OUTPUT_PROFILE in PdfAPreflight.inspect(data).issues)
    }

    @Test fun paintingWithDeviceRgbWithoutAnOutputIntentNeedsColorReview() {
        val data = fixture { page -> page.setContents(content("1 0 0 rg 10 10 40 40 re f")) }
        val report = PdfAPreflight.inspect(data)
        assertEquals(report.toString(), PdfAVerdict.CANNOT_ASSESS, report.verdict)
    }

    @Test fun resourceLimitsDoNotErasePriorFindings() {
        val data = fixture(null) { repeat(500) { addPage(PDPage()) } }
        val report = PdfAPreflight.inspect(data)
        assertTrue(report.toString(), PdfAIssue.XMP_IDENTIFICATION in report.issues)
        assertTrue(report.toString(), PdfAGap.LIMIT in report.gaps)
        assertEquals(PdfAVerdict.ISSUES_FOUND, report.verdict)
    }

    @Test fun unsupportedContentFilterIsReportedNotTreatedAsBlank() {
        val data = fixture { page ->
            val stream = content("q Q")
            stream.cosObject.setName("Filter", "Unknown")
            page.setContents(stream)
        }
        val report = PdfAPreflight.inspect(data)
        assertTrue(report.toString(), PdfAGap.UNSUPPORTED_FILTER in report.gaps)
        assertEquals(PdfAVerdict.CANNOT_ASSESS, report.verdict)
    }

    @Test fun navigationActionsRemainAvailableButNotNamedPrint() {
        for ((id, first) in listOf(xmp() to true, partTwo to false)) {
            for ((action, name, forbidden) in listOf(
                Triple("Named", "NextPage", false),
                Triple("Named", "Print", true),
                Triple("GoToE", null, first),
                Triple("GoTo", null, false),
            )) {
                val bytes = fixture(id) {
                    documentCatalog.cosObject.setItem("OpenAction", COSDictionary().apply {
                        setName("S", action)
                        if (name != null) setName("N", name)
                    })
                }
                val report = PdfAPreflight.inspect(bytes)
                assertEquals("$action $name $report", forbidden, PdfAIssue.FORBIDDEN_ACTION in report.issues)
            }
        }
    }

    @Test fun widgetAdditionalActionsAreCheckedWithoutMistakingStructureTagsForScripts() {
        val field = fixture(partTwo) { page ->
            val widget = COSDictionary().apply {
                setName("Subtype", "Widget")
                setName("FT", "Tx")
                setItem("AA", COSDictionary())
            }
            page.cosObject.setItem("Annots", COSArray().apply { add(widget) })
        }
        val label = fixture {
            val element = COSDictionary().apply {
                setName("Type", "StructElem")
                setName("S", "JavaScript")
            }
            documentCatalog.cosObject.setItem("StructTreeRoot", COSDictionary().apply { setItem("K", element) })
        }
        assertTrue(PdfAIssue.FORBIDDEN_ACTION in PdfAPreflight.inspect(field).issues)
        assertEquals(PdfAVerdict.NO_ISSUES_DETECTED, PdfAPreflight.inspect(label).verdict)
    }
}
