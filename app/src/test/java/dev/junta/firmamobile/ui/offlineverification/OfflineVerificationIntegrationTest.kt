package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.signing.XsigSyntheticFixtures
import dev.junta.firmamobile.verification.OfflineCmsFixtures
import dev.junta.firmamobile.verification.OfflineCmsOptions
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifierTest
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Date
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Runs the actual existing verifier through the UI's real loader/controller path. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineVerificationIntegrationTest {
    @Test
    fun expiredSelfSignedAttachedSignatureOnlyProducesIntegrityCount() = runTest {
        val cms = OfflineCmsFixtures.signed(byteArrayOf(3), listOf(OfflineCmsFixtures.signer(notAfter = Date(1L))))
        val owner = OfflineVerificationController(this, StandardTestDispatcher(testScheduler))
        choose(owner, OfflineInputKind.CMS, cms)
        assertNull(owner.state.value.outcome)
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.VERIFIED, owner.state.value.outcome)
        assertEquals(1, owner.state.value.verifiedSigners)
        owner.close()
        cms.fill(0)
    }

    @Test
    fun detachedEmptyContentIsMissingUntilAnEmptyOriginalIsExplicitlySelected() = runTest {
        val cms = OfflineCmsFixtures.signed(
            byteArrayOf(), listOf(OfflineCmsFixtures.signer()), OfflineCmsOptions(encapsulate = false),
        )
        val owner = OfflineVerificationController(this, StandardTestDispatcher(testScheduler))
        choose(owner, OfflineInputKind.CMS, cms)
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED, owner.state.value.outcome)
        choose(owner, OfflineInputKind.ORIGINAL, byteArrayOf())
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.VERIFIED, owner.state.value.outcome)
        owner.clearOriginal(); owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED, owner.state.value.outcome)
        owner.close()
        cms.fill(0)
    }

    @Test
    fun attachedWithExtraneousOriginalFailsClosedAndDoesNotSilentlyIgnoreEvenEmptyBytes() = runTest {
        val cms = OfflineCmsFixtures.signed(byteArrayOf(5), listOf(OfflineCmsFixtures.signer()))
        val owner = OfflineVerificationController(this, StandardTestDispatcher(testScheduler))
        choose(owner, OfflineInputKind.CMS, cms)
        choose(owner, OfflineInputKind.ORIGINAL, byteArrayOf())
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.INVALID, owner.state.value.outcome)
        assertEquals(0, owner.state.value.verifiedSigners)
        owner.clearOriginal(); owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.VERIFIED, owner.state.value.outcome)
        owner.close()
        cms.fill(0)
    }

    @Test
    fun detachedWrongContentMalformedCmsAndUnsupportedAlgorithmCannotClaimIntegrity() = runTest {
        val signer = OfflineCmsFixtures.signer()
        val detached = OfflineCmsFixtures.signed(byteArrayOf(6), listOf(signer), OfflineCmsOptions(encapsulate = false))
        val owner = OfflineVerificationController(this, StandardTestDispatcher(testScheduler))
        choose(owner, OfflineInputKind.CMS, detached)
        choose(owner, OfflineInputKind.ORIGINAL, byteArrayOf(7))
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.INVALID, owner.state.value.outcome)
        owner.clearOriginal()
        choose(owner, OfflineInputKind.CMS, byteArrayOf(0x30, 0x00))
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.INVALID, owner.state.value.outcome)
        val unsupported = OfflineCmsFixtures.signed(byteArrayOf(8), listOf(OfflineCmsFixtures.signer("SHA1withRSA")))
        choose(owner, OfflineInputKind.CMS, unsupported)
        owner.verify(); advanceUntilIdle()
        assertEquals(OfflineVerificationOutcome.UNSUPPORTED, owner.state.value.outcome)
        assertEquals(0, owner.state.value.verifiedSigners)
        owner.close()
        detached.fill(0); unsupported.fill(0)
    }

    @Test
    fun signedPdfNeverTouchesAnExtraneousOriginalEvenIfItWouldFail() = runTest {
        val pdf = OfflinePadesVerifierTest.signedPdf()
        val expected = OfflinePadesVerifier.verify(pdf)
        val withoutOriginal = verify(pdf, null)
        assertEquals(OfflineVerificationOutcome.VERIFIED, withoutOriginal.outcome)
        assertEquals(expected.verifiedSigners, withoutOriginal.verifiedSigners)
        assertEquals(expected.document, withoutOriginal.document)

        val empty = CountingOriginal(byteArrayOf())
        assertEquals(
            OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID, pdfOriginalConflict = true),
            verify(pdf, empty),
        )
        empty.assertUntouched()

        for (fault in SourceFault.entries) {
            val original = CountingOriginal(byteArrayOf(7), fault)
            assertEquals(
                OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID, pdfOriginalConflict = true),
                verify(pdf, original),
            )
            original.assertUntouched()
        }
    }

    @Test
    fun detachedXmlAndCmsStillConsumeTheirOriginals() = runTest {
        val payload = "detached content".toByteArray()
        val xml = XsigSyntheticFixtures.sign(NativeXadesPackaging.EXTERNALLY_DETACHED, payload)
        val cms = OfflineCmsFixtures.signed(
            payload, listOf(OfflineCmsFixtures.signer()), OfflineCmsOptions(encapsulate = false),
        )
        for (primary in listOf(xml.bytes to xml.payload, cms to payload)) {
            val original = CountingOriginal(primary.second)
            assertEquals(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED, verify(primary.first, null).outcome)
            assertEquals(OfflineVerificationCompletion(OfflineVerificationOutcome.VERIFIED, 1),
                verify(primary.first, original))
            original.assertConsumed()
            val wrong = CountingOriginal(byteArrayOf(0))
            assertEquals(OfflineVerificationOutcome.INVALID, verify(primary.first, wrong).outcome)
            wrong.assertConsumed()
        }
    }

    @Test
    fun limitsIoAndCancellationRemainUnchangedOutsideThePdfShortcut() = runTest {
        val pdf = OfflinePadesVerifierTest.signedPdf()
        val xml = "<root>%PDF-</root>".toByteArray()
        val cms = byteArrayOf(0x30, 0x00)
        val failures = mapOf(
            SourceFault.OVERSIZED to OfflineVerificationOutcome.LIMIT_EXCEEDED,
            SourceFault.METADATA_IO to OfflineVerificationOutcome.READ_FAILED,
            SourceFault.OPEN_IO to OfflineVerificationOutcome.READ_FAILED,
            SourceFault.READ_IO to OfflineVerificationOutcome.READ_FAILED,
        )
        for ((fault, outcome) in failures) {
            // Primary failures must still take precedence, without accessing the original.
            val primary = CountingOriginal(pdf, fault)
            val original = CountingOriginal(byteArrayOf(1))
            assertEquals(OfflineVerificationCompletion(outcome),
                OfflineVerificationWorker.verify(primary, original, verifyCms = OfflineCmsVerifier::verify))
            original.assertUntouched()
            for (bytes in listOf(xml, cms)) {
                val failing = CountingOriginal(byteArrayOf(1), fault)
                assertEquals(OfflineVerificationCompletion(outcome), verify(bytes, failing))
                assertEquals(1, failing.metadataCalls)
                assertEquals(if (fault == SourceFault.READ_IO) 1 else 0, failing.readCalls)
                assertEquals(if (fault == SourceFault.READ_IO) 1 else 0, failing.closes)
                assertEquals(if (fault in listOf(SourceFault.OVERSIZED, SourceFault.METADATA_IO)) 0 else 1,
                    failing.opens)
                assertTrue(failing.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
            }
        }
        for (bytes in listOf(xml, cms)) {
            val original = CountingOriginal(byteArrayOf(1), SourceFault.CANCEL_READ)
            try {
                verify(bytes, original)
                fail("Cancellation must propagate")
            } catch (_: CancellationException) {
                original.assertConsumed()
            }
        }
        val primary = CountingOriginal(pdf, SourceFault.CANCEL_READ)
        val untouched = CountingOriginal(byteArrayOf(1))
        try {
            OfflineVerificationWorker.verify(primary, untouched, verifyCms = OfflineCmsVerifier::verify)
            fail("Primary cancellation must propagate")
        } catch (_: CancellationException) {
            primary.assertConsumed()
            untouched.assertUntouched()
        }
    }

    @Test
    fun seededFormatAndOriginalMatrixPreservesRoutingAndOutcomes() = runTest {
        val random = Random(29005)
        val pdf = OfflinePadesVerifierTest.signedPdf()
        val verifiedPdf = OfflinePadesVerifier.verify(pdf).let {
            OfflineVerificationCompletion(OfflineVerificationOutcome.VERIFIED, it.verifiedSigners, it.document)
        }
        val signer = OfflineCmsFixtures.signer()
        repeat(6) { round ->
            val payload = random.nextBytes(random.nextInt(1, 65))
            val cms = OfflineCmsFixtures.signed(payload, listOf(signer), OfflineCmsOptions(encapsulate = false))
            val xml = "<root>${random.nextInt()}</root>".toByteArray()
            val marker = ("<root>" + " ".repeat(random.nextInt(512)) + "%PDF-</root>").toByteArray()
            assertTrue(OfflineXmlPrefix.matches(marker))
            assertTrue(OfflinePadesVerifier.isPdf(marker))
            val malformed = byteArrayOf(0x01) + random.nextBytes(random.nextInt(0, 32))
            val primaryPdf = if (round % 2 == 0) pdf else "%PDF-1.7\n% incomplete".toByteArray()
            val expectedPdf = if (round % 2 == 0) {
                verifiedPdf
            } else {
                val invalidPdf = OfflinePadesVerifier.verify(primaryPdf)
                OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID, document = invalidPdf.document)
            }
            val formats = listOf(
                "pdf" to primaryPdf, "xml" to xml, "xml-marker" to marker, "cms" to cms, "malformed" to malformed,
            )
            val modes = listOf("absent", "present", "throwing")
            val combinations = formats.flatMap { format -> modes.map { mode -> format to mode } }.shuffled(random)
            for ((format, mode) in combinations) {
                val (name, bytes) = format
                val matches = round % 2 == 0
                val originalBytes = if (matches) payload else payload + byteArrayOf(1)
                val fault = if (mode == "throwing") {
                    listOf(SourceFault.METADATA_IO, SourceFault.OPEN_IO, SourceFault.READ_IO).random(random)
                } else {
                    SourceFault.NONE
                }
                val original = if (mode == "absent") null else CountingOriginal(originalBytes, fault)
                val expected = when {
                    name == "pdf" && original != null ->
                        OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID, pdfOriginalConflict = true)
                    name == "pdf" -> expectedPdf
                    mode == "throwing" -> OfflineVerificationCompletion(OfflineVerificationOutcome.READ_FAILED)
                    name == "xml" || name == "xml-marker" ->
                        OfflineVerificationCompletion(OfflineVerificationOutcome.UNSUPPORTED)
                    name == "cms" && original == null ->
                        OfflineVerificationCompletion(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED)
                    name == "cms" && matches -> OfflineVerificationCompletion(OfflineVerificationOutcome.VERIFIED, 1)
                    else -> OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID)
                }
                assertEquals("round=$round format=$name mode=$mode fault=$fault", expected, verify(bytes, original))
                if (original != null) {
                    when {
                        name == "pdf" -> original.assertUntouched()
                        mode == "present" -> original.assertConsumed()
                        else -> assertEquals(1, original.metadataCalls)
                    }
                }
            }
        }
    }

    private suspend fun verify(bytes: ByteArray, original: OfflineDocumentSource?): OfflineVerificationCompletion =
        OfflineVerificationWorker.verify(
            SyntheticOfflineDocument(bytes),
            original,
            verifyCms = OfflineCmsVerifier::verify,
        )

    private fun choose(owner: OfflineVerificationController, kind: OfflineInputKind, bytes: ByteArray) {
        owner.completeSelection(owner.beginSelection(kind)!!, SyntheticOfflineDocument(bytes))
    }
}

