package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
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

    private suspend fun verify(bytes: ByteArray, original: ByteArray? = null): OfflineVerificationOutcome =
        OfflineVerificationWorker.verify(source(bytes), original?.let(::source), OfflineCmsVerifier::verify).outcome

    private fun source(bytes: ByteArray) = object : OfflineDocumentSource {
        override fun declaredSize() = bytes.size.toLong()
        override fun open() = OfflineOpenedDocument(null, ByteArrayInputStream(bytes))
    }
}
