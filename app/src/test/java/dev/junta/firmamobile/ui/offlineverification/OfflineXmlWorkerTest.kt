package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.afirma.servlet.NativeXadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesOptions
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.generalClockFor
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
import dev.junta.firmamobile.signing.XsigSyntheticFixtures
import dev.junta.firmamobile.verification.OfflineCadesFixtures
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifierTest
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineXmlWorkerTest {
    @Test fun routesRealSignaturesByContentNotExtension() = runBlocking {
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPING, "original".toByteArray())
        assertEquals(OfflineVerificationOutcome.VERIFIED, verify(fixture.bytes))
        val bom = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())
        assertEquals(OfflineVerificationOutcome.VERIFIED, verify(bom + fixture.bytes))
        val xml = fixture.bytes.toString(Charsets.UTF_8)
        val at = xml.indexOf("<ds:SignatureValue>") + "<ds:SignatureValue>".length
        assertTrue(at >= "<ds:SignatureValue>".length)
        val random = Random(260706)
        repeat(8) {
            val offset = at + random.nextInt(64)
            val bad = fixture.bytes.copyOf().apply {
                this[offset] = if (this[offset] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte()
            }
            assertEquals(OfflineVerificationOutcome.INVALID, verify(bad))
        }
        assertEquals(OfflineVerificationOutcome.UNSUPPORTED, verify("<unknown/>".toByteArray()))
        assertEquals(OfflineVerificationOutcome.VERIFIED, verify(OfflinePadesVerifierTest.signedPdf()))
        val cades = OfflineCadesFixtures()
        val cms = cades.signed(cades.binding())
        assertEquals(OfflineVerificationOutcome.VERIFIED, verify(cms))
    }

    @Test fun xmlContainingPdfMarkerRetainsXmlRouting() = runBlocking {
        val random = Random(260655)
        repeat(24) {
            val xml = "<root>" + " ".repeat(random.nextInt(512)) + "%PDF-</root>"
            val bytes = xml.toByteArray()
            assertTrue(dev.junta.firmamobile.verification.OfflinePadesVerifier.isPdf(bytes))
            assertEquals(OfflineVerificationOutcome.UNSUPPORTED, verify(bytes))
        }
    }

    @Test fun detachedXmlRequestsOriginal() = runBlocking {
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.EXTERNALLY_DETACHED, "original".toByteArray())
        assertEquals(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED, verify(fixture.bytes))
        assertEquals(OfflineVerificationOutcome.VERIFIED, verify(fixture.bytes, fixture.payload))
        assertEquals(OfflineVerificationOutcome.INVALID, verify(fixture.bytes, "incorrect".toByteArray()))
    }

    @Test fun boundedPrefixHandlesBomWhitespaceAndBinary() {
        val bom = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())
        val random = Random(260707)
        repeat(80) {
            val spaces = ByteArray(random.nextInt(128)) { listOf(9, 10, 13, 32).random(random).toByte() }
            val prefix = if (random.nextBoolean()) bom + spaces else spaces
            assertTrue(OfflineXmlPrefix.matches(prefix + "<root/>".toByteArray()))
            assertFalse(OfflineXmlPrefix.matches(prefix + byteArrayOf(0x30, 0x02, 0x3c)))
        }
        assertFalse(OfflineXmlPrefix.matches(ByteArray(4096) { 32 } + "<root/>".toByteArray()))
    }

    @Test fun agePolicyRoundTripThroughWorkerForRsaAndAllEcCurves() = runBlocking {
        val identities = listOf(
            freshSyntheticIdentity() to SigningAlgorithm.SHA256_WITH_RSA,
            syntheticEcIdentity("secp256r1") to SigningAlgorithm.SHA256_WITH_ECDSA,
            syntheticEcIdentity("secp384r1") to SigningAlgorithm.SHA384_WITH_ECDSA,
            syntheticEcIdentity("secp521r1") to SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        val random = Random(260610)
        for ((identity, algorithm) in identities) {
            val engine = NativeXadesEngine(generalClockFor(identity))
            for (packaging in listOf("detached", "enveloped")) {
                val options = checkNotNull(NativeXadesOptions.parse("xades $packaging", mapOf(
                    "expPolicy" to "FirmaAGE", "mimeType" to "application/xml",
                )))
                val payload = "<root><value>${random.nextInt()}</value></root>".toByteArray()
                val signed = engine.sign(payload, identity, algorithm, options) as LocalSignatureResult.Success
                val bytes = signed.signature.use { it.withBytes { value -> value.copyOf() } }
                assertEquals(OfflineVerificationOutcome.VERIFIED, verify(bytes))
                assertEquals(OfflineVerificationOutcome.INVALID, verify(bytes, payload))
                assertEquals(OfflineVerificationOutcome.INVALID, verify(bytes, byteArrayOf()))
                val xml = NativeSigningXml.parse(bytes)
                val identifier = xml.getElementsByTagNameNS(NativeSigningXml.XADES, "Identifier").item(0)
                identifier.textContent = "urn:oid:2.16.724.1.3.1.1.2.1.8"
                assertEquals(OfflineVerificationOutcome.UNSUPPORTED, verify(NativeSigningXml.serialize(xml)))
                val tampered = NativeSigningXml.parse(bytes)
                val value = tampered.getElementsByTagNameNS(NativeSigningXml.DS, "SignatureValue").item(0)
                value.textContent = "AA=="
                assertEquals(OfflineVerificationOutcome.INVALID, verify(NativeSigningXml.serialize(tampered)))
            }
        }
    }

    @Test fun hostileXmlNeverReachesCmsOrReturnsVerified() = runBlocking {
        val random = Random(260611)
        repeat(16) {
            val depth = 65 + random.nextInt(128)
            val deep = ("<a>".repeat(depth) + "</a>".repeat(depth)).toByteArray()
            assertEquals(OfflineVerificationOutcome.UNSUPPORTED, verify(deep))
        }
        val xxe = "<!DOCTYPE r [<!ENTITY x SYSTEM 'file:///denied'>]><r>&x;</r>"
        val laughs = "<!DOCTYPE r [<!ENTITY a 'ha'><!ENTITY b '&a;&a;&a;'>]><r>&b;</r>"
        for (xml in listOf(xxe, laughs)) {
            assertEquals(OfflineVerificationOutcome.UNSUPPORTED, verify(xml.toByteArray()))
        }
        assertEquals(OfflineVerificationOutcome.LIMIT_EXCEEDED,
            verify("<r>".toByteArray() + ByteArray(dev.junta.firmamobile.signing.XsigVerifier.MAX_XSIG_BYTES)))
    }

    private suspend fun verify(bytes: ByteArray, original: ByteArray? = null): OfflineVerificationOutcome =
        OfflineVerificationWorker.verify(
            source(bytes),
            original?.let(::source),
            verifyCms = OfflineCmsVerifier::verify,
        ).outcome

    private fun source(bytes: ByteArray) = object : OfflineDocumentSource {
        override fun declaredSize() = bytes.size.toLong()
        override fun open() = OfflineOpenedDocument(null, ByteArrayInputStream(bytes))
    }
}
