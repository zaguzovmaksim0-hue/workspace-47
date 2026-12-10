package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NativePadesWidgetHistoryTest {
    private val fit = COSName.getPDFName("Fit")
    private val xyz = COSName.getPDFName("XYZ")
    private val goTo = COSName.getPDFName("GoTo")
    private val uri = COSName.getPDFName("URI")

    @Test fun visibleSigningPreservesExplicitInternalDestinationsOnTheSignedPage() {
        val original = PDDocument().use { document ->
            repeat(2) { document.addPage(PDPage(PDRectangle(300f, 200f))) }
            addLink(document.getPage(1), document.getPage(1), false)
            addLink(document.getPage(1), document.getPage(1), true)
            ByteArrayOutputStream().use { out -> document.save(out); out.toByteArray() }
        }
        val before = PDDocument.load(original).use { NativePadesWidgetHistory.capture(it) }
        val key = nonExportableSyntheticIdentity()
        val engine = NativePadesEngine(clock = Clock.fixed(
            key.identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC))
        val options = NativePadesOptions(visiblePlacement = NativePadesVisiblePlacement(2, 20, 30, 180, 90))
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        val result = engine.sign(original, key.identity, algorithm, options)
        assertTrue(result.toString(), result is LocalSignatureResult.Success)
        (result as LocalSignatureResult.Success).signature.use { signature ->
            signature.withBytes { signed ->
                assertArrayEquals(original, signed.copyOf(original.size))
                assertTrue(engine.verify(signed, original, key.identity.certificate, algorithm, options))
                PDDocument.load(signed).use { document ->
                    val page = document.getPage(1)
                    val links = page.annotations.filterIsInstance<PDAnnotationLink>()
                    assertEquals(2, links.size)
                    assertEquals(3, page.annotations.size)
                    for ((index, link) in links.withIndex()) {
                        val destination = destination(link, index == 1)
                        assertSame(page.cosObject, destination.getObject(0))
                        assertEquals(fit, destination.getObject(1))
                        assertEquals(20f, link.rectangle.width)
                    }
                    assertEquals(before, NativePadesWidgetHistory.capture(document, document.signatureDictionaries.single()))
                }
            }
        }
        assertEquals(0, key.encodedReads.get())
    }

    @Test fun seededPageNavigationIsStableButDestinationAndAnnotationTamperingIsDetected() {
        val random = Random(673_2026)
        repeat(64) {
            PDDocument().use { document ->
                val count = random.nextInt(2, 7)
                repeat(count) { document.addPage(PDPage(PDRectangle(300f, 200f))) }
                val links = (0 until count).map { index ->
                    val page = document.getPage(index)
                    val target = document.getPage(random.nextInt(count))
                    val direct = addLink(page, target, false)
                    val action = addLink(page, target, true)
                    // Exercise nested /P and /Parent references independently of root navigation exclusions.
                    action.cosObject.setItem(COSName.getPDFName("NavigationFixture"), COSDictionary().apply {
                        setItem(COSName.P, target.cosObject)
                        setItem(COSName.PARENT, target.cosObject.getItem(COSName.PARENT))
                    })
                    direct to action
                }
                val webLink = PDAnnotationLink().apply { rectangle = PDRectangle(60f, 120f, 20f, 20f) }
                val webAction = COSDictionary().apply {
                    setItem(COSName.S, uri)
                    setString(uri, "https://example.invalid/original")
                }
                webLink.cosObject.setItem(COSName.A, webAction)
                document.getPage(random.nextInt(count)).annotations.add(webLink)
                val before = NativePadesWidgetHistory.capture(document)
                val signature = PDSignature()
                SignatureOptions().use { options ->
                    val placement = NativePadesVisiblePlacement(random.nextInt(1, count + 1), 20, 30, 180, 90)
                    NativePadesVisibleWidget.addSignature(document, signature, options, placement)
                }
                fun snapshot() = NativePadesWidgetHistory.capture(document, signature)
                assertEquals(before, snapshot())
                val (direct, action) = links[random.nextInt(count)]
                for ((link, viaAction) in listOf(direct to false, action to true)) {
                    val destination = destination(link, viaAction)
                    val oldPage = destination.get(0)
                    val oldIndex = (0 until count).single { document.getPage(it).cosObject === destination.getObject(0) }
                    destination.set(0, document.getPage((oldIndex + 1) % count).cosObject)
                    assertNotEquals("target page", before, snapshot())
                    destination.set(0, oldPage)
                    destination.set(1, xyz)
                    assertNotEquals("destination mode", before, snapshot())
                    destination.set(1, fit)
                    val rect = link.rectangle
                    link.rectangle = PDRectangle(25f, 120f, 21f, 20f)
                    assertNotEquals("rectangle", before, snapshot())
                    link.rectangle = rect
                    assertEquals(before, snapshot())
                }
                webAction.setString(uri, "https://example.invalid/changed")
                assertNotEquals("URI", before, snapshot())
                webAction.setString(uri, "https://example.invalid/original")
                assertEquals(before, snapshot())
            }
        }
    }

    @Test fun orphanedPageAndPageTreeDoNotTraverseMutableAnnotations() {
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(300f, 200f))
            document.addPage(page)
            val orphan = PDPage(PDRectangle(300f, 200f))
            val link = addLink(page, orphan, false)
            val tree = COSDictionary().apply {
                setItem(COSName.TYPE, COSName.PAGES)
                setItem(COSName.KIDS, COSArray().apply { add(orphan.cosObject) })
            }
            orphan.cosObject.setItem(COSName.PARENT, tree)
            link.cosObject.setItem(COSName.getPDFName("TreeFixture"), tree)
            val before = NativePadesWidgetHistory.capture(document)
            addLink(orphan, page, false)
            assertEquals(before, NativePadesWidgetHistory.capture(document))
            destination(link, false).set(1, xyz)
            assertNotEquals(before, NativePadesWidgetHistory.capture(document))
        }
    }

    @Test fun boundedStreamHashMatchesSha256AndAbortsImmediatelyPastLimit() {
        val sample = ByteArray(20_000) { (it % 251).toByte() }
        val expected = MessageDigest.getInstance("SHA-256").digest(sample)
            .joinToString("") { "%02x".format(it) }
        assertEquals(
            expected,
            NativePadesWidgetHistory.hashBoundedStream(ByteArrayInputStream(sample), sample.size),
        )

        var bytesRead = 0L
        val hugeStream = object : InputStream() {
            private val limit = 1L shl 30
            override fun read(): Int = if (bytesRead++ < limit) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (bytesRead >= limit) return -1
                val count = minOf(len.toLong(), limit - bytesRead).toInt()
                b.fill(0, off, off + count)
                bytesRead += count
                return count
            }
        }
        val maxBytes = 20_000
        val error = runCatching {
            NativePadesWidgetHistory.hashBoundedStream(hugeStream, maxBytes)
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue("Expected early abort, read $bytesRead bytes", bytesRead <= maxBytes + 8 * 1024)
    }

    private fun addLink(page: PDPage, target: PDPage, viaAction: Boolean): PDAnnotationLink {
        val link = PDAnnotationLink().apply { rectangle = PDRectangle(25f, 120f, 20f, 20f) }
        val destination = COSArray().apply { add(target.cosObject); add(fit) }
        if (viaAction) {
            link.cosObject.setItem(COSName.A, COSDictionary().apply {
                setItem(COSName.S, goTo)
                setItem(COSName.D, destination)
            })
        } else link.cosObject.setItem(COSName.DEST, destination)
        page.annotations.add(link)
        return link
    }

    private fun destination(link: PDAnnotationLink, viaAction: Boolean): COSArray {
        val container = if (viaAction) link.cosObject.getDictionaryObject(COSName.A) as COSDictionary else link.cosObject
        return container.getDictionaryObject(if (viaAction) COSName.D else COSName.DEST) as COSArray
    }
}
