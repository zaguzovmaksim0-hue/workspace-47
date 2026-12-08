package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NativePadesPrefixTest {
    @Test fun admittedPdfPrefixesProduceVerifiableBytePreservingSignatures() {
        val identity = freshSyntheticIdentity()
        val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val engine = NativePadesEngine(clock = clock)
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        // Prefix is part of the original file and xref positions are absolute.
        // Include an arbitrary junk prefix, as well as the exact scan boundary.
        for (offset in listOf(0, 1, 7, 1019)) for (format in listOf("AUTO", "PAdES")) {
            val input = nativePadesFixture(ByteArray(offset) { 'x'.code.toByte() })
            assertEquals(AutoFirmaFormatResolver.Format.PADES, AutoFirmaFormatResolver.resolve(input))
            acceptedGeneral("sign", generalFields(input, format)).use { invocation ->
                val payload = invocation.payloadCopy()
                assertArrayEquals(input, payload)
                val options = checkNotNull(invocation.padesOptions)
                val result = engine.sign(payload, identity, algorithm, options)
                assertTrue("offset=$offset format=$format: $result", result is LocalSignatureResult.Success)
                (result as LocalSignatureResult.Success).signature.use { signature ->
                    signature.withBytes { signed ->
                        assertArrayEquals(input, signed.copyOf(input.size))
                        assertTrue(engine.verify(signed, input, identity.certificate, algorithm, options))
                        assertTrue(OfflinePadesVerifier.isPdf(signed))
                        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(signed).status)
                        if (offset > 0) {
                            val tampered = signed.copyOf().also { it[0] = 'y'.code.toByte() }
                            assertFalse(engine.verify(tampered, input, identity.certificate, algorithm, options))
                            assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(tampered).status)
                        }
                    }
                }
            }
        }
    }

    @Test fun seededHeaderBoundaryAgreesAcrossResolverPreviewAndOfflineRouting() {
        val random = Random(0x504446)
        repeat(200) { index ->
            val offset = when (index % 4) {
                0 -> 1019
                1 -> 1020
                else -> random.nextInt(1100)
            }
            val bytes = ByteArray(offset) { ('A'..'Z').random(random).code.toByte() } + "%PDF-1.4".toByteArray()
            val expected = offset <= 1019
            assertEquals(expected, PdfPreviewSource.hasPdfHeaderInPrefix(bytes))
            assertEquals(expected, OfflinePadesVerifier.isPdf(bytes))
            assertEquals(expected, AutoFirmaFormatResolver.resolve(bytes) == AutoFirmaFormatResolver.Format.PADES)
            val query = generalFields(bytes, "PAdES").entries.joinToString("&") {
                "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}"
            }
            val parsed = AfirmaServletInvocationParser.parse("afirma://sign?$query", "https://portal.example/form")
            assertEquals(expected, parsed is AfirmaServletParseResult.Accepted)
            if (parsed is AfirmaServletParseResult.Accepted) parsed.invocation.close()
        }
    }

    @Test fun attachedCmsContainingPdfMarkerRetainsCmsRouting() {
        val identity = freshSyntheticIdentity()
        val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val result = NativeCadesEngine(clock = clock).sign(
            "%PDF-1.7 synthetic attachment".toByteArray(), identity, SigningAlgorithm.SHA256_WITH_RSA, false,
        ) as LocalSignatureResult.Success
        result.signature.use { signature ->
            signature.withBytes { bytes ->
                assertTrue(PdfPreviewSource.hasPdfHeaderInPrefix(bytes))
                assertFalse(OfflinePadesVerifier.isPdf(bytes))
            }
        }
    }
}
