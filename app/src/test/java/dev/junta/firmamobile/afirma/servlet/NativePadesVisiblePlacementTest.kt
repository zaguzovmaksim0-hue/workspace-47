package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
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
            val left = random.nextInt(0, 120)
            val bottom = random.nextInt(0, 140)
            val right = left + random.nextInt(100, 181)
            val top = bottom + random.nextInt(25, 51)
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

    @Test fun visiblePlacementSupportsAllApprovedEcCurves() {
        val algorithms = mapOf(
            "secp256r1" to SigningAlgorithm.SHA256_WITH_ECDSA,
            "secp384r1" to SigningAlgorithm.SHA384_WITH_ECDSA,
            "secp521r1" to SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for ((curve, algorithm) in algorithms) {
            val identity = syntheticEcIdentity(curve)
            val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
            val engine = NativePadesEngine(clock = clock)
            val original = multiPagePdf()
            val options = NativePadesOptions(visiblePlacement = NativePadesVisiblePlacement(2, 20, 30, 180, 90))
            val result = engine.sign(original, identity, algorithm, options)
            assertTrue(result.toString(), result is LocalSignatureResult.Success)
            (result as LocalSignatureResult.Success).signature.use { signature ->
                signature.withBytes { signed ->
                    assertArrayEquals(original, signed.copyOf(original.size))
                    assertTrue(engine.verify(signed, original, identity.certificate, algorithm, options))
                    assertFalse(engine.verify(signed, original, identity.certificate, algorithm))
                    assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(signed).status)
                }
            }
        }
    }

    @Test fun documentBoundsAndWrongPageRejectBeforeSigning() {
        val original = multiPagePdf()
        val identity = nonExportableSyntheticIdentity()
        val engine = NativePadesEngine()
        for (properties in listOf(properties(3, 10, 10, 150, 60), properties(2, 10, 10, 301, 100),
            properties(1, 10, 160, 150, 201))) {
            val options = checkNotNull(NativePadesOptions.parse(properties))
            assertNull(NativePadesVisibleWidget.validate(original, checkNotNull(options.visiblePlacement)))
            val result = engine.sign(original, identity.identity, SigningAlgorithm.SHA256_WITH_RSA, options)
            assertTrue(result is LocalSignatureResult.Failure)
        }
        assertEquals(0, identity.encodedReads.get())
    }

    @Test fun rotatedAsymmetricGeometryAndOffsetBoxes() {
        val expected = mapOf(
            0 to NativePadesRect(40f, 60f, 160f, 100f),
            90 to NativePadesRect(250f, 50f, 290f, 170f),
            180 to NativePadesRect(180f, 190f, 300f, 230f),
            270 to NativePadesRect(50f, 120f, 90f, 240f),
        )
        for ((rotation, rect) in expected) {
            val page = PDPage(PDRectangle(20f, 30f, 300f, 230f))
            page.cropBox = PDRectangle(25f, 35f, 290f, 220f)
            page.rotation = rotation
            val sideways = rotation == 90 || rotation == 270
            val x = if (sideways) 50 else 40
            val y = if (sideways) 50 else 60
            val placement = NativePadesVisiblePlacement(1, x, y, x + 120, y + 40)
            assertEquals(rotation.toString(), rect, NativePadesGeometry.resolve(page, 0, placement).rect)
        }
    }

    @Test fun mixedCosignAndOverlapRegression() {
        val identity = nonExportableSyntheticIdentity()
        val clock = Clock.fixed(identity.identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val engine = NativePadesEngine(clock = clock)
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        val first = NativePadesOptions(visiblePlacement = NativePadesVisiblePlacement(1, 10, 10, 130, 50))
        val second = NativePadesOptions(visiblePlacement = NativePadesVisiblePlacement(1, 150, 10, 280, 50))
        val otherPage = second.copy(visiblePlacement = second.visiblePlacement!!.copy(page = 2))
        val invisible = NativePadesOptions()
        for ((a, b) in listOf(first to second, invisible to first, first to invisible, first to otherPage)) {
            val source = multiPagePdf(withAnnotation = true)
            fun sign(pdf: ByteArray, options: NativePadesOptions, coSign: Boolean): ByteArray {
                val result = engine.sign(pdf, identity.identity, algorithm, options, coSign)
                assertTrue(result.toString(), result is LocalSignatureResult.Success)
                return (result as LocalSignatureResult.Success).signature.use { it.withBytes { bytes -> bytes.copyOf() } }
            }
            val one = sign(source, a, false)
            val two = sign(one, b, true)
            assertArrayEquals(source, one.copyOf(source.size))
            assertArrayEquals(one, two.copyOf(one.size))
            assertTrue(engine.verify(two, one, identity.identity.certificate, algorithm, b))
            val verified = OfflinePadesVerifier.verify(two)
            assertEquals(OfflineCmsStatus.VERIFIED, verified.status)
            assertEquals(2, verified.verifiedSigners)
            if (a == first) {
                assertNull(NativePadesVisibleWidget.validate(one, first.visiblePlacement!!))
                assertTrue(engine.sign(one, identity.identity, algorithm, first, true) is LocalSignatureResult.Failure)
            }
        }
        assertEquals(0, identity.encodedReads.get())
    }

    @Test fun aliasArraysAreSeparatedBeforeAppending() {
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(300f, 200f))
            document.addPage(page)
            val form = com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm(document)
            document.documentCatalog.acroForm = form
            val array = com.tom_roush.pdfbox.cos.COSArray()
            form.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.FIELDS, array)
            page.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.ANNOTS, array)
            val signature = com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature()
            com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions().use { options ->
                NativePadesVisibleWidget.addSignature(document, signature, options,
                    NativePadesVisiblePlacement(1, 20, 30, 180, 90))
                assertEquals(1, document.signatureFields.size)
                assertEquals(1, page.annotations.size)
                assertFalse(form.cosObject.getDictionaryObject(com.tom_roush.pdfbox.cos.COSName.FIELDS) ===
                    page.cosObject.getDictionaryObject(com.tom_roush.pdfbox.cos.COSName.ANNOTS))
            }
        }
    }

    @Test fun persistedAliasAndRotatedPdfSigning() {
        val identity = nonExportableSyntheticIdentity()
        val clock = Clock.fixed(identity.identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val engine = NativePadesEngine(clock = clock)
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        for (rotation in listOf(0, 90, 180, 270)) {
            val original = aliasPdf(rotation)
            val placement = NativePadesVisiblePlacement(1, 50, 60, 170, 100)
            val options = NativePadesOptions(visiblePlacement = placement)
            PDDocument.load(original).use { doc ->
                val catalog = doc.documentCatalog.cosObject
                val form = catalog.getDictionaryObject(com.tom_roush.pdfbox.cos.COSName.ACRO_FORM)
                    as com.tom_roush.pdfbox.cos.COSDictionary
                assertTrue(form.getDictionaryObject(com.tom_roush.pdfbox.cos.COSName.FIELDS) ===
                    doc.getPage(0).cosObject.getDictionaryObject(com.tom_roush.pdfbox.cos.COSName.ANNOTS))
            }
            val result = engine.sign(original, identity.identity, algorithm, options)
            assertTrue("rotation $rotation: $result", result is LocalSignatureResult.Success)
            (result as LocalSignatureResult.Success).signature.use { signature ->
                signature.withBytes { signed ->
                    assertArrayEquals(original, signed.copyOf(original.size))
                    assertTrue(engine.verify(signed, original, identity.identity.certificate, algorithm, options))
                    assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(signed).status)
                    PDDocument.load(signed).use { doc ->
                        assertEquals(1, doc.signatureFields.size)
                        assertEquals(1, doc.getPage(0).annotations.size)
                        val widget = doc.signatureFields.single().widgets.single()
                        assertEquals(NativePadesGeometry.resolve(doc.getPage(0), 0, placement).rect,
                            NativePadesRect.from(widget.rectangle))
                    }
                }
            }
        }
        assertEquals(0, identity.encodedReads.get())
    }

    private fun aliasPdf(rotation: Int): ByteArray {
        val bodies = listOf(
            "<< /Type /Catalog /Pages 2 0 R /AcroForm 4 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [20 30 320 260] /Rotate $rotation /Annots 5 0 R >>",
            "<< /Fields 5 0 R >>", "[]",
        )
        val output = ByteArrayOutputStream()
        fun put(text: String) { output.write(text.toByteArray(Charsets.US_ASCII)) }
        put("%PDF-1.4\n")
        val offsets = bodies.mapIndexed { i, body ->
            val offset = output.size()
            put((i + 1).toString() + " 0 obj\n$body\nendobj\n")
            offset
        }
        val xref = output.size()
        put("xref\n0 6\n0000000000 65535 f \n")
        for (offset in offsets) put("%010d 00000 n \n".format(java.util.Locale.ROOT, offset))
        put("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return output.toByteArray()
    }

    @Test fun legibilityAndUserUnitFailClosed() {
        for (invalid in listOf(properties(1, 10, 10, 22, 22), properties(1, 10, 10, 150, 20),
            properties(1, 10, 10, 150, 150), properties(1, 10, 10, 600, 60))) {
            assertNull(NativePadesOptions.parse(invalid))
        }
        val placement = NativePadesVisiblePlacement(1, 20, 30, 180, 90)
        val page = PDPage(PDRectangle(300f, 200f))
        page.cosObject.setFloat(com.tom_roush.pdfbox.cos.COSName.getPDFName("UserUnit"), 2f)
        assertTrue(runCatching { NativePadesGeometry.resolve(page, 0, placement) }.isFailure)
        page.cosObject.setFloat(com.tom_roush.pdfbox.cos.COSName.getPDFName("UserUnit"), 1f)
        page.mediaBox = PDRectangle(-10f, 0f, 300f, 200f)
        assertTrue(runCatching { NativePadesGeometry.resolve(page, 0, placement) }.isFailure)
        page.mediaBox = PDRectangle(300f, 200f)
        page.cropBox = PDRectangle(-5f, 0f, 300f, 200f)
        assertTrue(runCatching { NativePadesGeometry.resolve(page, 0, placement) }.isFailure)
        page.cropBox = PDRectangle(300f, 200f)
        page.cosObject.setInt(com.tom_roush.pdfbox.cos.COSName.ROTATE, 45)
        assertTrue(runCatching { NativePadesGeometry.resolve(page, 0, placement) }.isFailure)
    }

    private fun multiPagePdf(withAnnotation: Boolean = false): ByteArray = PDDocument().use { document ->
        repeat(2) { document.addPage(PDPage(PDRectangle(300f, 200f))) }
        if (withAnnotation) {
            val annotation = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText()
            annotation.rectangle = PDRectangle(25f, 120f, 20f, 20f)
            annotation.contents = "Existing independent annotation"
            document.getPage(0).annotations.add(annotation)
        }
        ByteArrayOutputStream().use { out -> document.save(out); out.toByteArray() }
    }

    private fun properties(page: Int, left: Int, bottom: Int, right: Int, top: Int): Map<String, String> =
        coordinates.zip(listOf(left, bottom, right, top).map(Int::toString)).toMap() +
            ("signaturePage" to page.toString())

    private val coordinates = listOf("signaturePositionOnPageLowerLeftX", "signaturePositionOnPageLowerLeftY",
        "signaturePositionOnPageUpperRightX", "signaturePositionOnPageUpperRightY")
}
