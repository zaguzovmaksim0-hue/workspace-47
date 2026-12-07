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
        controller.saveAfterPicker(token) { output }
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
        controller.saveAfterPicker(old) { error("Stale destination opened") }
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
        assertEquals(LocalSigningFailure.LIMIT, (controller.state.value as LocalFileSigningState.Failed).reason)
        controller.saveAfterPicker(token) { error("Oversized input offered for saving") }
    }

    @Test
    fun seededReadFailuresAndCancelledTokensCannotPoisonNewSelection() {
        val random = java.util.Random(42831L)
        repeat(24) {
            val old = controller.begin()
            val current = controller.begin()
            controller.load(old, "old") { error("Stale selection must not open") }
            assertTrue(controller.state.value is LocalFileSigningState.Loading)
            if (random.nextBoolean()) {
                controller.load(current, "bad") { throw java.io.IOException("private provider error") }
                assertEquals(LocalSigningFailure.READ, (controller.state.value as LocalFileSigningState.Failed).reason)
            } else {
                val size = random.nextInt(64)
                controller.load(current, "new") { ByteArray(size).inputStream() }
                assertEquals(size, (controller.state.value as LocalFileSigningState.Review).document.byteCount)
            }
        }
        controller.close()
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
            controller.saveAfterPicker(token) { error("Changed certificate offered for saving") }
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
        broken.saveAfterPicker(token) { error("Invalid CMS offered for saving") }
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
        cancelled.saveAfterPicker(token) { error("Cancelled signature offered for saving") }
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
        controller.saveAfterPicker(token, discardUnfinished = { assertTrue(closed); discarded++ }) {
            object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) { throw IOException("synthetic") }
                override fun close() { closed = true }
            }
        }
        assertTrue(closed)
        assertEquals(1, discarded)
        assertTrue(controller.state.value is LocalFileSigningState.Failed)
        var opened = false
        controller.saveAfterPicker(token, discardUnfinished = { discarded++ }) { opened = true; ByteArrayOutputStream() }
        assertFalse(opened)
        assertEquals(1, discarded)
    }

    @Test
    fun failedOpenBeforeStreamCreationNeverCallsDiscardUnfinished() {
        val token = controller.begin()
        controller.load(token, "document") { byteArrayOf(1).inputStream() }
        controller.sign(token)
        var discarded = 0
        controller.saveAfterPicker(token, discardUnfinished = { discarded++ }) {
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
            guarded.saveAfterPicker(token) { error("Revoked session must never reach save") }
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
            local.saveAfterPicker(token, discardUnfinished = { discarded++ }) {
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
            local.saveAfterPicker(token, discardUnfinished = { discarded++ }) {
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
            ec.saveAfterPicker(token) { output }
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
        ec.saveAfterPicker(token) { opened = true; ByteArrayOutputStream() }
        assertFalse(opened)
    }

    @Test
    fun pickerClaimSurvivesDelayedIoAndRepeatedTapsAndCallbacks() {
        val token = readyDocument()
        val ready = controller.state.value as LocalFileSigningState.Ready
        val first = checkNotNull(controller.requestSave(ready))
        assertNull(controller.requestSave(ready))
        assertFalse(controller.finishSavePicker(first, selected = false))
        val restored = controller.state.value as LocalFileSigningState.Ready
        assertEquals(token, restored.token)
        assertNull(controller.requestSave(ready))
        val second = checkNotNull(controller.requestSave(restored))
        assertFalse(controller.finishSavePicker(first, selected = true))
        assertTrue(controller.finishSavePicker(second, selected = true))
        assertTrue(controller.state.value is LocalFileSigningState.Saving)
        // IO is deliberately not started until after all repeated events.
        repeat(5) {
            assertNull(controller.requestSave(restored))
            assertFalse(controller.finishSavePicker(second, selected = true))
            assertFalse(controller.finishSavePicker(second, selected = false))
        }
        var opens = 0
        repeat(2) { controller.save(token) { opens++; ByteArrayOutputStream() } }
        assertEquals(1, opens)
        assertTrue(controller.state.value is LocalFileSigningState.Saved)
    }

    @Test
    fun seededPickerCancellationsAndDelayedIoConsumeOnlyOneDestination() {
        val random = java.util.Random(481729L)
        val token = readyDocument()
        repeat(32) {
            val ready = controller.state.value as LocalFileSigningState.Ready
            val pending = checkNotNull(controller.requestSave(ready))
            repeat(random.nextInt(8) + 1) { assertNull(controller.requestSave(ready)) }
            assertFalse(controller.finishSavePicker(pending, selected = false))
            assertFalse(controller.finishSavePicker(pending, selected = true))
        }
        val ready = controller.state.value as LocalFileSigningState.Ready
        val pending = checkNotNull(controller.requestSave(ready))
        assertTrue(controller.finishSavePicker(pending, selected = true))
        repeat(32) {
            assertFalse(controller.finishSavePicker(pending, selected = random.nextBoolean()))
            assertNull(controller.requestSave(ready))
        }
        var opens = 0
        repeat(4) { controller.save(token) { opens++; ByteArrayOutputStream() } }
        assertEquals(1, opens)
    }

    @Test
    fun unsafeDestinationFailuresAreTypedAndNeverOpenOrDelete() {
        for (case in listOf("unknown", "query-failed", "nonempty", "original")) {
            val token = readyDocument()
            val ready = controller.state.value as LocalFileSigningState.Ready
            val pending = checkNotNull(controller.requestSave(ready))
            assertTrue(controller.finishSavePicker(pending, selected = true))
            var opens = 0
            var deletes = 0
            controller.save(token, discardUnfinished = { deletes++ }) {
                openVerifiedLocalSigningDestination("original", if (case == "original") case else "target", {
                    when (case) {
                        "unknown" -> null
                        "query-failed" -> throw IOException("query")
                        "nonempty" -> 1L
                        else -> 0L
                    }
                }) { opens++; ByteArrayOutputStream() }
            }
            assertEquals(case, LocalSigningFailure.SAVE, (controller.state.value as LocalFileSigningState.Failed).reason)
            assertEquals(0, opens)
            assertEquals(0, deletes)
        }
    }

    private fun readyDocument(): Long {
        val token = controller.begin()
        controller.load(token, "document") { byteArrayOf(1).inputStream() }
        controller.sign(token)
        assertTrue(controller.state.value is LocalFileSigningState.Ready)
        return token
    }

    private fun LocalFileSigningController.saveAfterPicker(
        token: Long,
        discardUnfinished: () -> Unit = {},
        open: () -> java.io.OutputStream,
    ) {
        val ready = state.value as? LocalFileSigningState.Ready
        if (ready?.token == token) {
            val pending = checkNotNull(requestSave(ready))
            assertTrue(finishSavePicker(pending, selected = true))
        }
        save(token, discardUnfinished, open)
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