private enum class SourceFault {
    NONE, OVERSIZED, METADATA_IO, OPEN_IO, READ_IO, CANCEL_READ,
}

/** Tracks every provider call, including fallback single-byte reads, and captures read buffers for wiping checks. */
private class CountingOriginal(
    private val bytes: ByteArray,
    private val fault: SourceFault = SourceFault.NONE,
) : OfflineDocumentSource {
    var metadataCalls = 0
        private set
    var opens = 0
        private set
    var readCalls = 0
        private set
    var closes = 0
        private set
    val buffers = mutableListOf<ByteArray>()

    override fun declaredSize(): Long {
        metadataCalls++
        if (fault == SourceFault.METADATA_IO) throw IOException("metadata")
        return if (fault == SourceFault.OVERSIZED) Long.MAX_VALUE else bytes.size.toLong()
    }

    override fun open(): OfflineOpenedDocument {
        opens++
        if (fault == SourceFault.OPEN_IO) throw IOException("open")
        return OfflineOpenedDocument(null, object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                buffers.add(buffer)
                beforeRead()
                return super.read(buffer, offset, length)
            }

            override fun read(): Int {
                beforeRead()
                return super.read()
            }

            override fun close() {
                closes++
                super.close()
            }
        })
    }

    private fun beforeRead() {
        readCalls++
        if (fault == SourceFault.READ_IO) throw IOException("read")
        if (fault == SourceFault.CANCEL_READ) throw CancellationException("read cancelled")
    }

    fun assertUntouched() {
        assertEquals(listOf(0, 0, 0, 0), listOf(metadataCalls, opens, readCalls, closes))
    }

    fun assertConsumed() {
        assertEquals(1, metadataCalls)
        assertEquals(1, opens)
        assertTrue(readCalls > 0)
        assertEquals(1, closes)
        assertTrue(buffers.all { buffer -> buffer.all { it == 0.toByte() } })
    }
}
