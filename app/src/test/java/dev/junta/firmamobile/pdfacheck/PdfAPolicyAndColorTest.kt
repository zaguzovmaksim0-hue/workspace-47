package dev.junta.firmamobile.pdfacheck

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import kotlin.random.Random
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
class PdfAPolicyAndColorTest {
    @Before fun initialize() = PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())

    @Test fun appPolicyBlocksAutomaticPageActionsEvenForA1ButNotOrdinaryNavigation() {
        for (id in listOf(xmp(), partTwo)) {
            val navigation = COSDictionary().apply {
                setName("S", "Named")
                setName("N", "NextPage")
            }
            val pageEvent = fixture(id) { page ->
                page.cosObject.setItem("AA", COSDictionary().apply { setItem("O", navigation) })
            }
            val link = fixture(id) { page ->
                val annotation = COSDictionary().apply {
                    setName("Subtype", "Link")
                    setItem("A", navigation)
                }
                page.cosObject.setItem("Annots", array(annotation))
            }
            assertEquals(setOf(PdfAIssue.FORBIDDEN_ACTION), PdfAPreflight.inspect(pageEvent).issues)
            assertEquals(PdfAVerdict.NO_ISSUES_DETECTED, PdfAPreflight.inspect(link).verdict)
        }
    }

    @Test fun readsTheClaimByNamespaceWithoutCertifyingPrefixConformance() {
        val random = Random(18_066)
        repeat(12) {
            val alias = "id${random.nextInt(10_000)}"
            val (xml, expected) = if (random.nextBoolean()) xmp() to PdfAProfile.A1B else partTwo to PdfAProfile.A2B
            val claim = xml.replace("pdfaid", alias)
            assertEquals(expected, PdfAPreflight.inspect(fixture(claim)).profile)
            val wrong = claim.replace("/ns/id/", "/ns/other/")
            assertTrue(PdfAIssue.XMP_IDENTIFICATION in PdfAPreflight.inspect(fixture(wrong)).issues)
        }
        val unprefixed = xmp("", """
            <part xmlns="http://www.aiim.org/pdfa/ns/id/">2</part>
            <conformance xmlns="http://www.aiim.org/pdfa/ns/id/">B</conformance>
        """.trimIndent())
        assertEquals(PdfAProfile.A2B, PdfAPreflight.inspect(fixture(unprefixed)).profile)
        val duplicate = xmp(fields = "<other:part xmlns:other='http://www.aiim.org/pdfa/ns/id/'>1</other:part>")
        assertTrue(PdfAIssue.XMP_IDENTIFICATION in PdfAPreflight.inspect(fixture(duplicate)).issues)
    }

    @Test fun usesFirstRecognizedBlendModeNotEveryFallbackOrJustTheFirstName() {
        for ((names, transparent) in listOf(
            listOf("Normal", "Compatible") to false,
            listOf("Compatible", "Multiply") to false,
            listOf("Normal", "Screen") to false,
            listOf("Multiply", "Normal") to true,
            listOf("Vendor", "Screen", "Normal") to true,
            listOf("Vendor", "Compatible") to false,
            listOf("Vendor") to false,
        )) {
            val modes = COSArray().apply { names.forEach { add(COSName.getPDFName(it)) } }
            val report = withBlend(modes)
            assertEquals("$names $report", transparent, PdfAIssue.A1_TRANSPARENCY in report.issues)
            assertTrue(report.toString(), report.gaps.isEmpty())
        }
        assertTrue(PdfAIssue.A1_TRANSPARENCY in withBlend(array(COSName.NORMAL), 0.75f).issues)
        val normal = withBlend(array(COSName.COMPATIBLE, COSName.NORMAL), id = partTwo)
        assertEquals(PdfAVerdict.NO_ISSUES_DETECTED, normal.verdict)
        val multiply = withBlend(array(COSName.getPDFName("Multiply"), COSName.NORMAL), id = partTwo)
        assertEquals(setOf(PdfAGap.BLENDING_SPACE), multiply.gaps)
    }

    @Test fun malformedBlendArraysAreNotMistakenForNormalOrForTransparency() {
        val excessive = COSArray().apply { repeat(129) { add(COSName.NORMAL) } }
        assertEquals(setOf(PdfAGap.LIMIT), withBlend(excessive).gaps)
        for (modes in listOf(COSArray(), array(COSName.NORMAL, COSString("Multiply")))) {
            val report = withBlend(modes)
            assertEquals(report.toString(), PdfAVerdict.CANNOT_ASSESS, report.verdict)
            assertTrue(PdfAGap.CONTENT in report.gaps)
        }
    }

    @Test fun numericIccAndSeparationColorsRespectStrokeFillAndSavedGraphicsState() {
        val commands = "/RGB cs /Spot CS q /Spot cs 0.3 scn Q 0.2 0.4 0.6 scn 0.8 SCN 10 10 40 25 re B"
        val report = withColors(commands)
        assertEquals(report.toString(), PdfAVerdict.NO_ISSUES_DETECTED, report.verdict)
        val reversed = withColors("/RGB CS /Spot cs 0.1 0.2 0.3 SCN 0.7 scn 10 10 40 25 re B")
        assertEquals(reversed.toString(), PdfAVerdict.NO_ISSUES_DETECTED, reversed.verdict)
    }

    @Test fun unassessedPaintingAndInvalidColorSelectionsStillNeedReview() {
        for (ops in listOf(
            "/Pattern cs /Tile scn", "/Pattern CS 1 0 0 /Tile SCN", "/Gradient sh", "/Missing cs 1 scn",
            "/RGB CS 0.4 SCN", "/Spot cs 0.1 0.2 scn", "/Spot CS (1) SCN", "/Spot cs scn",
        )) {
            val report = withColors(ops)
            assertTrue("$ops $report", PdfAGap.CONTENT in report.gaps)
        }
        val device = withColors("/DeviceRGB cs 1 0 0 scn")
        assertEquals(setOf(PdfAGap.DEVICE_COLOR), device.gaps)
    }

    private fun withBlend(modes: COSArray, alpha: Float = 1f, id: String = xmp()): PdfAReport {
        val bytes = fixture(id) { page ->
            val state = COSDictionary().apply {
                setItem("BM", modes)
                setFloat("ca", alpha)
            }
            page.cosObject.setItem("Resources", COSDictionary().apply {
                setItem("ExtGState", COSDictionary().apply { setItem("G", state) })
            })
            page.setContents(content("/G gs 10 10 30 30 re f"))
        }
        return PdfAPreflight.inspect(bytes)
    }

    private fun withColors(commands: String): PdfAReport {
        val pdf = fixture(partTwo) { page ->
            val profile = ICC_Profile.getInstance(ColorSpace.CS_sRGB).data
            val stream = PDStream(this, profile.inputStream(), COSName.FLATE_DECODE)
            stream.cosObject.setInt("N", 3)
            val rgb = array(COSName.ICCBASED, stream.cosObject)
            val tint = COSDictionary().apply {
                setInt("FunctionType", 2)
                setItem("Domain", numbers(0f, 1f))
                setItem("C0", numbers(1f, 1f, 1f))
                setItem("C1", numbers(0f, 0.5f, 0.3f))
                setInt("N", 1)
            }
            val spaces = COSDictionary().apply {
                setItem("RGB", rgb)
                setItem("Spot", array(COSName.SEPARATION, COSName.getPDFName("Ink"), rgb, tint))
            }
            page.cosObject.setItem("Resources", COSDictionary().apply { setItem("ColorSpace", spaces) })
            page.setContents(content(commands))
        }
        return PdfAPreflight.inspect(pdf)
    }

    private fun array(vararg values: COSBase) = COSArray().apply { values.forEach { add(it) } }
    private fun numbers(vararg values: Float) = COSArray().apply { setFloatArray(values) }
}
