package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.BUSY
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.OFFERED
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.REVIEW_FAILED
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.UNAVAILABLE
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.TestCertificateFactory
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class ExternalAfirmaControllerTest {
    @Test fun externalSyntaxDoesNotManufactureABrowserOrigin() {
        val result = AfirmaServletInvocationParser.parseExternal(SELECT)
        assertTrue(result is AfirmaServletParseResult.Accepted)
        (result as AfirmaServletParseResult.Accepted).invocation.use {
            assertNull(it.sourceOrigin)
            assertNotNull(it.externalContext)
            assertEquals(AfirmaServletOperation.SELECT_CERTIFICATE, it.operation)
        }
    }

    @Test fun admissionRequiresForegroundAndIdleWithoutPreparingOrReplacingAnything() {
        val f = Fixture()
        f.foreground = false
        assertEquals(UNAVAILABLE, f.controller.receiveResult(SELECT))
        f.foreground = true; f.busy = true
        assertEquals(UNAVAILABLE, f.controller.receiveResult(SELECT))
        assertEquals(0, f.preparations)
        f.busy = false
        assertEquals(OFFERED, f.controller.receiveResult(SELECT))
        val token = f.prompt!!.token
        assertEquals(AfirmaConsentProblem.LOCKED, f.prompt!!.problem)
        assertFalse(f.controller.confirm(token))
        assertEquals(BUSY, f.controller.receiveResult(SELECT.replace("fixture", "other")))
        assertEquals(token, f.prompt!!.token)
        assertEquals(1, f.preparations)
        assertEquals(0, f.effects)
        f.controller.close()
    }

    @Test fun aReviewCannotDisplayAQueryOrDifferentPayloadThanTheApprovedRequest() {
        val f = Fixture()
        f.unsafeReview = true
        assertEquals(REVIEW_FAILED, f.controller.receiveResult(SELECT))
        assertNull(f.prompt)
        assertEquals(0, f.effects)
        f.controller.close()
    }

    @Test fun losingForegroundAtTheConfirmButtonInvalidatesTheToken() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        val token = f.prompt!!.token
        f.foreground = false
        assertFalse(f.controller.confirm(token))
        f.foreground = true
        assertFalse(f.controller.confirm(token))
        assertEquals(0, f.effects)
        f.controller.close()
    }

    @Test fun unlockRefreshesReviewButNeverConfirmsAndOldTokenCannotBeUsed() {
        val f = Fixture(); assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        val old = f.prompt!!.token
        f.identity = identity(); f.controller.refreshIdentity()
        assertNotEquals(old, f.prompt!!.token)
        assertTrue(f.prompt!!.canConfirm)
        assertFalse(f.controller.confirm(old))
        assertEquals(0, f.effects)
        assertTrue(f.controller.confirm(f.prompt!!.token))
        assertEquals(1, f.effects)
        f.controller.close()
    }

    @Test fun certificatePanelFocusGapsDeferIdentityRefreshWithoutGrantingConsent() {
        var activity = true
        var focused: Any? = null
        val review = Any()
        val panel = Any()
        val lease = ExternalAfirmaOwnerLease({ true }, { activity })
        assertTrue(lease.acquire())
        val f = Fixture(lease = lease)
        assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        val lockedToken = f.prompt!!.token
        val generation = lease.generation!!
        lease.expectDialog()
        lease.register(generation, review) { focused === review }
        focused = review
        activity = false
        lease.windowChanged(generation, review)

        fun switch(from: Any, to: Any, changeIdentity: () -> Unit) {
            val transition = lease.expectDialog()!!
            focused = null
            lease.unregister(generation, from)
            lease.register(generation, to) { focused === to }
            changeIdentity()
            val reads = f.identityReads
            lease.refreshIdentityWhenOwned(requested = true, refresh = f.controller::refreshIdentity)
            lease.refreshIdentityWhenOwned(refresh = f.controller::refreshIdentity)
            assertFalse(lease.valid())
            assertFalse(lease.ownsFocusedDialog(generation, to))
            assertEquals(reads, f.identityReads)
            assertEquals(AfirmaConsentPhase.REVIEW, f.prompt!!.phase)
            assertEquals(0, f.effects)
            focused = to
            lease.windowChanged(generation, to)
            lease.refreshIdentityWhenOwned(refresh = f.controller::refreshIdentity)
            assertEquals(reads + 1, f.identityReads)
            assertFalse(lease.endTransition(transition))
        }

        switch(review, panel) { f.identity = identity() }
        assertTrue(f.prompt!!.canConfirm)
        assertNotEquals(lockedToken, f.prompt!!.token)
        switch(panel, review) { f.identity = null }
        assertEquals(AfirmaConsentProblem.LOCKED, f.prompt!!.problem)
        assertEquals(0, f.executions)
        assertEquals(0, f.effects)
        f.controller.close()
    }

    @Test fun oneConfirmationConsumesAuthorityAndProcessLocalReplayIsRejected() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val token = f.prompt!!.token
        assertEquals("https://storage.example/store", f.prompt!!.details.destination)
        assertFalse(f.prompt!!.details.destination.contains("private"))
        assertTrue(f.controller.confirm(token)); assertFalse(f.controller.confirm(token))
        assertEquals(1, f.effects)
        f.controller.dismiss(token)
        val next = Fixture(f.raw); next.identity = f.identity
        assertEquals(REVIEW_FAILED, next.controller.receiveResult(next.raw))
        assertEquals(0, next.preparations)
        f.controller.close(); next.controller.close()
    }

    @Test fun cancelledDeliveryCanOnlyBeReviewedAgainWithAFreshToken() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val old = f.prompt!!.token
        f.controller.cancel(old)
        assertFalse(f.controller.confirm(old)); assertEquals(0, f.effects)
        assertEquals(0, f.serverCancellations)
        f.controller.dismiss(old)
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); assertNotEquals(old, f.prompt!!.token)
        assertFalse(f.controller.confirm(old)); assertEquals(0, f.effects)
        assertTrue(f.controller.confirm(f.prompt!!.token)); assertEquals(1, f.effects)
        f.controller.close()
    }

    @Test fun newDeliveryDuringExecutionDoesNotReplaceOrCancelTheActiveOperation() {
        val f = Fixture(); f.identity = identity(); f.beforeUpload = CompletableDeferred()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val token = f.prompt!!.token
        assertTrue(f.controller.confirm(token)); assertEquals(1, f.executions)
        assertEquals(BUSY, f.controller.receiveResult(f.raw.replace("private", "changed")))
        assertEquals(token, f.prompt!!.token)
        assertEquals(AfirmaConsentPhase.WORKING, f.prompt!!.phase)
        f.beforeUpload!!.complete(Unit)
        assertEquals(1, f.effects)
        f.controller.close()
    }

    @Test fun backgroundAndLockRevokeReviewAndInFlightUploadPermissionWithoutResumeReplay() {
        for (executing in listOf(false, true)) {
            val f = Fixture(); f.identity = identity(); f.beforeUpload = CompletableDeferred()
            assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val token = f.prompt!!.token
            if (executing) assertTrue(f.controller.confirm(token))
            f.foreground = false; f.controller.onBackground()
            f.identity = null; f.foreground = true; f.controller.onForeground()
            f.identity = identity(); f.controller.refreshIdentity()
            f.beforeUpload!!.complete(Unit)
            assertFalse(f.controller.confirm(token)); assertEquals(0, f.effects)
            assertEquals(0, f.serverCancellations)
            assertEquals(AfirmaConsentProblem.CANCELLED, f.prompt!!.problem)
            f.controller.close()
        }
    }

    @Test fun certificateChangedAtClickRequiresFreshConsentWithoutBurningAnUnusedRequest() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val old = f.prompt!!.token
        f.identity = identity(TestCertificateFactory.nonRepudiationCertificate())
        assertFalse(f.controller.confirm(old)); assertNotEquals(old, f.prompt!!.token)
        assertEquals(0, f.effects)
        assertTrue(f.controller.confirm(f.prompt!!.token)); assertEquals(1, f.effects)
        f.controller.close()
    }

    @Test fun certificateReplacementBeforeUploadStopsDisclosure() {
        val f = Fixture(); f.identity = identity(); f.beforeUpload = CompletableDeferred()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        assertTrue(f.controller.confirm(f.prompt!!.token))
        f.identity = identity(TestCertificateFactory.nonRepudiationCertificate())
        f.beforeUpload!!.complete(Unit)
        assertEquals(0, f.effects)
        assertEquals(AfirmaConsentProblem.CANCELLED, f.prompt!!.problem)
        f.controller.close()
    }

    @Test fun exactTwoMinuteExpiryAndClockRollbackDenyConfirmation() {
        for (time in listOf(120_000_000_001L, 0L)) {
            val f = Fixture(); f.identity = identity()
            assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val token = f.prompt!!.token
            f.now = time
            assertFalse(f.controller.confirm(token)); assertEquals(0, f.effects)
            assertEquals(AfirmaConsentProblem.EXPIRED, f.prompt!!.problem)
            f.controller.close()
        }
    }

    @Test fun dismissalAndReceiverReplacementNeverTransferConsent() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val token = f.prompt!!.token
        f.controller.dismiss(token)
        assertNull(f.prompt); assertFalse(f.controller.confirm(token)); assertEquals(0, f.effects)
        assertEquals(OFFERED, f.controller.receiveResult(f.raw)); val replacement = f.prompt!!.token
        f.controller.close()
        val next = Fixture(f.raw); next.identity = f.identity
        assertEquals(OFFERED, next.controller.receiveResult(next.raw))
        assertFalse(next.controller.confirm(replacement)); assertEquals(0, next.effects)
        next.controller.close()
    }

    @Test fun reviewBindsPublicCertificateEvidenceToTheCurrentIdentity() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        val bytes = f.identity!!.certificate.encoded
        val evidence = f.prompt!!.certificateEvidence!!
        assertEquals(bytes.size, evidence.bytes)
        assertEquals(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }, evidence.sha256)
        f.identity = null; f.controller.refreshIdentity()
        assertNull(f.prompt!!.certificateEvidence)
        assertFalse(f.prompt!!.canConfirm)
        f.controller.close()
    }

    @Test fun reviewKeepsPdfPreviewAndCertificateEvidenceTogetherWithoutReusingConsent() {
        val f = Fixture(); f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        val review = f.prompt!!
        assertNotNull(review.details.externalContext)
        assertNotNull(review.certificateEvidence)
        assertTrue(review.pdfPreviews.containsKey(0))
        assertTrue(f.controller.confirm(review.token))
        assertEquals(1, f.effects)
        assertTrue(f.prompt!!.pdfPreviews.isEmpty())
        assertFalse(f.controller.confirm(review.token))
        f.controller.close()
    }

    @Test fun unsupportedRequestsExplainTheReasonWithoutReadingAnIdentityOrPreparingEffects() {
        val indirect = "afirma://sign?fileid=fixture&rtservlet=http%3A%2F%2Fretrieve.example%2Fget"
        val filter = java.util.Base64.getEncoder().encodeToString("filters=issuer.rfc2254:CN=example".toByteArray())
        val silent = java.util.Base64.getEncoder().encodeToString("headless=true".toByteArray())
        val cases = mapOf(
            indirect to ExternalAfirmaReceiveResult.INVALID_REQUEST,
            "afirma://websocket?ports=12345&idsession=fixture" to ExternalAfirmaReceiveResult.DESKTOP_WEBSOCKET_UNSUPPORTED,
            "https://outside.example/afirma" to ExternalAfirmaReceiveResult.INVALID_REQUEST,
            "afirma://sign?dat=%GG" to ExternalAfirmaReceiveResult.INVALID_REQUEST,
            "$SELECT&properties=$filter" to ExternalAfirmaReceiveResult.CERTIFICATE_FILTER_UNSUPPORTED,
            "$SELECT&properties=$silent" to ExternalAfirmaReceiveResult.CONFIRMATION_REQUIRED,
            "$SELECT&minkeysize=4096" to ExternalAfirmaReceiveResult.REQUEST_CONSTRAINT_UNSUPPORTED,
            "afirma://unknown-operation?id=fixture" to ExternalAfirmaReceiveResult.UNSUPPORTED_REQUEST,
        )
        for ((uri, expected) in cases) {
            val f = Fixture()
            assertNull(f.identity)
            assertEquals(expected, f.controller.receiveResult(uri))
            assertEquals(0, f.identityReads)
            assertEquals(0, f.preparations)
            assertEquals(0, f.executions)
            assertEquals(0, f.effects)
            assertEquals(0, f.serverCancellations)
            assertNull(f.prompt)
            f.controller.close()
        }
    }

    @Test fun typedOutcomePreservesLockedConsentAndDoesNotReplaceAnExistingReview() {
        val f = Fixture()
        assertEquals(ExternalAfirmaReceiveResult.OFFERED, f.controller.receiveResult(f.raw))
        assertEquals(AfirmaConsentProblem.LOCKED, f.prompt!!.problem)
        val token = f.prompt!!.token
        assertEquals(ExternalAfirmaReceiveResult.BUSY, f.controller.receiveResult(f.raw))
        assertEquals(token, f.prompt!!.token)
        assertEquals(0, f.effects)
        f.controller.close()
        assertEquals(ExternalAfirmaReceiveResult.UNAVAILABLE, f.controller.receiveResult(f.raw))
    }

    @Test fun dismissalMayImmediatelyPublishANewExternalReviewWithoutLosingItsOwner() {
        assertReplacementOwnsReview("regression", cancelBeforeDismiss = false)
    }

    @Test fun seededDismissedExternalTokensNeverOwnTheNextReview() {
        val random = kotlin.random.Random(2026120904)
        repeat(12) { index ->
            assertReplacementOwnsReview("property-$index", cancelBeforeDismiss = random.nextBoolean())
        }
    }

    private fun assertReplacementOwnsReview(id: String, cancelBeforeDismiss: Boolean) {
        val f = Fixture(SELECT.replace("fixture", "$id-first"))
        f.identity = identity()
        assertEquals(OFFERED, f.controller.receiveResult(f.raw))
        val old = checkNotNull(f.prompt).token
        if (cancelBeforeDismiss) f.controller.cancel(old)
        f.afterDismiss = { assertEquals(OFFERED, f.controller.receiveResult(SELECT.replace("fixture", "$id-next"))) }
        f.controller.dismiss(old)
        val next = checkNotNull(f.prompt).token
        assertNotEquals(old, next)
        assertFalse(f.controller.confirm(old))
        assertEquals(0, f.effects)
        assertTrue(f.controller.confirm(next))
        assertFalse(f.controller.confirm(next))
        assertEquals(1, f.effects)
        f.controller.close()
    }

    private class Fixture(
        val raw: String = SELECT.replace("fixture", UUID.randomUUID().toString()),
        lease: ExternalAfirmaOwnerLease? = null,
    ) {

        var identity: UnlockedIdentity? = null
        var now = 1L
        var unsafeReview = false
        var foreground = true
        var busy = false
        var preparations = 0
        var identityReads = 0
        var effects = 0
        var executions = 0
        var serverCancellations = 0
        var beforeUpload: CompletableDeferred<Unit>? = null
        var prompt: AfirmaConsentPrompt? = null
        var afterDismiss: (() -> Unit)? = null
        val controller = ExternalAfirmaController(
            scope = CoroutineScope(Dispatchers.Unconfined + Job()),
            canRespond = { foreground && !busy && (lease?.valid() ?: true) }, identityProvider = { identityReads++; identity },
            onPrompt = {
                prompt = it
                if (it == null) afterDismiss.also { afterDismiss = null }?.invoke()
            }, fetchSupport = ExternalAfirmaFetchSupport(monotonicNanos = { now }),
            prepare = { invocation ->
                preparations++
                object : PreparedAfirmaOperation {
                    override val details = AfirmaConsentDetails(null, if (unsafeReview) "https://storage.example/store?token=private" else "https://storage.example/store", "selectcert",
                        null, null, 0, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                        externalContext = invocation.externalContext)
                    override val pdfPreviews: Map<Int, dev.junta.firmamobile.signing.PdfPreviewSource?> = mapOf(0 to null)
                    override fun certificateCompatible(identity: UnlockedIdentity) = true
                    override suspend fun execute(identity: UnlockedIdentity, authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
                        executions++; beforeUpload?.await(); authorizeUpload(); effects++
                        return AfirmaDeliveryResult.ACKNOWLEDGED
                    }
                    override suspend fun notifyCancellation(authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
                        serverCancellations++
                        return AfirmaDeliveryResult.ACKNOWLEDGED
                    }
                    override fun close() = invocation.close()
                }
            },
        )
    }

    companion object {
        private fun identity(certificate: X509Certificate = TestCertificateFactory.digitalSignatureCertificate()): UnlockedIdentity {
            val key = object : PrivateKey {
                override fun getAlgorithm() = "RSA"
                override fun getFormat(): String? = null
                override fun getEncoded(): ByteArray = error("Controller must never export or use the private key")
            }
            return UnlockedIdentity(key, certificate, listOf(certificate), CertificateSummary("Synthetic owner", "Synthetic issuer",
                certificate.notBefore.toInstant(), certificate.notAfter.toInstant()))
        }

        const val SELECT = "afirma://selectcert?id=fixture&stservlet=https%3A%2F%2Fstorage.example%2Fstore%3Ftoken%3Dprivate"
    }
}
