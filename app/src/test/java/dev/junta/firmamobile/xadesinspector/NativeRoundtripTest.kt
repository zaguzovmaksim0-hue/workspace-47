package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativeXadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesOptions
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.certificate.certificateSummary
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRoundtripTest {
    @Test
    fun everyPackagingProducedByFirmaMobileCanBeReviewedOffline() {
        val sample = SignedXmlFixture.rsa
        val leaf = sample.certificate
        val identity = UnlockedIdentity(sample.keys.private, leaf, listOf(leaf), certificateSummary(leaf))
        val engine = NativeXadesEngine(Clock.fixed(Instant.ofEpochSecond(1_735_689_600), ZoneOffset.UTC))
        val document = "<solicitud>Declaración</solicitud>".toByteArray()
        for (kind in NativeXadesPackaging.entries) {
            val options = NativeXadesOptions(kind, "application/xml", null)
            val signed = engine.sign(document, identity, SigningAlgorithm.SHA256_WITH_RSA, options)
            assertTrue(kind.name, signed is LocalSignatureResult.Success)
            val original = document.takeIf { kind == NativeXadesPackaging.EXTERNALLY_DETACHED }
            val report = (signed as LocalSignatureResult.Success).signature.use { signature ->
                signature.withBytes { XadesInspector.inspect(it, original).signatures.single() }
            }
            assertEquals(kind.name, 3, report.references.size)
            assertTrue(kind.name, report.signedDataIntact)
            assertEquals(kind == NativeXadesPackaging.ENVELOPED, report.coversDocument)
            assertEquals(false, report.evidence?.signingCertificateV2)
            assertEquals(XadesPolicy.IMPLIED, report.evidence?.policy)
        }
    }
}
