package dev.junta.firmamobile.shareintake

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.util.Locale
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageOutputStream
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTypeTest {
    private val view = ShareRequest(VIEW, "*/*", true, dataUri = FIRST)

    @Test
    fun actualImageAndDetachedSignatureBytesHaveDistinctRoutes() {
        val vectors = listOf(
            Triple(ShareKind.PNG, "Escáner.PNG", image("png")),
            Triple(ShareKind.JPEG, "Escáner.JPEG", image("jpeg")),
            Triple(ShareKind.CMS, "Acta.pdf.csig", signedCms()),
        )
        for ((kind, name, content) in vectors) {
            val claim = ShareMetadata(name, kind.mime.uppercase(Locale.ROOT))
            val input = LocalShares({ claim }, { content.inputStream() })
            val doc = review(planShare(view, input)).single()
            assertEquals(kind, doc.kind)
            val route = if (kind == ShareKind.CMS) ShareRoute.VERIFY_SIGNATURE else ShareRoute.PREPARE_SCAN
            assertEquals(route, kind.route)
            assertArrayEquals(content, doc.readConfirmed(input))
            input.metadata = { ShareMetadata(null, PDF) }
            rejects(ShareIssue.MIME_MISMATCH, planShare(view, input))
            input.metadata = { ShareMetadata(null, "application/octet-stream") }
            val incomplete = content.copyOf(content.size / 2)
            incomplete[incomplete.lastIndex] = 1
            input.stream = { incomplete.inputStream() }
            rejects(ShareIssue.UNKNOWN_FORMAT, planShare(view, input))
        }
    }

    @Test
    fun inspectEachItemNotJustTheBatchTypeOrFileExtension() {
        val batch = ShareRequest(MULTIPLE, "*/*", true, streams = listOf(FIRST, SECOND))
        val png = image("png")
        val input = LocalShares(
            { uri -> if (uri == FIRST) ShareMetadata("Recurso", PDF) else ShareMetadata(null, "image/*") },
            { uri -> if (uri == FIRST) pdf().inputStream() else png.inputStream() },
        )
        val plan = planShare(batch, input) as SharePlan.Review
        assertEquals(pdf().size + png.size, plan.totalBytes)
        assertEquals(listOf("Recurso.pdf", "documento.png"), plan.documents.map { it.name })
        val wrongGroup = ShareRequest(MULTIPLE, PDF, true, streams = listOf(FIRST, SECOND))
        rejects(ShareIssue.MIME_MISMATCH, planShare(wrongGroup, input))
        input.metadata = { ShareMetadata("Recurso.pdf", "application/octet-stream") }
        rejects(ShareIssue.MIME_MISMATCH, planShare(batch, input))
    }

    @Test
    fun doNotChooseBetweenDisagreeingClaimsOrTrustIncompleteMagic() {
        val input = LocalShares()
        for (mime in listOf("text/html", "image/*", "application/pdf; foo=1", "", "application/pdf\r")) {
            rejects(ShareIssue.MIME_MISMATCH, planShare(ShareRequest(SEND, mime, true, streams = listOf(FIRST)), input))
        }
        assertTrue(input.opened.isEmpty())
        for (bytes in listOf("PDF", "%PDF-1.7", "just a note", "junk" + pdf().decodeToString())) {
            input.stream = { bytes.byteInputStream() }
            rejects(ShareIssue.UNKNOWN_FORMAT, planShare(view, input))
        }
    }

    @Test
    fun noPathsHiddenExtensionsOrBidiEvenAfterCompatibilityNormalization() {
        val input = LocalShares()
        for (name in listOf(
            "../acta.pdf", "/tmp/acta.pdf", "x\\acta.pdf", ".pdf", "nº\u202E.PDF", "a\u0000.pdf",
            "a.exe.pdf", "a..pdf", "\uFF0E\uFF0E\uFF0Facta.pdf", "C:acta.pdf", "CON.pdf", "a%2fb.pdf",
            "\ninforme.pdf", " ".repeat(12), "a".repeat(1025),
        )) {
            input.metadata = { ShareMetadata(name, PDF) }
            rejects(ShareIssue.UNSAFE_NAME, planShare(view, input))
        }
    }

    @Test
    fun boundUtf8AndDisambiguateNamesAfterNormalization() {
        val batch = ShareRequest(MULTIPLE, PDF, true, streams = listOf(FIRST, SECOND))
        val input = LocalShares(metadata = { uri ->
            val name = if (uri == FIRST) "  Resolucio\u0301n.PDF" else "RESOLUCIÓN.pdf"
            ShareMetadata(name, PDF)
        })
        val names = review(planShare(batch, input)).map { it.name }
        assertEquals(listOf("Resolución.pdf", "RESOLUCIÓN (1).pdf"), names)
        input.metadata = { ShareMetadata("é".repeat(400) + ".pdf", null) }
        val longNames = review(planShare(batch, input)).map { it.name }
        assertEquals(2, longNames.distinct().size)
        assertTrue(longNames.all { it.toByteArray().size <= 180 && it.endsWith(".pdf") })
    }

    private fun image(type: String): ByteArray {
        val image = BufferedImage(9, 11, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(output).use { assertTrue(ImageIO.write(image, type, it)) }
        return output.toByteArray()
    }

    private fun signedCms(): ByteArray {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keys.private)
        val provider = JcaDigestCalculatorProviderBuilder().build()
        val generator = CMSSignedDataGenerator()
        generator.addSignerInfoGenerator(JcaSignerInfoGeneratorBuilder(provider).build(signer, byteArrayOf(1)))
        return generator.generate(CMSProcessableByteArray(pdf()), false).encoded
    }
}
