package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.TestCertificateFactory
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.time.Clock
import java.time.ZoneOffset
import org.bouncycastle.cms.CMSSignedData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFileSigningControllerTest {
    private val clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)
    private val session = CertificateSession(clock = clock).apply { unlock(syntheticIdentity()) }
    private val controller = LocalFileSigningController(
        session,
        BouncyCastleCadesSigner(clock = clock),
    )

    @Test
    fun reviewedLocalDocumentProducesVerifiedDetachedSignatureOnlyOnExplicitSave() {
        val document = "abc".encodeToByteArray()
        val token = controller.begin()
        controller.load(token, "document.txt") { document.inputStream() }
        val review = controller.state.value as LocalFileSigningState.Review
        assertEquals("document.txt", review.name)
        assertEquals(3, review.document.byteCount)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", review.document.sha256ForDisplay())
        assertEquals(session.identityForSigning()!!.summary.ownerName, review.certificateOwner)
        controller.sign(token)
        assertTrue(controller.state.value is LocalFileSigningState.Ready)
        assertNull(review.document.sha256ForDisplay())
        val output = ByteArrayOutputStream()
        controller.save(token) { output }
        val cms = output.toByteArray()
        assertNull(CMSSignedData(cms).signedContent)
        assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, document).status)
        assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(cms, byteArrayOf(0)).status)
        assertTrue(controller.state.value is LocalFileSigningState.Saved)
        cms.fill(0)
        document.fill(0)
        controller.close()
    }

    @Test
    fun cancellationClearsReviewAndStaleSelectionCannotReadOrSave() {
        val old = controller.begin()
        controller.load(old, "old") { byteArrayOf(1).inputStream() }
        val review = controller.state.value as LocalFileSigningState.Review
        val current = controller.begin()
        assertNull(review.document.sha256ForDisplay())
        controller.load(old, "stale") { error("Stale selection opened") }
        controller.sign(old)
        controller.save(old) { error("Stale destination opened") }
        assertTrue(controller.state.value is LocalFileSigningState.Loading)
        controller.load(current, "new") { byteArrayOf(2).inputStream() }
        controller.sign(old)
        assertEquals("new", (controller.state.value as LocalFileSigningState.Review).name)
        controller.close()
    }

    @Test
    fun oversizedProviderIsReadOnlyToTheLimitPlusOneAndClosed() {
        var read = 0
        var closed = false
        val input = object : InputStream() {
            override fun read(): Int = 1.also { read++ }
            override fun close() { closed = true }
        }
        val token = controller.begin()
        controller.load(token, "oversized") { input }
        assertEquals(BouncyCastleCadesSigner.MAX_INPUT_BYTES + 1, read)
        assertTrue(closed)
        assertTrue(controller.state.value is LocalFileSigningState.Failed)
        controller.save(token) { error("Oversized input offered for saving") }
    }

    @Test
    fun emptyAndExactlyLimitDocumentsCanBeReviewed() {
        for (size in listOf(0, BouncyCastleCadesSigner.MAX_INPUT_BYTES)) {
            val token = controller.begin()
            controller.load(token, "bounded") { ByteArray(size).inputStream() }
            assertEquals(size, (controller.state.value as LocalFileSigningState.Review).document.byteCount)
        }
        controller.close()
    }

    @Test
    fun lockedOrReplacedCertificateCannotSignAReviewedDocument() {
        for (replace in listOf(false, true)) {
            session.unlock(syntheticIdentity())
            val token = controller.begin()
            controller.load(token, "document") { byteArrayOf(1).inputStream() }
            if (replace) session.unlock(freshSyntheticIdentity()) else session.lock()
            controller.sign(token)
            assertTrue(controller.state.value is LocalFileSigningState.Failed)
            assertFailure(LocalSigningFailure.CertificateUnavailable)
            controller.save(token) { error("Changed certificate offered for saving") }
        }
    }

    @Test
    fun selfVerificationFailureClearsBothInputsAndNeverOffersExport() {
        var ownedInput: ByteArray? = null
        val invalidCms = byteArrayOf(1, 2, 3)
        val broken = withSigner { content, _, _ ->
            ownedInput = content
            LocalSignatureResult.Success(LocalSignature(invalidCms))
        }
        val token = broken.begin()
        broken.load(token, "document") { byteArrayOf(42).inputStream() }
        broken.sign(token)
        assertTrue(broken.state.value is LocalFileSigningState.Failed)
        assertEquals(LocalSigningFailure.SigningFailed, (broken.state.value as LocalFileSigningState.Failed).reason)
        broken.save(token) { error("Invalid CMS offered for saving") }
        assertTrue(invalidCms.all { it == 0.toByte() })
        assertTrue(checkNotNull(ownedInput).all { it == 0.toByte() })
    }

    @Test
    fun cancellationDuringSigningDiscardsAndClearsTheLateResult() {
        val lateCms = byteArrayOf(4, 5, 6)
        lateinit var cancelled: LocalFileSigningController
        cancelled = withSigner { _, _, _ ->
            cancelled.close()
            LocalSignatureResult.Success(LocalSignature(lateCms))
        }
        val token = cancelled.begin()
        cancelled.load(token, "document") { byteArrayOf(1).inputStream() }
        cancelled.sign(token)
        assertTrue(cancelled.state.value is LocalFileSigningState.Idle)
        assertTrue(lateCms.all { it == 0.toByte() })
        cancelled.save(token) { error("Cancelled signature offered for saving") }
    }

    @Test
    fun cancellationDuringReadClosesStreamAndCannotReplaceNewSelection() {
        var closed = false
        val old = controller.begin()
        val stream = object : InputStream() {
            override fun read(): Int { controller.close(); return 1 }
            override fun close() { closed = true }
        }
        controller.load(old, "cancelled") { stream }
        assertTrue(closed)
        assertTrue(controller.state.value is LocalFileSigningState.Idle)
    }

    @Test
    fun failedSaveClosesDestinationAndCannotBeRetriedWithoutFreshConsent() {
        val token = controller.begin()
        controller.load(token, "document") { byteArrayOf(1).inputStream() }
        controller.sign(token)
        var closed = false
        var discarded = 0
        controller.save(token, discardUnfinished = { assertTrue(closed); discarded++ }) {
            object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) { throw IOException("synthetic") }
                override fun close() { closed = true }
            }
        }
        assertTrue(closed)
        assertEquals(1, discarded)
        assertTrue(controller.state.value is LocalFileSigningState.Failed)
        assertFailure(LocalSigningFailure.SaveFailed)
        var opened = false
        controller.save(token, discardUnfinished = { discarded++ }) { opened = true; ByteArrayOutputStream() }
        assertFalse(opened)
        assertEquals(1, discarded)
    }

    @Test
    fun failedOpenBeforeStreamCreationNeverCallsDiscardUnfinished() {
        val token = controller.begin()
        controller.load(token, "document") { byteArrayOf(1).inputStream() }
        controller.sign(token)
        var discarded = 0
        controller.save(token, discardUnfinished = { discarded++ }) {
            throw IOException("provider rejected open")
        }
        assertEquals(0, discarded)
        assertTrue(controller.state.value is LocalFileSigningState.Failed)
    }

    @Test
    fun sessionRevocationBeforePrivateKeyEntryBlocksKeyUseAndReadyPublication() {
        for (revoke in listOf(
            { session.lock() },
            { session.forget() },
            { session.unlock(freshSyntheticIdentity()) },
        )) {
            session.unlock(syntheticIdentity())
            var keyUsed = false
            val guarded = withSigner { _, identity, _ ->
                revoke()
                identity.withPrivateKey { keyUsed = true }
                LocalSignatureResult.Success(LocalSignature(byteArrayOf(1)))
            }
            val token = guarded.begin()
            guarded.load(token, "document") { byteArrayOf(7).inputStream() }
            guarded.sign(token)
            assertFalse(keyUsed)
            assertTrue(guarded.state.value is LocalFileSigningState.Failed)
            guarded.save(token) { error("Revoked session must never reach save") }
            guarded.close()
        }
    }

    @Test
    fun sessionRevocationBeforeSaveBlocksDestinationOpen() {
        for (revoke in listOf(
            { session.lock() },
            { session.unlock(freshSyntheticIdentity()) },
        )) {
            session.unlock(syntheticIdentity())
            val local = LocalFileSigningController(session, BouncyCastleCadesSigner(clock = clock))
            val token = local.begin()
            local.load(token, "document") { "payload".encodeToByteArray().inputStream() }
            local.sign(token)
            assertTrue(local.state.value is LocalFileSigningState.Ready)
            revoke()
            var opened = false
            var discarded = 0
            local.save(token, discardUnfinished = { discarded++ }) {
                opened = true
                ByteArrayOutputStream()
            }
            assertFalse(opened)
            assertEquals(0, discarded)
            assertTrue(local.state.value is LocalFileSigningState.Failed)
            local.close()
        }
    }

    @Test
    fun sessionRevocationDuringFinalWriteOrCloseDiscardsAndFailsWithoutPublishingSaved() {
        for (revokeOnClose in listOf(false, true)) {
            session.unlock(syntheticIdentity())
            val local = LocalFileSigningController(session, BouncyCastleCadesSigner(clock = clock))
            val token = local.begin()
            local.load(token, "document") { "payload".encodeToByteArray().inputStream() }
            local.sign(token)
            var discarded = 0
            local.save(token, discardUnfinished = { discarded++ }) {
                object : ByteArrayOutputStream() {
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        super.write(bytes, offset, length)
                        if (!revokeOnClose) session.lock()
                    }
                    override fun close() {
                        super.close()
                        if (revokeOnClose) session.lock()
                    }
                }
            }
            assertEquals("revokeOnClose=$revokeOnClose", 1, discarded)
            assertTrue("revokeOnClose=$revokeOnClose", local.state.value is LocalFileSigningState.Failed)
            local.close()
        }
    }

    @Test
    fun inMemoryP256AndP384KeysProduceVerifiedDetachedEcdsaCms() {
        for ((curve, signatureOid) in listOf(
            "secp256r1" to "1.2.840.10045.4.3.2",
            "secp384r1" to "1.2.840.10045.4.3.3",
        )) {
            val ec = LocalFileSigningController(ecSession(curve))
            val document = "abc".encodeToByteArray()
            val token = ec.begin()
            ec.load(token, "document.txt") { document.inputStream() }
            ec.sign(token)
            assertTrue(curve, ec.state.value is LocalFileSigningState.Ready)
            val output = ByteArrayOutputStream()
            ec.save(token) { output }
            val cms = output.toByteArray()
            assertNull(CMSSignedData(cms).signedContent)
            assertEquals(signatureOid, CMSSignedData(cms).signerInfos.signers.single().encryptionAlgOID)
            assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, document).status)
            assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(cms, byteArrayOf(0)).status)
            ec.close()
        }
    }

    @Test
    fun ecKeyOutsideTheAllowedCurvesFailsWithoutExport() {
        val ec = LocalFileSigningController(ecSession("secp256k1"))
        val token = ec.begin()
        ec.load(token, "document.txt") { "abc".encodeToByteArray().inputStream() }
        ec.sign(token)
        assertTrue(ec.state.value is LocalFileSigningState.Failed)
        var opened = false
        ec.save(token) { opened = true; ByteArrayOutputStream() }
        assertFalse(opened)
    }

    @Test
    fun onePickerDeliveryOwnsReviewEvenWhenAnotherCallbackRunsDuringOpen() {
        val token = controller.begin()
        var duplicateOpens = 0
        controller.load(token, "first.pdf") {
            controller.load(token, "second.pdf") { duplicateOpens++; byteArrayOf(2).inputStream() }
            byteArrayOf(1).inputStream()
        }
        assertEquals(0, duplicateOpens)
        assertEquals("first.pdf", (controller.state.value as LocalFileSigningState.Review).name)
        controller.close()
    }

    @Test
    fun seededPickerRedeliveryNeverReopensFilesOrInvalidatesTheOriginalReview() {
        val random = kotlin.random.Random(10_031)
        repeat(36) { n ->
            val token = controller.begin()
            val bytes = random.nextBytes(1 + random.nextInt(128))
            var opens = 0
            controller.load(token, "document-$n") { opens++; bytes.inputStream() }
            val first = controller.state.value as LocalFileSigningState.Review
            repeat(1 + random.nextInt(6)) {
                controller.load(token, "late") { opens++; random.nextBytes(4).inputStream() }
            }
            assertTrue(first === controller.state.value)
            assertEquals(1, opens)
        }
        controller.close()
    }

    @Test
    fun sizeHintAndActualStreamRespectExactBoundary() {
        for (size in listOf(524_287, 524_288, 524_289)) {
            for (hint in listOf(null, 0L, size.toLong())) {
                val token = controller.begin()
                var opens = 0
                controller.load(token, "bounded", hint) {
                    opens++
                    ByteArray(size).inputStream()
                }
                if (size <= 524_288) {
                    assertEquals(size, (controller.state.value as LocalFileSigningState.Review).document.byteCount)
                } else {
                    assertFailure(LocalSigningFailure.FileTooLarge)
                }
                assertEquals(if (hint == 524_289L) 0 else 1, opens)
            }
        }
        controller.close()
    }

    @Test
    fun zeroReadAndCloseFailureRemainReadFailuresEvenAtTheSizeBoundary() {
        val limit = BouncyCastleCadesSigner.MAX_INPUT_BYTES
        for (size in listOf(4096, limit, limit + 1)) {
            val token = controller.begin()
            controller.load(token, "close-failure") {
                object : java.io.ByteArrayInputStream(ByteArray(size)) {
                    override fun close() { throw IOException("provider close") }
                }
            }
            assertFailure(LocalSigningFailure.ReadFailed)
        }
        val token = controller.begin()
        controller.load(token, "zero-read") {
            object : InputStream() {
                override fun read(): Int = error("Unexpected single-byte read")
                override fun read(b: ByteArray, off: Int, len: Int): Int = 0
            }
        }
        assertFailure(LocalSigningFailure.ReadFailed)
        controller.close()
    }

    @Test
    fun staleSizeHintCannotInvalidateCurrentSelectionAndReadErrorIsTyped() {
        val stale = controller.begin()
        val current = controller.begin()
        controller.load(stale, "stale", 524_289L) { error("Stale stream opened") }
        assertTrue(controller.state.value is LocalFileSigningState.Loading)
        controller.load(current, "unreadable", null) { throw IOException("provider") }
        assertFailure(LocalSigningFailure.ReadFailed)
        controller.close()
        assertTrue(controller.state.value is LocalFileSigningState.Idle)
    }

    @Test
    fun missingCertificateAtLoadAndRevocationAreTyped() {
        val token = controller.begin()
        session.lock()
        controller.load(token, "document") { byteArrayOf(1).inputStream() }
        assertFailure(LocalSigningFailure.CertificateUnavailable)
        session.unlock(syntheticIdentity())
        val next = controller.begin()
        controller.load(next, "document") { byteArrayOf(2).inputStream() }
        val review = controller.state.value as LocalFileSigningState.Review
        assertTrue(controller.certificateUnavailable())
        assertFailure(LocalSigningFailure.CertificateUnavailable)
        assertNull(review.document.sha256ForDisplay())
        controller.sign(next)
        assertFailure(LocalSigningFailure.CertificateUnavailable)
        controller.close()
    }

    @Test
    fun unexpectedPickerFailureIsTypedAndCancellationClearsIt() {
        val token = controller.begin()
        controller.fail(token)
        assertFailure(LocalSigningFailure.Unexpected)
        controller.close()
        controller.fail(token)
        assertTrue(controller.state.value is LocalFileSigningState.Idle)
    }

    private fun assertFailure(reason: LocalSigningFailure) {
        assertEquals(reason, (controller.state.value as LocalFileSigningState.Failed).reason)
    }

    private fun ecSession(curve: String): CertificateSession {
        val keys = SoftwareEcTestFixtures.keys(curve)
        val certificate = SoftwareEcTestFixtures.certificate(keys)
        val identity = UnlockedIdentity(keys.private, certificate, listOf(certificate), CertificateSummary(
            "Synthetic EC owner",
            "Synthetic EC issuer",
            certificate.notBefore.toInstant(),
            certificate.notAfter.toInstant(),
        ))
        return CertificateSession(clock = clock).apply { unlock(identity) }
    }

    private fun withSigner(
        sign: (ByteArray, UnlockedIdentity, SigningAlgorithm) -> LocalSignatureResult,
    ) = LocalFileSigningController(session, object : CadesSigner {
        override fun signDetached(content: ByteArray, identity: UnlockedIdentity, algorithm: SigningAlgorithm) =
            sign(content, identity, algorithm)
    })
}
