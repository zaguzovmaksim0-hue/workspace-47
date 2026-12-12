package dev.junta.firmamobile.pdfacheck

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.random.Random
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

internal fun xmp(
    attributes: String = """pdfaid:part="1" pdfaid:conformance="B"""",
    fields: String = "",
): String = """
    <x:xmpmeta xmlns:x="adobe:ns:meta/">
      <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
        <rdf:Description rdf:about="" xmlns:pdfaid="http://www.aiim.org/pdfa/ns/id/" $attributes>
          $fields
        </rdf:Description>
      </rdf:RDF>
    </x:xmpmeta>
""".trimIndent()

internal fun fixture(
    metadata: String? = xmp(),
    configure: PDDocument.(PDPage) -> Unit = {},
): ByteArray = PDDocument().use { doc ->
    val page = PDPage()
    doc.addPage(page)
    if (metadata != null) {
        doc.documentCatalog.metadata = PDMetadata(doc).apply { importXMPMetadata(metadata.toByteArray()) }
    }
    doc.configure(page)
    ByteArrayOutputStream().also(doc::save).toByteArray()
}

internal fun PDDocument.content(text: String): PDStream =
    PDStream(this, text.byteInputStream(), COSName.FLATE_DECODE)

internal val partTwo = xmp("", "<pdfaid:part>2</pdfaid:part><pdfaid:conformance>B</pdfaid:conformance>")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PdfAPreflightTest {
    @Before fun initialize() = PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())

    @Test fun acceptsOnlyAdvertisedScopeAndDoesNotModifyInput() {
        for ((xml, profile) in listOf(xmp() to PdfAProfile.A1B, partTwo to PdfAProfile.A2B)) {
            val bytes = fixture(xml)
            val original = bytes.copyOf()
            val report = PdfAPreflight.inspect(bytes)
            assertEquals(report.toString(), profile, report.profile)
            assertEquals(PdfAVerdict.NO_ISSUES_DETECTED, report.verdict)
            assertArrayEquals(original, bytes)
        }
    }

    @Test fun missingIdentificationIsNotSilentlyGuessedFromHeaderOrLooseNames() {
        val xmls = listOf(null, xmp(""), xmp().replace("/id/", "/other/"), xmp().replace("part=", "example="))
        xmls.forEach { xml ->
            val report = PdfAPreflight.inspect(fixture(xml))
            assertEquals(report.toString(), PdfAVerdict.ISSUES_FOUND, report.verdict)
            assertTrue(report.issues.contains(PdfAIssue.XMP_IDENTIFICATION))
            assertEquals(null, report.profile)
        }
    }

    @Test fun doesNotAcceptConflictingRepeatedOrMisplacedClaims() {
        val xmls = listOf(
            xmp(fields = "<pdfaid:part>2</pdfaid:part>"),
            xmp(fields = "<pdfaid:conformance>B</pdfaid:conformance>"),
            xmp("", "<x:child pdfaid:part='2' pdfaid:conformance='B'/>"),
            xmp().replace("rdf:about=\"\"", "rdf:about=\"#not-document\""),
        )
        xmls.forEach { xml ->
            val report = PdfAPreflight.inspect(fixture(xml))
            assertEquals(report.toString(), null, report.profile)
            assertTrue(report.issues.contains(PdfAIssue.XMP_IDENTIFICATION))
        }
    }

    @Test fun otherPartsOrLevelsAreNotMisreportedAsB() {
        for (xml in listOf(xmp("pdfaid:part='3' pdfaid:conformance='B'"), xmp().replace("\"B\"", "\"A\""))) {
            val report = PdfAPreflight.inspect(fixture(xml))
            assertEquals(PdfAVerdict.CANNOT_ASSESS, report.verdict)
            assertTrue(report.gaps.contains(PdfAGap.OTHER_PROFILE))
        }
    }

    @Test fun filterAndXmpTypeAreNotIgnored() {
        for ((xml, first) in listOf(xmp() to true, partTwo to false)) {
            val bytes = fixture(xml) {
                documentCatalog.metadata.cosObject.createOutputStream(COSName.FLATE_DECODE).use {
                    it.write(xml.toByteArray())
                }
            }
            val report = PdfAPreflight.inspect(bytes)
            assertEquals(report.toString(), first, PdfAIssue.FILTERED_XMP in report.issues)
            assertEquals(emptySet<PdfAGap>(), report.gaps)
        }
        val wrong = fixture { documentCatalog.metadata.cosObject.setName("Subtype", "Text") }
        assertTrue(PdfAIssue.XMP_IDENTIFICATION in PdfAPreflight.inspect(wrong).issues)
    }

    @Test fun partialXmlCannotGiveGreenAndParserInputIsNeverReturned() {
        val report = PdfAPreflight.inspect(fixture(xmp().dropLast(8) + "private-fragment"))
        assertEquals(PdfAVerdict.CANNOT_ASSESS, report.verdict)
        assertTrue(PdfAGap.UNREADABLE_XMP in report.gaps)
        assertFalse(report.toString().contains("private-fragment"))
    }

    @Test fun compressedMetadataExceedingTheBudgetIsNotAPass() {
        val oversized = fixture {
            documentCatalog.metadata.cosObject.createOutputStream(COSName.FLATE_DECODE).use {
                it.write(xmp(fields = " ".repeat(300_000)).toByteArray())
            }
        }
        assertTrue(oversized.size < 10_000)
        val report = PdfAPreflight.inspect(oversized)
        assertEquals(PdfAVerdict.CANNOT_ASSESS, report.verdict)
        assertTrue(PdfAGap.LIMIT in report.gaps)
    }

    @Test fun aDecryptedEmptyPasswordStillMeansTheFileIsEncrypted() {
        for (password in listOf("", UUID.randomUUID().toString())) {
            val protected = fixture {
                protect(StandardProtectionPolicy(UUID.randomUUID().toString(), password, AccessPermission()))
            }
            val report = PdfAPreflight.inspect(protected)
            assertTrue(report.toString(), PdfAIssue.ENCRYPTED in report.issues)
            assertEquals(PdfAVerdict.ISSUES_FOUND, report.verdict)
        }
    }

    @Test fun invalidOrIncompleteDataNeverReturnsNoFindings() {
        val valid = fixture()
        val inputs = listOf(byteArrayOf(), "not pdf".toByteArray(), valid.copyOf(valid.size - 9), valid + 42)
        for (bytes in inputs) {
            assertEquals(PdfAVerdict.CANNOT_ASSESS, PdfAPreflight.inspect(bytes).verdict)
        }
        val limit = PdfAPreflight.inspect(ByteArray(PdfAPreflight.MAX_BYTES + 1))
        assertEquals(setOf(PdfAGap.LIMIT), limit.gaps)
    }

    @Test fun looksAtRealActionDictionariesEvenInsideArraysButDoesNotScanPageText() {
        val words = fixture { page -> page.setContents(content("% /S /JavaScript /Launch /ca 0.4\n")) }
        assertEquals(PdfAVerdict.NO_ISSUES_DETECTED, PdfAPreflight.inspect(words).verdict)
        for (action in listOf("JavaScript", "Launch", "Hide", "ImportData", "ResetForm")) {
            val bytes = fixture {
                val child = COSDictionary().apply { setName("S", action) }
                documentCatalog.cosObject.setItem("OpenAction", COSDictionary().apply {
                    setName("S", "GoTo")
                    setItem("Next", COSArray().apply { add(child) })
                })
            }
            assertTrue(action, PdfAIssue.FORBIDDEN_ACTION in PdfAPreflight.inspect(bytes).issues)
        }
    }

    @Test fun outputIntentIsNotRequiredUniversallyButAnEmptyAdvertisedProfileIsFlagged() {
        val bytes = fixture {
            val intent = COSDictionary().apply { setName("S", "GTS_PDFA1") }
            val stream = PDStream(this)
            intent.setItem("DestOutputProfile", stream)
            documentCatalog.cosObject.setItem("OutputIntents", COSArray().apply { add(intent) })
        }
        assertTrue(PdfAIssue.OUTPUT_PROFILE in PdfAPreflight.inspect(bytes).issues)
    }

    @Test fun seededAlphaValuesAreProfileSensitiveAndDoNotLeakBetweenCalls() {
        val rng = Random(18_051)
        repeat(96) {
            val first = rng.nextBoolean()
            val alpha = if (rng.nextBoolean()) 1f else rng.nextInt(0, 100) / 100f
            val key = if (rng.nextBoolean()) "ca" else "CA"
            val bytes = fixture(if (first) xmp() else partTwo) { page ->
                val state = COSDictionary().apply { setFloat(key, alpha) }
                page.cosObject.setItem("Resources", COSDictionary().apply {
                    setItem("ExtGState", COSDictionary().apply { setItem("A", state) })
                })
                page.setContents(content("/A gs 1 2 3 4 re f\n"))
            }
            val report = PdfAPreflight.inspect(bytes)
            assertEquals(report.toString(), first && alpha < 1f, PdfAIssue.A1_TRANSPARENCY in report.issues)
            if (!first && alpha < 1f) assertTrue(PdfAGap.BLENDING_SPACE in report.gaps)
        }
    }

    @Test fun groupWithBlendingSpaceIsAllowedInA2ButNotA1() {
        for ((id, first) in listOf(xmp() to true, partTwo to false)) {
            val bytes = fixture(id) { page ->
                page.cosObject.setItem("Group", COSDictionary().apply {
                    setName("S", "Transparency")
                    setName("CS", "DeviceRGB")
                })
            }
            val report = PdfAPreflight.inspect(bytes)
            assertEquals(first, PdfAIssue.A1_TRANSPARENCY in report.issues)
            assertTrue(report.toString(), report.gaps.isEmpty())
        }
    }

    @Test fun softMaskAndBlendModeCheckedWithoutMisreadingNoneOrNormal() {
        for ((key, name, fails) in listOf(
            Triple("BM", "Multiply", true),
            Triple("BM", "Normal", false),
            Triple("BM", "Compatible", false),
            Triple("SMask", "None", false),
            Triple("SMask", "Mask", true),
        )) {
            val bytes = fixture { page ->
                val state = COSDictionary().apply { setName(key, name) }
                page.cosObject.setItem("Resources", COSDictionary().apply {
                    setItem("ExtGState", COSDictionary().apply { setItem("A", state) })
                })
            }
            val report = PdfAPreflight.inspect(bytes)
            assertEquals(report.toString(), fails, PdfAIssue.A1_TRANSPARENCY in report.issues)
        }
    }
}
