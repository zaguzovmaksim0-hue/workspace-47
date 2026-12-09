package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.TestCertificateFactory
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFileSigningUxPropertyTest {
    private val clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)
    private val session = CertificateSession(clock = clock)
    private var signs = 0
    private val delegate = BouncyCastleCadesSigner(clock = clock)
    private val controller = LocalFileSigningController(session, object : CadesSigner {
        override fun signDetached(content: ByteArray, identity: dev.junta.firmamobile.certificate.UnlockedIdentity,
            algorithm: SigningAlgorithm): LocalSignatureResult {
            signs++
            return delegate.signDetached(content, identity, algorithm)
        }
    })

    private fun review(bytes: ByteArray, name: String = "input.pdf"): LocalFileSigningState.Review {
        val token = controller.begin()
        controller.load(token, name) { bytes.inputStream() }
        return controller.state.value as LocalFileSigningState.Review
    }

    @Test
    fun previewMatchesConsentAndRevokesOnSignLockCancelAndReplacement() {
        session.unlock(syntheticIdentity())
        val bytes = "%PDF-1.7\nsynthetic".encodeToByteArray()
        val first = review(bytes)
        val source = checkNotNull(first.previewSource)
        source.withBytes { preview ->
            assertArrayEquals(bytes, preview)
            val digest = MessageDigest.getInstance("SHA-256").digest(preview)
                .joinToString("") { "%02x".format(it) }
            assertEquals(first.document.sha256ForDisplay(), digest)
        }
        controller.sign(first.token)
        assertRevoked(source)
        for (revoke in listOf<() -> Unit>(
            { controller.close() }, { controller.begin() },
            { session.lock() }, { session.unlock(syntheticIdentity()) },
        )) {
            session.unlock(syntheticIdentity())
            val next = checkNotNull(review(bytes).previewSource)
            revoke()
            assertRevoked(next)
        }
        controller.close()
    }

    @Test
    fun nonPdfEvenWithPdfExtensionSkipsPreview() {
        session.unlock(syntheticIdentity())
        assertNull(review("not a PDF".encodeToByteArray()).previewSource)
        controller.close()
    }

    @Test
    fun seededCancelFailureAndRetryNeverRequireAnotherSignatureOrOpenStaleDestination() {
        val random = Random(1102)
        repeat(20) { iteration ->
            session.unlock(syntheticIdentity())
            val bytes = "%PDF-1.7\n".encodeToByteArray() + random.nextBytes(random.nextInt(1, 128))
            val reviewed = review(bytes)
            val token = reviewed.token
            val before = signs
            controller.sign(token)
            assertEquals(before + 1, signs)
            repeat(random.nextInt(1, 5)) {
                controller.cancelSavePicker(token - 1)
                controller.save(token - 1, retryOnFailure = true) { error("stale destination") }
                controller.cancelSavePicker(token)
                val ready = controller.state.value as LocalFileSigningState.Ready
                assertEquals(token, ready.token)
                assertEquals(LocalSaveRetry.CANCELLED, ready.retry)
                controller.save(token, retryOnFailure = true) {
                    if (random.nextBoolean()) throw IOException("open failure")
                    object : ByteArrayOutputStream() {
                        override fun close() { throw IOException("close failure") }
                    }
                }
                assertEquals(LocalSaveRetry.FAILED, (controller.state.value as LocalFileSigningState.Ready).retry)
                assertEquals(before + 1, signs)
            }
            if (iteration % 4 == 0) {
                session.lock()
                controller.save(token, retryOnFailure = true) { error("revoked destination") }
                assertTrue(controller.state.value is LocalFileSigningState.Failed)
            } else {
                val output = ByteArrayOutputStream()
                controller.save(token, retryOnFailure = true) { output }
                assertTrue(controller.state.value is LocalFileSigningState.Saved)
                assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(output.toByteArray(), bytes).status)
            }
            assertEquals(before + 1, signs)
            controller.close()
        }
    }

    @Test
    fun failedWriteRetainsSignatureButOwnerReplacementRevokesSavedDestination() {
        session.unlock(syntheticIdentity())
        val bytes = "payload".encodeToByteArray()
        val token = review(bytes).token
        controller.sign(token)
        var discarded = false
        controller.save(token, discardUnfinished = { discarded = true }, retryOnFailure = true) {
            object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) { throw IOException("write failure") }
            }
        }
        assertTrue(discarded)
        assertTrue(controller.state.value is LocalFileSigningState.Ready)
        val destination = LocalSigningDestination("content://test/saved", "actual.csig")
        val output = ByteArrayOutputStream()
        controller.save(token, retryOnFailure = true, destination = { destination }) { output }
        val saved = controller.state.value as LocalFileSigningState.Saved
        assertTrue(controller.shareSaved(saved) { assertEquals(destination, it); true })
        assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(output.toByteArray(), bytes).status)
        session.unlock(syntheticIdentity())
        assertNull(saved.destination)
        assertFalse(controller.shareSaved(saved) { error("revoked URI") })
        controller.close()
    }

    private fun assertRevoked(source: PdfPreviewSource) {
        var accessed = false
        val result = runCatching { source.withBytes { accessed = true } }
        assertFalse(accessed)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
    }
}
