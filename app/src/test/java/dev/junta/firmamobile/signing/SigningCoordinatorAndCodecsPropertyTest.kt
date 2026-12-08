package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.TestCertificateFactory
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.network.ProfileHttpTransport
import dev.junta.firmamobile.network.SafeNetworkUrlPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.CompatibilityStatus
import java.nio.ByteBuffer
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningCoordinatorAndCodecsPropertyTest {
    @Test
    fun propertiesAreStrictUtf8AndDocumentComponentsKeepTheirOwnBound() {
        val random = Random(741_107)
        val alphabet = listOf("ø", "ñ", "e\u0301", "中", "🧾", "A", "\n", "=")
        repeat(72) {
            val document = random.nextBytes(random.nextInt(1, 200))
            val properties = List(random.nextInt(1, 32)) { alphabet.random(random) }.joinToString("")
            val frame = MiniAppletPayloadCodec.encode(document, properties)
            MiniAppletPayloadCodec.withDecoded(frame) { bytes, text ->
                assertArrayEquals(document, bytes)
                assertEquals(properties, text)
            }
            frame[frame.lastIndex] = 0xff.toByte()
            assertThrows(IllegalArgumentException::class.java) {
                MiniAppletPayloadCodec.withDecoded(frame) { _, _ -> error("Invalid text reached consumer") }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MiniAppletPayloadCodec.encode(byteArrayOf(1), "\uD800")
        }
        val limit = PendingSignRequestStore.MAX_PAYLOAD_BYTES
        MiniAppletPayloadCodec.withDecoded(directFrame(limit, 3)) { bytes, _ -> assertEquals(limit, bytes.size) }
        for (frame in listOf(directFrame(limit + 1, 0), directFrame(0, limit + 1))) {
            assertThrows(IllegalArgumentException::class.java) {
                MiniAppletPayloadCodec.withDecoded(frame) { _, _ -> error("Oversize component reached consumer") }
            }
        }
    }

    @Test
    fun paddedAndUnpaddedResponsesMustRepresentOneCanonicalOctetSequence() {
        val codec = JuntaTriPhaseCodec()
        val random = Random(741_108)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        repeat(96) { index ->
            val bytes = random.nextBytes(3 * random.nextInt(32) + 1 + index % 2)
            val bare = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            val padded = Base64.getUrlEncoder().encodeToString(bytes)
            for (valid in listOf(bare, padded)) {
                codec.parsePostResponse("OK NEWID=$valid".encodeToByteArray()).use { signature ->
                    signature.withBytes { assertArrayEquals(bytes, it) }
                }
            }
            val alias = bare.dropLast(1) + alphabet[alphabet.indexOf(bare.last()) + 1]
            val error = assertThrows(TriPhaseCodecException::class.java) {
                codec.parsePostResponse("OK NEWID=$alias".encodeToByteArray())
            }
            assertEquals(TriPhaseCodecError.RESPONSE_FORMAT_INVALID, error.code)
        }
    }

    @Test
    fun approvedSessionFormatSurvivesTheRoundTripForBothKindsOfSignature() {
        val identity = syntheticIdentity()
        val random = Random(741_109)
        for ((format, label) in listOf(SigningFormat.PADES to "PAdES", SigningFormat.CADES to "CAdES")) {
            val codec = JuntaTriPhaseCodec(
                expectedSigningFormat = format,
                wireFormat = if (format == SigningFormat.PADES) "pades" else label,
                expectedSessionFormat = label,
            )
            for (advertised in listOf(true, false)) {
                val attr = if (advertised) " format=\"$label\"" else ""
                val input = Base64.getEncoder().encodeToString(random.nextBytes(17))
                request(UUID(1, random.nextLong()), format).use { owner ->
                    assertSessionFormat(codec, owner, identity, attr, input)
                }
            }
        }
    }

    private fun assertSessionFormat(
        codec: JuntaTriPhaseCodec,
        owner: NormalizedSignRequest,
        identity: UnlockedIdentity,
        attr: String,
        input: String,
    ) {
        val entry = "<firma Id=\"e\"><param n=\"PRE\">$input</param></firma>"
        val wire = Base64.getUrlEncoder().encode("<xml><firmas$attr>$entry</firmas></xml>".encodeToByteArray())
        codec.decodeRequest(owner, identity.chain).use { decoded ->
            codec.parsePreResponse(decoded, wire).use { pre ->
                checkRoundTrippedSession(codec, owner, identity, pre, attr)
            }
        }
    }

    private fun checkRoundTrippedSession(
        codec: JuntaTriPhaseCodec,
        owner: NormalizedSignRequest,
        identity: UnlockedIdentity,
        pre: PreSignResult,
        attr: String,
    ) {
        val local = pre.withBytesToSign {
            JcaLocalSignatureEngine().sign(it, identity, SigningAlgorithm.SHA256_WITH_RSA)
        } as LocalSignatureResult.Success
        checkNotNull(pre.consumeState(owner)).use { state ->
            codec.buildPostRequest(state, local.signature).use { post ->
                val session = post.withBody { it.decodeToString().substringAfter("&session=").substringBefore('&') }
                val result = Base64.getUrlDecoder().decode(session).decodeToString()
                assertTrue(result.contains("<firmas$attr>"))
            }
        }
    }

    @Test
    fun expiryDuringSchedulerRegistrationNeverPublishesAStalePromptOrRepliesTwice() {
        val session = session()
        for (schedulerAlsoFails in listOf(false, true)) {
            val scheduler = SigningExpiryScheduler { _, action ->
                action()
                if (schedulerAlsoFails) error("test scheduler unavailable")
                SigningExpiryHandle {}
            }
            coordinator(session, scheduler).use { coordinator ->
                val reply = Reply(UUID(1, 1))
                val preparation = coordinator.prepare(request(reply.requestId), reply)
                assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.REQUEST_EXPIRED), preparation)
                val terminal = SigningUiState.Failed(reply.requestId, SigningErrorCode.REQUEST_EXPIRED)
                assertEquals(terminal, coordinator.state.value)
                assertEquals(listOf(SigningErrorCode.REQUEST_EXPIRED), reply.failures)
                assertEquals(
                    SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST),
                    runBlocking { coordinator.confirm(reply.requestId) },
                )
            }
        }
    }

    @Test
    fun completingOneRequestDoesNotClearTheNextRequestsConsent() = runBlocking {
        val next = Reply(UUID(1, 2))
        val first = Reply(UUID(1, 1))
        lateinit var coordinator: SigningCoordinator
        var submitted = false
        val store = PendingSignRequestStore(monotonicNanos = { 0L }, observer = SensitiveSigningCopyObserver {
            if (!submitted && coordinator.state.value == SigningUiState.Completed(first.requestId)) {
                submitted = true
                val preparation = coordinator.prepare(request(next.requestId), next)
                assertEquals(SigningPreparationResult.Ready(next.requestId), preparation)
            }
        })
        coordinator = coordinator(session(), SigningExpiryScheduler { _, _ -> SigningExpiryHandle {} }, store)
        coordinator.use {
            assertEquals(SigningPreparationResult.Ready(first.requestId), it.prepare(request(first.requestId), first))
            val duplicate = it.prepare(request(next.requestId), first)
            assertTrue(duplicate is SigningPreparationResult.Rejected)
            assertTrue(it.state.value is SigningUiState.AwaitingConfirmation)
            assertEquals(SigningExecutionResult.Delivered(first.requestId), it.confirm(first.requestId))
            assertTrue(submitted)
            assertEquals(SigningExecutionResult.Delivered(next.requestId), it.confirm(next.requestId))
            assertEquals(1, first.deliveries)
            assertEquals(1, next.deliveries)
            assertTrue(first.failures.isEmpty())
        }
    }

    @Test
    fun lateBatchTimersAndDuplicatePreparationsCannotOwnTheCurrentPrompt() = runBlocking {
        val schedules = mutableListOf<() -> Unit>()
        val scheduler = SigningExpiryScheduler { _, action -> schedules.add(action); SigningExpiryHandle {} }
        val transport = ProfileHttpTransport { _, _ -> error("No network before confirmation") }
        val adapter = MelillaBatchProtocolAdapter(transport)
        val coordinator = BatchSigningCoordinator(
            session(), adapter, localSignatureEngine = JcaLocalSignatureEngine(),
            currentOrigin = { trusted }, expiryScheduler = scheduler, monotonicNanos = { 0L },
            profileDisplayName = "Melilla", compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        )
        val random = Random(741_111)
        coordinator.use {
            repeat(32) {
                val owner = Reply(UUID(random.nextLong(), random.nextLong()))
                val first = batchRequest(owner.requestId, adapter.id)
                assertEquals(SigningPreparationResult.Ready(owner.requestId), coordinator.prepare(first, owner))
                assertTrue(coordinator.prepare(first, owner) is SigningPreparationResult.Rejected)
                assertTrue(first.isOpen())
                assertTrue(owner.failures.isEmpty())
                val staleTimer = schedules.last()
                assertTrue(coordinator.cancel(SigningCancelReason.USER, owner.requestId))
                val duplicate = Reply(owner.requestId)
                val replay = batchRequest(duplicate.requestId, adapter.id)
                assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.INVALID_REQUEST),
                    coordinator.prepare(replay, duplicate))
                assertFalse(replay.isOpen())
                val next = Reply(UUID(random.nextLong(), random.nextLong()))
                val second = batchRequest(next.requestId, adapter.id)
                assertEquals(SigningPreparationResult.Ready(next.requestId), coordinator.prepare(second, next))
                staleTimer.invoke()
                assertEquals(SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST),
                    coordinator.confirm(owner.requestId))
                assertFalse(coordinator.cancel(SigningCancelReason.USER, owner.requestId))
                assertTrue(coordinator.state.value is SigningUiState.AwaitingConfirmation)
                assertTrue(second.isOpen())
                assertTrue(next.failures.isEmpty())
                schedules.last().invoke()
                assertFalse(second.isOpen())
                assertEquals(listOf(SigningErrorCode.REQUEST_EXPIRED), next.failures)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fractionalMillisecondDeadlinesNeverFireEarly() = runTest {
        val random = Random(741_110)
        repeat(64) {
            val whole = random.nextLong(0, 40)
            var expired = false
            val duration = Duration.ofMillis(whole).plusNanos(random.nextLong(1, 1_000_000))
            CoroutineSigningExpiryScheduler(this).schedule(duration) { expired = true }
            advanceTimeBy(whole)
            runCurrent()
            assertFalse(expired)
            advanceTimeBy(1)
            runCurrent()
            assertTrue(expired)
        }
    }

    private fun directFrame(documentSize: Int, propertiesSize: Int) =
        ByteBuffer.allocate(12 + documentSize + propertiesSize)
            .putInt(0x4A464D31).putInt(documentSize).putInt(propertiesSize).array()

    private fun coordinator(
        session: CertificateSession,
        scheduler: SigningExpiryScheduler,
        store: PendingSignRequestStore = PendingSignRequestStore(monotonicNanos = { 0L }),
    ) = SigningCoordinator(
        certificateSession = session, adapter = OfflineAdapter, localSignatureEngine = JcaLocalSignatureEngine(),
        currentOrigin = { trusted }, expiryScheduler = scheduler, pendingStore = store, monotonicNanos = { 0L },
    )

    private fun session() = CertificateSession(Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)).apply {
        unlock(syntheticIdentity())
    }

    private fun request(id: UUID, format: SigningFormat = SigningFormat.CADES) = NormalizedSignRequest(
        requestId = id, protocolId = JuntaTriPhaseAdapter.ID, context = context(),
        algorithm = SigningAlgorithm.SHA256_WITH_RSA, format = format, safeDescription = "Solicitud",
        payload = MiniAppletPayloadCodec.encode(
            byteArrayOf(1), "serverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}",
        ),
        observedAtMonotonicNanos = 0L,
    )

    private fun batchRequest(id: UUID, protocol: SigningProtocolId) = NormalizedBatchSigningRequest(
        requestId = id, protocolId = protocol, context = context(), algorithm = SigningAlgorithm.SHA256_WITH_RSA,
        format = BatchSigningFormat.CADES, suboperation = "sign", stopOnError = false, operationId = "batch-01",
        preSignerUrl = "https://sede.melilla.es/pre", postSignerUrl = "https://sede.melilla.es/post",
        documents = listOf(NormalizedBatchSigningDocument("doc-01", "receipt", BatchSigningFormat.CADES)),
    )

    private fun context() = SigningContext(
        profileId = "junta-andalucia", profileVersion = 1, origin = trusted,
        navigationId = NavigationId("local-test"), observedAt = TestCertificateFactory.now,
    )

    private val trusted = TrustedOrigin("https", "www.juntadeandalucia.es", 443)

    private class Reply(override val requestId: UUID) : SigningReplySink, BatchSigningReplySink {
        val failures = mutableListOf<SigningErrorCode>()
        var deliveries = 0

        override fun failure(code: SigningErrorCode) = failures.add(code)
        override fun abandon() = true
        override fun success(response: BatchProtocolResponse) = true
        override fun success(signature: LocalSignature, certificateDer: ByteArray): Boolean {
            deliveries++
            return true
        }
    }

    private object OfflineAdapter : SigningProtocolAdapter {
        override val id = JuntaTriPhaseAdapter.ID
        override suspend fun prepare(request: NormalizedSignRequest, certificateChain: List<X509Certificate>) =
            ProtocolPrepareResult.Success(PreSignResult(request, byteArrayOf(1), object : PreSignState {
                override fun close() = Unit
            }))

        override suspend fun complete(
            request: NormalizedSignRequest,
            preSign: PreSignResult,
            localSignature: LocalSignature,
        ): ProtocolCompletionResult {
            checkNotNull(preSign.consumeState(request)).close()
            return ProtocolCompletionResult.Success(LocalSignature(byteArrayOf(2)))
        }
    }
}
