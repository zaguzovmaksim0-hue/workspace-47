package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSigningSnapshot
import dev.junta.firmamobile.certificate.TestCertificateFactory
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.network.SafeNetworkUrlPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningCoordinatorSecurityInvariantsTest {
    private val rawIdentity = syntheticIdentity()

    @Test
    fun closeIsTerminalAndRejectsSubsequentPrepareAndConfirm() = runBlocking {
        val session = CertificateSession(FIXED_CLOCK).apply { unlock(rawIdentity) }
        val coordinator = newCoordinator(session, JcaLocalSignatureEngine())
        val firstId = UUID(0L, 1L)
        val firstReply = CountingReply(firstId)

        assertEquals(SigningPreparationResult.Ready(firstId), coordinator.prepare(signRequest(firstId), firstReply))
        coordinator.close()
        coordinator.close()

        assertEquals(SigningUiState.Idle, coordinator.state.value)
        assertEquals(1, firstReply.abandonCount.get())
        assertEquals(1, firstReply.totalReplies())
        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST), coordinator.confirm(firstId))
        assertEquals(1, firstReply.totalReplies())

        val secondId = UUID(0L, 2L)
        val secondRequest = signRequest(secondId)
        val secondReply = CountingReply(secondId)
        assertEquals(
            SigningPreparationResult.Rejected(SigningErrorCode.PROTOCOL_FAILED),
            coordinator.prepare(secondRequest, secondReply),
        )
        assertEquals(SigningUiState.Idle, coordinator.state.value)
        assertEquals(listOf(SigningErrorCode.PROTOCOL_FAILED), secondReply.failuresSnapshot())
        assertEquals(1, secondReply.totalReplies())
        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST), coordinator.confirm(secondId))
        assertEquals(1, secondReply.totalReplies())
        assertThrows(IllegalStateException::class.java) { secondRequest.withPayload {} }
        Unit
    }

    @Test
    fun closeDuringActiveConfirmAbandonsOnceAndLeavesCoordinatorIdle() = runBlocking {
        val session = CertificateSession(FIXED_CLOCK).apply { unlock(rawIdentity) }
        val enteredPrepare = CompletableDeferred<Unit>()
        val releasePrepare = CompletableDeferred<Unit>()
        val signInvoked = AtomicBoolean(false)
        val blockingAdapter = object : SigningProtocolAdapter by StubAdapter {
            override suspend fun prepare(
                request: NormalizedSignRequest,
                certificateChain: List<X509Certificate>,
            ): ProtocolPrepareResult {
                enteredPrepare.complete(Unit)
                releasePrepare.await()
                return StubAdapter.prepare(request, certificateChain)
            }
        }
        val engine = object : LocalSignatureEngine {
            override fun sign(
                input: ByteArray,
                identity: UnlockedIdentity,
                algorithm: SigningAlgorithm,
            ): LocalSignatureResult {
                signInvoked.set(true)
                return JcaLocalSignatureEngine().sign(input, identity, algorithm)
            }
        }
        val coordinator = newCoordinator(session, engine, adapter = blockingAdapter)
        val requestId = UUID(0L, 1L)
        val reply = CountingReply(requestId)
        assertEquals(SigningPreparationResult.Ready(requestId), coordinator.prepare(signRequest(requestId), reply))

        val confirmJob = async { coordinator.confirm(requestId) }
        val result = try {
            withTimeout(CONCURRENT_TIMEOUT_MS) {
                enteredPrepare.await()
                coordinator.close()
                releasePrepare.complete(Unit)
                confirmJob.await()
            }
        } finally {
            releasePrepare.complete(Unit)
            confirmJob.cancel()
        }

        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.CERTIFICATE_LOCKED), result)
        assertFalse(signInvoked.get())
        assertEquals(SigningUiState.Idle, coordinator.state.value)
        assertEquals(1, reply.abandonCount.get())
        assertEquals(1, reply.totalReplies())
    }

    @Test
    fun standardSigningRoutesThroughRevocableKeyGateAndAbortsWhenRevoked() = runBlocking {
        val session = CertificateSession(FIXED_CLOCK).apply { unlock(rawIdentity) }
        val privateKeyEntered = AtomicBoolean(false)
        val gatingEngine = object : LocalSignatureEngine {
            override fun sign(
                input: ByteArray,
                identity: UnlockedIdentity,
                algorithm: SigningAlgorithm,
            ): LocalSignatureResult {
                assertNotSame(rawIdentity, identity)
                session.lock()
                assertThrows(IllegalStateException::class.java) {
                    identity.withPrivateKey { privateKeyEntered.set(true) }
                }
                return LocalSignatureResult.Failure(LocalSignatureError.SIGNATURE_FAILED)
            }
        }
        val coordinator = newCoordinator(session, gatingEngine)
        val requestId = UUID(0L, 1L)
        val reply = CountingReply(requestId)

        coordinator.use {
            assertEquals(SigningPreparationResult.Ready(requestId), it.prepare(signRequest(requestId), reply))
            val result = it.confirm(requestId)
            assertEquals(SigningExecutionResult.Failed(SigningErrorCode.CERTIFICATE_LOCKED), result)
        }
        assertFalse(privateKeyEntered.get())
        assertEquals(listOf(SigningErrorCode.CERTIFICATE_LOCKED), reply.failuresSnapshot())
        assertEquals(1, reply.totalReplies())
    }

    @Test
    fun snapshotRejectsInvalidFingerprintLengthAndNegativeGeneration() {
        assertThrows(IllegalArgumentException::class.java) {
            CertificateSigningSnapshot(rawIdentity.summary, ByteArray(INVALID_FINGERPRINT_BYTES), 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CertificateSigningSnapshot(rawIdentity.summary, ByteArray(SHA_256_BYTES), -1L)
        }
    }

    @Test
    fun seededStateMachinePreservesSingleReplyAndClosedFinality() = runBlocking {
        val random = Random(SEED_STATE_MACHINE)
        repeat(SEQUENCE_COUNT) { sequence ->
            runSeededSequence(random, sequence)
        }
    }

    private suspend fun runSeededSequence(random: Random, sequence: Int) {
        val session = CertificateSession(FIXED_CLOCK).apply { unlock(rawIdentity) }
        val timers = mutableListOf<() -> Unit>()
        val scheduler = SigningExpiryScheduler { _, action ->
            timers.add(action)
            SigningExpiryHandle {}
        }
        val state = SeededRunState(
            session = session,
            coordinator = newCoordinator(session, JcaLocalSignatureEngine(), scheduler),
            timers = timers,
            currentId = UUID(sequence.toLong(), 0L),
        )
        try {
            repeat(STEPS_PER_SEQUENCE) { step ->
                val action = StepAction.entries[random.nextInt(StepAction.entries.size)]
                applySeededStep(state, random, action)
                assertTrue(
                    "seed=$SEED_STATE_MACHINE seq=$sequence step=$step action=$action",
                    state.replies.all { it.totalReplies() <= 1 },
                )
            }
        } finally {
            state.coordinator.close()
        }
        assertTrue(state.replies.all { it.totalReplies() == 1 })
    }

    private suspend fun applySeededStep(
        state: SeededRunState,
        random: Random,
        action: StepAction,
    ) {
        when (action) {
            StepAction.PREPARE -> prepareStep(state, random)
            StepAction.CONFIRM -> {
                val result = state.coordinator.confirm(state.currentId)
                if (state.closed) {
                    assertEquals(SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST), result)
                    assertEquals(SigningUiState.Idle, state.coordinator.state.value)
                }
            }
            StepAction.CANCEL_USER -> state.coordinator.cancel(SigningCancelReason.USER, state.currentId)
            StepAction.CANCEL_LOCK -> state.coordinator.cancel(SigningCancelReason.CERTIFICATE_LOCKED)
            StepAction.FIRE_TIMER -> if (state.timers.isNotEmpty()) {
                state.timers[random.nextInt(state.timers.size)].invoke()
            }
            StepAction.REUNLOCK -> {
                state.session.lock()
                state.session.unlock(rawIdentity)
            }
            StepAction.DISMISS -> state.coordinator.dismissTerminalState()
            StepAction.CLOSE -> {
                state.coordinator.close()
                state.closed = true
                assertEquals(SigningUiState.Idle, state.coordinator.state.value)
            }
        }
    }

    private fun prepareStep(state: SeededRunState, random: Random) {
        val id = UUID(random.nextLong(), random.nextLong())
        val reply = CountingReply(id).also(state.replies::add)
        val result = state.coordinator.prepare(signRequest(id), reply)
        if (state.closed) {
            assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.PROTOCOL_FAILED), result)
            assertEquals(SigningUiState.Idle, state.coordinator.state.value)
        } else if (result is SigningPreparationResult.Ready) {
            state.currentId = id
        }
    }

    private fun newCoordinator(
        session: CertificateSession,
        engine: LocalSignatureEngine,
        scheduler: SigningExpiryScheduler = SigningExpiryScheduler { _, _ -> SigningExpiryHandle {} },
        adapter: SigningProtocolAdapter = StubAdapter,
    ): SigningCoordinator = SigningCoordinator(
        certificateSession = session,
        adapter = adapter,
        localSignatureEngine = engine,
        currentOrigin = { TRUSTED_ORIGIN },
        expiryScheduler = scheduler,
        pendingStore = PendingSignRequestStore(monotonicNanos = { 0L }),
        monotonicNanos = { 0L },
    )

    private fun signRequest(id: UUID): NormalizedSignRequest = NormalizedSignRequest(
        requestId = id,
        protocolId = JuntaTriPhaseAdapter.ID,
        context = SigningContext(
            profileId = "junta-andalucia",
            profileVersion = 1,
            origin = TRUSTED_ORIGIN,
            navigationId = NavigationId("local-test"),
            observedAt = TestCertificateFactory.now,
        ),
        algorithm = SigningAlgorithm.SHA256_WITH_RSA,
        format = SigningFormat.CADES,
        safeDescription = "Solicitud",
        payload = MiniAppletPayloadCodec.encode(
            byteArrayOf(1),
            "serverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}",
        ),
        observedAtMonotonicNanos = 0L,
    )

    private class SeededRunState(
        val session: CertificateSession,
        val coordinator: SigningCoordinator,
        val timers: MutableList<() -> Unit>,
        var currentId: UUID,
    ) {
        val replies = mutableListOf<CountingReply>()
        var closed = false
    }

    private enum class StepAction {
        PREPARE,
        CONFIRM,
        CANCEL_USER,
        CANCEL_LOCK,
        FIRE_TIMER,
        REUNLOCK,
        DISMISS,
        CLOSE,
    }

    private class CountingReply(override val requestId: UUID) : SigningReplySink {
        private val failures = mutableListOf<SigningErrorCode>()
        val successCount = AtomicInteger()
        val abandonCount = AtomicInteger()

        @Synchronized
        fun failuresSnapshot(): List<SigningErrorCode> = failures.toList()

        @Synchronized
        fun totalReplies(): Int = successCount.get() + failures.size + abandonCount.get()

        override fun success(signature: LocalSignature, certificateDer: ByteArray): Boolean {
            successCount.incrementAndGet()
            return true
        }

        @Synchronized
        override fun failure(code: SigningErrorCode): Boolean = failures.add(code)

        override fun abandon(): Boolean {
            abandonCount.incrementAndGet()
            return true
        }
    }

    private object StubAdapter : SigningProtocolAdapter {
        override val id: SigningProtocolId = JuntaTriPhaseAdapter.ID

        override suspend fun prepare(
            request: NormalizedSignRequest,
            certificateChain: List<X509Certificate>,
        ): ProtocolPrepareResult = ProtocolPrepareResult.Success(
            PreSignResult(
                request,
                byteArrayOf(1),
                object : PreSignState {
                    override fun close() = Unit
                },
            ),
        )

        override suspend fun complete(
            request: NormalizedSignRequest,
            preSign: PreSignResult,
            localSignature: LocalSignature,
        ): ProtocolCompletionResult {
            checkNotNull(preSign.consumeState(request)).close()
            return ProtocolCompletionResult.Success(LocalSignature(byteArrayOf(2)))
        }
    }

    private companion object {
        const val SEED_STATE_MACHINE = 13_006
        const val SEQUENCE_COUNT = 24
        const val STEPS_PER_SEQUENCE = 24
        const val SHA_256_BYTES = 32
        const val INVALID_FINGERPRINT_BYTES = 16
        const val HTTPS_PORT = 443
        const val CONCURRENT_TIMEOUT_MS = 5_000L
        val FIXED_CLOCK: Clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)
        val TRUSTED_ORIGIN = TrustedOrigin("https", "www.juntadeandalucia.es", HTTPS_PORT)
    }
}
