package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePadesVisiblePlacementTest {
    @Test fun seededStrictCoordinatesAndPageResolution() {
        val random = Random(47_1208)
        repeat(600) { index ->
            val left = random.nextInt(0, 250)
            val bottom = random.nextInt(0, 150)
            val right = random.nextInt(left + 12, 301)
            val top = random.nextInt(bottom + 12, 201)
            val pages = random.nextInt(1, 21)
            val page = if (index % 2 == 0) -1 else random.nextInt(1, pages + 1)
            val properties = properties(page, left, bottom, right, top)
            val placement = checkNotNull(NativePadesOptions.parseWithPolicy(properties)?.visiblePlacement)
            assertEquals(if (page == -1) pages - 1 else page - 1, placement.resolve(pages))
            assertTrue(placement.fits(0f, 0f, 300f, 200f))
            assertFalse(placement.fits(0f, 0f, (right - 1).toFloat(), 200f))
            assertFalse(placement.fits(0f, 0f, 300f, (top - 1).toFloat()))
            assertNull(NativePadesOptions.parse(properties - coordinates[index % coordinates.size]))
            val malformed = listOf("-1", "NaN", "Infinity", "1.5", "1e2", " 12", "14401", "2147483648")
            val invalidCoordinate = coordinates[index % coordinates.size] to malformed[index % malformed.size]
            assertNull(NativePadesOptions.parse(properties + invalidCoordinate))
            assertNull(NativePadesOptions.parse(properties + (coordinates[2] to left.toString())))
            assertNull(NativePadesOptions.parse(properties + (coordinates[3] to (bottom + 1).toString())))
            val badPages = listOf("0", "-2", "all", "1-2", "1,2", "01", "2001")
            assertNull(NativePadesOptions.parse(properties + ("signaturePage" to badPages[index % badPages.size])))
            val outsidePage = properties + ("signaturePage" to (pages + 1).toString())
            val outside = checkNotNull(NativePadesOptions.parse(outsidePage)?.visiblePlacement)
            assertTrue(runCatching { outside.resolve(pages) }.isFailure)
            val controls = listOf('\u0000', '\u001f', '\u007f', '\u202e', '\u2066', '\u200f')
            assertNull(NativePadesOptions.parse(properties + ("layer2Text" to "a${controls[index % controls.size]}b")))
        }
    }

    @Test fun optionalAppearanceInstructionsAndPageOnlyFailClosed() {
        val valid = properties(1, 10, 20, 200, 100)
        for ((key, value) in listOf("signaturePages" to "all", "layer2Text" to "Custom",
            "signatureRotation" to "0", "signatureRotation" to "90")) {
            assertNull(NativePadesOptions.parseWithPolicy(valid + (key to value)))
        }
        assertNull(NativePadesOptions.parse(mapOf("signaturePage" to "1")))
        assertEquals(-1, NativePadesOptions.parse(valid - "signaturePage")?.visiblePlacement?.page)
    }

    @Test fun signedLastPagePreservesBytesAndContainsOnlyTheRequestedWidget() {
        val identity = nonExportableSyntheticIdentity()
        val clock = Clock.fixed(identity.identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val engine = NativePadesEngine(clock = clock)
        val original = multiPagePdf()
        val options = checkNotNull(NativePadesOptions.parse(properties(-1, 20, 30, 180, 90)))
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        assertEquals(2, NativePadesVisibleWidget.validate(original, checkNotNull(options.visiblePlacement)))
        val result = engine.sign(original, identity.identity, algorithm, options)
        assertTrue(result.toString(), result is LocalSignatureResult.Success)
        (result as LocalSignatureResult.Success).signature.use { signature ->
            signature.withBytes { signed ->
                assertArrayEquals(original, signed.copyOf(original.size))
                assertTrue(engine.verify(signed, original, identity.identity.certificate, algorithm, options))
                assertFalse(engine.verify(signed, original, identity.identity.certificate, algorithm))
                assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(signed).status)
                PDDocument.load(signed).use { document ->
                    assertEquals(2, document.numberOfPages)
                    val widget = document.signatureFields.single().widgets.single()
                    assertEquals(listOf(20f, 30f, 180f, 90f), with(widget.rectangle) {
                        listOf(lowerLeftX, lowerLeftY, upperRightX, upperRightY)
                    })
                    assertTrue(document.getPage(0).annotations.isEmpty())
                    assertEquals(widget.cosObject, document.getPage(1).annotations.single().cosObject)
                    assertTrue(widget.isPrinted)
                    assertNotNull(widget.appearance.normalAppearance.appearanceStream)
                }
            }
        }
        assertEquals(0, identity.encodedReads.get())
    }

    @Test fun documentBoundsAndWrongPageRejectBeforeSigning() {
        val original = multiPagePdf()
        val identity = nonExportableSyntheticIdentity()
        val engine = NativePadesEngine()
        for (properties in listOf(properties(3, 10, 10, 100, 100), properties(2, 10, 10, 301, 100),
            properties(1, 10, 10, 100, 201))) {
            val options = checkNotNull(NativePadesOptions.parse(properties))
            assertNull(NativePadesVisibleWidget.validate(original, checkNotNull(options.visiblePlacement)))
            val result = engine.sign(original, identity.identity, SigningAlgorithm.SHA256_WITH_RSA, options)
            assertTrue(result is LocalSignatureResult.Failure)
        }
        assertEquals(0, identity.encodedReads.get())
    }

    private fun multiPagePdf(): ByteArray = PDDocument().use { document ->
        repeat(2) { document.addPage(PDPage(PDRectangle(300f, 200f))) }
        ByteArrayOutputStream().use { out -> document.save(out); out.toByteArray() }
    }

    private fun properties(page: Int, left: Int, bottom: Int, right: Int, top: Int): Map<String, String> =
        coordinates.zip(listOf(left, bottom, right, top).map(Int::toString)).toMap() +
            ("signaturePage" to page.toString())

    private val coordinates = listOf("signaturePositionOnPageLowerLeftX", "signaturePositionOnPageLowerLeftY",
        "signaturePositionOnPageUpperRightX", "signaturePositionOnPageUpperRightY")
}
