package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.nio.charset.Charset
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Calendar
import java.util.TimeZone
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave15PadesVisibleStampPropertyTest {
    private val instant = Instant.parse("2028-02-29T22:45:39Z")
    private val date = "29/02/2028 22:45 UTC"
    private val rotations = listOf(0, 90, 180, 270)
    private val winAnsi = Charset.forName("windows-1252")
    private val textOperator = Regex("""BT /F1 ([\d.]+) Tf 1 0 0 1 ([\d.]+) ([\d.]+) Tm <([0-9A-F]+)> Tj ET""")
    private data class Line(val size: Float, val x: Float, val y: Float, val text: String)

    @Test fun seededPrintedBoundsNeverStretchOrClipTextOnOffsetRotatedPages() {
        val random = Random(15_200_062)
        PDDocument().use { doc ->
            repeat(320) { sample ->
                val rotation = rotations[sample % rotations.size]
                val ox = random.nextInt(0, 90)
                val oy = random.nextInt(0, 90)
                val pw = random.nextInt(530, 1150)
                val ph = random.nextInt(520, 850)
                val page = PDPage(PDRectangle(ox.toFloat(), oy.toFloat(), pw.toFloat(), ph.toFloat()))
                page.rotation = rotation
                page.cropBox = PDRectangle((ox + 2).toFloat(), (oy + 2).toFloat(),
                    (pw - 4).toFloat(), (ph - 4).toFloat())
                val sideways = rotation == 90 || rotation == 270
                val h = random.nextInt(24, 81)
                val w = random.nextInt(maxOf(100, h * 2), minOf(480, h * 8) + 1)
                val x = (if (sideways) oy else ox) + random.nextInt(3, (if (sideways) ph else pw) - w - 2)
                val y = (if (sideways) ox else oy) + random.nextInt(3, (if (sideways) pw else ph) - h - 2)
                val place = NativePadesVisiblePlacement(1, x, y, x + w, y + h)
                val geom = NativePadesGeometry.resolve(page, 0, place)
                assertTrue(geom.rect.inside(NativePadesRect.from(page.cropBox)))
                val name = List(random.nextInt(1, 12)) { listOf("Ángel", "Muñoz", "Güell", "Pérez").random(random) }
                    .joinToString(" ")
                val stream = NativePadesStamp.appearance(doc, geom, NativePadesCaption(name, instant))
                assertEquals(w.toFloat(), stream.bBox.width, 0f)
                assertEquals(h.toFloat(), stream.bBox.height, 0f)
                val matrix = (stream.cosObject.getDictionaryObject(COSName.MATRIX) as COSArray).toFloatArray()
                assertPrintedSize(geom, w, h, matrix)
                val lines = readLines(stream)
                assertEquals(date, lines.last().text)
                assertTrue(lines.dropLast(1).joinToString(" ") { it.text } in setOf(name, "Firma digital"))
                for (line in lines) {
                    assertTrue(line.size in 7.5f..12f)
                    assertTrue(line.x >= 0f && line.x + line.text.length * line.size * 0.6f <= w)
                    assertTrue(line.y - line.size * 0.22f >= 0 && line.y + line.size * 0.81f <= h)
                }
            }
        }
    }

    @Test fun spanishNameIsUnchangedByPdfDelimitersAndWrappedAtWordBoundaries() {
        val owner = "María José Güell (Pérez) \\ Muñoz áéíóúñüç¡¿"
        PDDocument().use { doc ->
            val geom = NativePadesGeometry(0, 0, NativePadesRect(0f, 0f, 180f, 80f))
            val stream = NativePadesStamp.appearance(doc, geom, NativePadesCaption("$owner - NIF 00000000T", instant))
            val lines = readLines(stream)
            assertTrue(lines.size >= 3)
            assertEquals(owner, lines.dropLast(1).joinToString(" ") { it.text })
            assertEquals(date, lines.last().text)
        }
    }

    @Test fun minimalPlacementUsesReadableFallbackAndIgnoresUntrustedPdfName() {
        PDDocument().use { doc ->
            doc.addPage(PDPage(PDRectangle(200f, 120f)))
            val signature = PDSignature().apply {
                name = "Not from a certificate"
                signDate = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                    timeInMillis = instant.toEpochMilli()
                }
            }
            val place = NativePadesVisiblePlacement(1, 10, 10, 110, 34)
            SignatureOptions().use { options -> NativePadesVisibleWidget.addSignature(doc, signature, options, place) }
            val widget = doc.signatureFields.single().widgets.single()
            val lines = readLines(widget.appearance.normalAppearance.appearanceStream)
            assertEquals(listOf("Firma digital", date), lines.map { it.text })
            assertTrue(NativePadesVisibleWidget.matches(doc, signature, place))
            signature.signDate = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = instant.plusSeconds(3600).toEpochMilli()
            }
            assertFalse(NativePadesVisibleWidget.matches(doc, signature, place))
        }
    }

    @Test fun onlyTheExplicitlySuppliedCertificateCanNameTheSigner() {
        val cert = syntheticEcIdentity().certificate
        PDDocument().use { doc ->
            doc.addPage(PDPage(PDRectangle(340f, 180f)))
            val signature = PDSignature().apply { name = "Unverified PDF label" }
            val place = NativePadesVisiblePlacement(1, 10, 10, 310, 90)
            SignatureOptions().use { options ->
                NativePadesVisibleWidget.addSignature(doc, signature, options, place, cert)
            }
            val widget = doc.signatureFields.single().widgets.single()
            val lines = readLines(widget.appearance.normalAppearance.appearanceStream)
            assertEquals("Synthetic EC Engine", lines.single().text)
            assertTrue(NativePadesVisibleWidget.matches(doc, signature, place, cert))
            assertFalse(NativePadesVisibleWidget.matches(doc, signature, place))
        }
    }

    @Test fun engineSignsAndVerifiesVisibleCertificateOwnerInSavedPdf() {
        val identity = syntheticEcIdentity()
        val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val engine = NativePadesEngine(clock = clock)
        val original = nativePadesFixture()
        val placement = NativePadesVisiblePlacement(1, 10, 10, 280, 90)
        val options = NativePadesOptions(visiblePlacement = placement)
        val algorithm = SigningAlgorithm.SHA256_WITH_ECDSA
        val result = engine.sign(original, identity, algorithm, options)
        assertTrue(result.toString(), result is LocalSignatureResult.Success)
        (result as LocalSignatureResult.Success).signature.use { signature ->
            signature.withBytes { signed ->
                assertTrue(engine.verify(signed, original, identity.certificate, algorithm, options))
                PDDocument.load(signed).use { doc ->
                    val widget = doc.signatureFields.single().widgets.single()
                    val lines = readLines(widget.appearance.normalAppearance.appearanceStream)
                    assertEquals("Synthetic EC Engine", lines.dropLast(1).joinToString(" ") { it.text })
                    assertTrue(NativePadesVisibleWidget.matches(doc, doc.signatureDictionaries.single(),
                        placement, identity.certificate))
                    assertFalse(NativePadesVisibleWidget.matches(doc, doc.signatureDictionaries.single(), placement))
                }
            }
        }
    }

    @Test fun overflowingSizesAndRequestsOutsideTheCropAreNotSilentlyRelocated() {
        assertFalse(NativePadesRect(-Float.MAX_VALUE, 0f, Float.MAX_VALUE, 10f).valid())
        val page = PDPage(PDRectangle(320f, 200f)).apply { cropBox = PDRectangle(20f, 20f, 280f, 160f) }
        for (rotation in rotations) {
            page.rotation = rotation
            val outside = NativePadesVisiblePlacement(1, 0, 0, 100, 24)
            assertTrue(runCatching { NativePadesGeometry.resolve(page, 0, outside) }.isFailure)
        }
    }

    private fun readLines(stream: PDAppearanceStream): List<Line> {
        val body = stream.cosObject.createInputStream().bufferedReader(Charsets.US_ASCII).use { it.readText() }
        return textOperator.findAll(body).map { m ->
            val bytes = m.groupValues[4].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            Line(m.groupValues[1].toFloat(), m.groupValues[2].toFloat(), m.groupValues[3].toFloat(),
                bytes.toString(winAnsi))
        }.toList()
    }

    private fun assertPrintedSize(geom: NativePadesGeometry, w: Int, h: Int, m: FloatArray) {
        val corners = listOf(0 to 0, w to 0, 0 to h, w to h)
        val xs = corners.map { (x, y) -> m[0] * x + m[2] * y + m[4] }
        val ys = corners.map { (x, y) -> m[1] * x + m[3] * y + m[5] }
        assertEquals(0f, xs.min(), 0f)
        assertEquals(0f, ys.min(), 0f)
        assertEquals(geom.rect.width, xs.max(), 0f)
        assertEquals(geom.rect.height, ys.max(), 0f)
    }
}
