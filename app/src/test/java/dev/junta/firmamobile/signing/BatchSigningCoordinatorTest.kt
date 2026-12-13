package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.CompatibilityStatus
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class BatchSigningCoordinatorTest {
    private val clock = Clock.fixed(NOW, ZoneOffset.UTC)
    private val identity = syntheticIdentity()
    private val session = CertificateSession(clock).apply { unlock(identity) }
    private val timeline = mutableListOf<String>()
    private val adapter = RecordingBatchAdapter(timeline)
    private val engine = RecordingBatchEngine(timeline)
    private val expiryScheduler = RecordingExpiryScheduler()
    private val coordinator = BatchSigningCoordinator(
        certificateSession = session,
        adapter = adapter,
        localSignatureEngine = engine,
        currentOrigin = { MELILLA_ORIGIN },
        currentNavigationEpoch = { NAVIGATION_EPOCH },
        expiryScheduler = expiryScheduler,
        profileDisplayName = "Sede Electrónica de Melilla",
        compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
    )

    @Test
    fun ecCertificateIsRejectedAtPrepareBeforeAnyAdapterOrEngineUse() {
        val ecCoordinator = BatchSigningCoordinator(
            certificateSession = CertificateSession(clock).apply { unlock(syntheticEcIdentity("secp384r1")) },
            adapter = adapter,
            localSignatureEngine = engine,
            currentOrigin = { MELILLA_ORIGIN },
            currentNavigationEpoch = { NAVIGATION_EPOCH },
            expiryScheduler = expiryScheduler,
            profileDisplayName = "Sede Electrónica de Melilla",
            compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        )
        val reply = RecordingBatchReply(REQUEST_ID, timeline)

        val result = ecCoordinator.prepare(request(), reply)

        assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY), result)
        assertEquals(listOf("failure:UNSUPPORTED_CERTIFICATE_KEY"), timeline)
    }

    @Test
    fun preparePublishesSafeBatchConfirmationWithoutNetworkOrPrivateKeyUse() {
        val reply = RecordingBatchReply(REQUEST_ID, timeline)

        val result = coordinator.prepare(request(), reply)

        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), result)
        val state = coordinator.state.value as SigningUiState.AwaitingConfirmation
        assertEquals(REQUEST_ID, state.requestId)
        assertEquals("sede.melilla.es", state.siteHost)
        assertEquals("Sede Electrónica de Melilla", state.profileName)
        assertEquals(CompatibilityStatus.VERIFIED_CONTRACT, state.compatibilityStatus)
        assertEquals(SigningOperationDescription.Batch(2), state.operationDescription)
        assertEquals(listOf("doc-a", "doc-b"), state.batchDocumentReview?.documentLabels)
        assertEquals("CAdES", state.format)
        assertEquals("SHA256withRSA", state.algorithm)
        assertEquals(identity.summary.ownerName, state.certificateOwner)
        assertFalse(state.requiresLegacySha1Warning)
        assertTrue(adapter.events.isEmpty())
        assertTrue(engine.events.isEmpty())
        assertTrue(reply.events.isEmpty())
        assertEquals(1, expiryScheduler.scheduled.size)
        val rendered = state.toString()
        assertFalse(rendered.contains(OPERATION_ID))
        assertFalse(rendered.contains(PRE_URL))
        assertFalse(rendered.contains(POST_URL))
        assertFalse(rendered.contains("doc-a"))
        assertFalse(rendered.contains("doc-b"))
    }

    @Test
    fun preparePublishesBoundedIdentifiersInRequestOrderWithoutReferencesOrInputs() {
        val documents = listOf(
            NormalizedBatchSigningDocument(
                "z-last", "https://example.invalid/private?token=secret", BatchSigningFormat.CADES,
            ),
            NormalizedBatchSigningDocument(
                "\u202Ereport-\u2066A\u2069", "secret-document-content", BatchSigningFormat.PADES,
            ),
            NormalizedBatchSigningDocument(
                "\uD83D\uDE00".repeat(256) + "tail", "secret-digest-or-envelope", BatchSigningFormat.XADES,
            ),
            NormalizedBatchSigningDocument("\u2066", "secret-reference", BatchSigningFormat.CADES),
        )
        val reply = RecordingBatchReply(REQUEST_ID, timeline)

        assertEquals(
            SigningPreparationResult.Ready(REQUEST_ID),
            coordinator.prepare(request(documents = documents), reply),
        )

        val state = coordinator.state.value as SigningUiState.AwaitingConfirmation
        val review = checkNotNull(state.batchDocumentReview)
        assertEquals(
            listOf("z-last", "report-A", "\uD83D\uDE00".repeat(255) + "\u2026", ""),
            review.documentLabels,
        )
        assertEquals(SigningOperationDescription.Batch(4), state.operationDescription)
        assertEquals("BatchSigningDocumentReview(count=4)", review.toString())
        documents.forEach { document ->
            assertFalse(review.documentLabels.any { it.contains(document.dataReference) })
            assertFalse(state.toString().contains(document.dataReference))
        }
        assertTrue(adapter.events.isEmpty())
        assertTrue(engine.events.isEmpty())
        assertTrue(reply.events.isEmpty())
        assertTrue(timeline.isEmpty())
    }

    @Test
    fun aSingleDocumentBatchStillPublishesAReview() {
        val documents = listOf(
            NormalizedBatchSigningDocument("only-doc", "secret-reference", BatchSigningFormat.CADES),
        )
        val reply = RecordingBatchReply(REQUEST_ID, timeline)

        assertEquals(
            SigningPreparationResult.Ready(REQUEST_ID),
            coordinator.prepare(request(documents = documents), reply),
        )

        val state = coordinator.state.value as SigningUiState.AwaitingConfirmation
        assertEquals(listOf("only-doc"), state.batchDocumentReview?.documentLabels)
        assertEquals(SigningOperationDescription.Batch(1), state.operationDescription)
        assertTrue(timeline.isEmpty())
    }

    @Test
    fun prepareKeepsEveryDocumentAtTheBatchLimitAndPublishesAnImmutableSnapshot() {
        val documents = (1..128).map { index ->
            NormalizedBatchSigningDocument("doc-$index", "secret-reference-$index", BatchSigningFormat.CADES)
        }
        val reply = RecordingBatchReply(REQUEST_ID, timeline)
        assertEquals(
            SigningPreparationResult.Ready(REQUEST_ID),
            coordinator.prepare(request(documents = documents), reply),
        )

        val state = coordinator.state.value as SigningUiState.AwaitingConfirmation
        val labels = checkNotNull(state.batchDocumentReview).documentLabels
        assertEquals(128, labels.size)
        assertEquals("doc-1", labels.first())
        assertEquals("doc-128", labels.last())
        assertEquals(SigningOperationDescription.Batch(128), state.operationDescription)
        org.junit.Assert.assertThrows(UnsupportedOperationException::class.java) {
            (labels as MutableList<String>).clear()
        }
        assertEquals(128, labels.size)
        assertTrue(timeline.isEmpty())
    }

    @Test
    fun prepareUsesConfiguredProfileRegistryForConfirmationMetadata() {
        val registryCoordinator = BatchSigningCoordinator(
            certificateSession = session,
            adapter = adapter,
            localSignatureEngine = engine,
            currentOrigin = { MELILLA_ORIGIN },
            currentNavigationEpoch = { NAVIGATION_EPOCH },
            expiryScheduler = RecordingExpiryScheduler(),
            profileDisplayName = "must-not-be-shown",
            compatibilityStatus = CompatibilityStatus.EXPERIMENTAL,
            profileRegistry = BuiltInSiteProfiles.runtimeRegistry,
        )
        val reply = RecordingBatchReply(REQUEST_ID, timeline)

        try {
            assertEquals(
                SigningPreparationResult.Ready(REQUEST_ID),
                registryCoordinator.prepare(request(), reply),
            )
            val state = registryCoordinator.state.value as SigningUiState.AwaitingConfirmation
            assertEquals("Ciudad Autónoma de Melilla — Sede Electrónica", state.profileName)
            assertEquals(CompatibilityStatus.VERIFIED_CONTRACT, state.compatibilityStatus)
        } finally {
            registryCoordinator.close()
        }
    }

    @Test
    fun prepareAndConfirmResolveTheExactAdapterForTheOwnedRequest() = runBlocking {
        val secondaryTimeline = mutableListOf<String>()
        val secondaryId = SigningProtocolId("extremadura-sta-batch-v1")
        val secondaryAdapter = RecordingBatchAdapter(secondaryTimeline, secondaryId)
        val secondaryCoordinator = BatchSigningCoordinator(
            certificateSession = session,
            adapter = adapter,
            adapterResolver = { id ->
                when (id) {
                    adapter.id -> adapter
                    secondaryAdapter.id -> secondaryAdapter
                    else -> null
                }
            },
            localSignatureEngine = RecordingBatchEngine(secondaryTimeline),
            currentOrigin = { MELILLA_ORIGIN },
            currentNavigationEpoch = { NAVIGATION_EPOCH },
            expiryScheduler = RecordingExpiryScheduler(),
            profileDisplayName = "STA batch test",
            compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        )
        val secondaryRequestId = UUID.fromString("123e4567-e89b-42d3-a456-426614174199")
        val secondaryRequest = request(
            requestId = secondaryRequestId,
            protocolId = secondaryId,
        )
        val reply = RecordingBatchReply(secondaryRequestId, secondaryTimeline)

        try {
            assertEquals(
                SigningPreparationResult.Ready(secondaryRequestId),
                secondaryCoordinator.prepare(secondaryRequest, reply),
            )
            assertTrue(adapter.events.isEmpty())

            assertEquals(
                SigningExecutionResult.Delivered(secondaryRequestId),
                secondaryCoordinator.confirm(secondaryRequestId),
            )
            assertEquals(listOf("prepare", "complete"), secondaryAdapter.events)
            assertTrue(adapter.events.isEmpty())
        } finally {
            secondaryCoordinator.close()
        }
    }

    @Test
    fun confirmSignsEveryPresignInputInOrderAndDeliversOneFinalResponse() = runBlocking {
        val reply = RecordingBatchReply(REQUEST_ID, timeline)
        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), coordinator.prepare(request(), reply))

        val result = coordinator.confirm(REQUEST_ID)

        assertEquals(SigningExecutionResult.Delivered(REQUEST_ID), result)
        assertEquals(
            listOf("prepare", "sign:pre-one", "sign:pre-two", "complete", "success"),
            timeline,
        )
        assertEquals(
            listOf("pk1-pre-one", "pk1-pre-two"),
            adapter.completedSignatures.single(),
        )
        assertTrue(engine.identities.all { it.summary == identity.summary && it.chain == identity.chain })
        assertEquals(
            listOf(SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA256_WITH_RSA),
            engine.algorithms,
        )
        assertEquals(FINAL_RESPONSE, reply.deliveredResponse)
        assertEquals(SigningUiState.Completed(REQUEST_ID), coordinator.state.value)
    }

    @Test
    fun closingInsideSuccessPreventsLateCompletion() = assertClosedDuringReply(delivered = true)

    @Test
    fun closingInsideRejectedDeliveryPreventsLateFailure() = assertClosedDuringReply(delivered = false)

    private fun assertClosedDuringReply(delivered: Boolean) = runBlocking {
        val reply = RecordingBatchReply(REQUEST_ID, timeline) {
            coordinator.close()
            assertEquals(SigningUiState.Idle, coordinator.state.value)
            delivered
        }
        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), coordinator.prepare(request(), reply))
        val result = coordinator.confirm(REQUEST_ID)
        val expected = if (delivered) SigningExecutionResult.Delivered(REQUEST_ID)
        else SigningExecutionResult.Failed(SigningErrorCode.RESULT_DELIVERY_FAILED)
        assertEquals(expected, result)
        assertEquals(listOf("success"), reply.events)
        assertEquals(SigningUiState.Idle, coordinator.state.value)
    }

    @Test
    fun closingInsideFailurePreventsLateErrorState() = runBlocking {
        val reply = RecordingBatchReply(REQUEST_ID, timeline) {
            coordinator.close()
            true
        }
        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), coordinator.prepare(request(), reply))
        session.lock()
        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.CERTIFICATE_LOCKED), coordinator.confirm(REQUEST_ID))
        assertEquals(listOf("failure:CERTIFICATE_LOCKED"), reply.events)
        assertEquals(SigningUiState.Idle, coordinator.state.value)
    }

    @Test
    fun lockingBetweenItemsRevokesTheAlreadyIssuedKeyView() = runBlocking {
        val reply = RecordingBatchReply(REQUEST_ID, timeline)
        val jca = JcaLocalSignatureEngine()
        val outcomes = mutableListOf<Boolean>()
        engine.signAction = { bytes, view, algorithm ->
            // Revocation after the coordinator's last validation, before the second key entry.
            if (outcomes.size == 1) session.lock()
            jca.sign(bytes, view, algorithm).also { outcomes += it is LocalSignatureResult.Success }
        }
        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), coordinator.prepare(request(), reply))
        val result = coordinator.confirm(REQUEST_ID)
        assertEquals(listOf(true, false), outcomes)
        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.LOCAL_SIGNATURE_FAILED), result)
        assertEquals(listOf("prepare"), adapter.events)
        assertEquals(listOf("failure:LOCAL_SIGNATURE_FAILED"), reply.events)
        assertTrue(adapter.completedSignatures.isEmpty())
    }

    @Test
    fun confirmRejectsForeignPresignOwnerBeforePrivateKeyOrCompletion() = runBlocking {
        val acceptedRequest = request()
        val foreignOwner = request()
        val ownershipTimeline = mutableListOf<String>()
        val ownershipAdapter = object : BatchSigningProtocolAdapter {
            override val id: SigningProtocolId = MelillaBatchProtocolAdapter.ID

            override fun prepare(
                request: NormalizedBatchSigningRequest,
                certificateChain: List<X509Certificate>,
            ): BatchProtocolPrepareResult {
                ownershipTimeline += "prepare"
                return BatchProtocolPrepareResult.Success(
                    BatchPreSignResult(
                        requestOwner = foreignOwner,
                        inputs = listOf(PRE_ONE.encodeToByteArray()),
                        state = RecordingBatchPreSignState(),
                    ),
                )
            }

            override fun complete(
                request: NormalizedBatchSigningRequest,
                preSign: BatchPreSignResult,
                localSignatures: List<LocalSignature>,
            ): BatchProtocolCompletionResult {
                ownershipTimeline += "complete"
                return BatchProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
            }
        }
        val ownershipEngine = object : LocalSignatureEngine {
            override fun sign(
                input: ByteArray,
                identity: UnlockedIdentity,
                algorithm: SigningAlgorithm,
            ): LocalSignatureResult {
                ownershipTimeline += "sign:${input.decodeToString()}"
                return LocalSignatureResult.Success(
                    LocalSignature("must-not-exist".encodeToByteArray()),
                )
            }
        }
        val ownershipCoordinator = BatchSigningCoordinator(
            certificateSession = session,
            adapter = ownershipAdapter,
            localSignatureEngine = ownershipEngine,
            currentOrigin = { MELILLA_ORIGIN },
            currentNavigationEpoch = { NAVIGATION_EPOCH },
            expiryScheduler = RecordingExpiryScheduler(),
            profileDisplayName = "Sede Electrónica de Melilla",
            compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        )
        val reply = RecordingBatchReply(REQUEST_ID, ownershipTimeline)

        try {
            assertEquals(
                SigningPreparationResult.Ready(REQUEST_ID),
                ownershipCoordinator.prepare(acceptedRequest, reply),
            )

            val result = ownershipCoordinator.confirm(REQUEST_ID)

            assertEquals(
                SigningExecutionResult.Failed(SigningErrorCode.PROTOCOL_FAILED),
                result,
            )
            assertEquals(
                listOf("prepare", "failure:PROTOCOL_FAILED"),
                ownershipTimeline,
            )
            assertEquals(
                SigningUiState.Failed(REQUEST_ID, SigningErrorCode.PROTOCOL_FAILED),
                ownershipCoordinator.state.value,
            )
        } finally {
            ownershipCoordinator.close()
            foreignOwner.close()
        }
    }

    @Test
    fun cancelledAndCompletedIdsCannotBeReusedOrAffectAnotherConsent() = runBlocking {
        val first = RecordingBatchReply(REQUEST_ID, timeline)
        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), coordinator.prepare(request(), first))
        assertTrue(coordinator.cancel(SigningCancelReason.USER, REQUEST_ID))
        assertReplayRejected(REQUEST_ID)

        val secondId = UUID(1, 2)
        val second = RecordingBatchReply(secondId, timeline)
        assertEquals(SigningPreparationResult.Ready(secondId), coordinator.prepare(request(secondId), second))
        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST), coordinator.confirm(REQUEST_ID))
        assertFalse(coordinator.cancel(SigningCancelReason.USER, REQUEST_ID))
        assertTrue(adapter.events.isEmpty())
        assertTrue(engine.events.isEmpty())
        assertTrue(second.events.isEmpty())
        assertEquals(SigningExecutionResult.Delivered(secondId), coordinator.confirm(secondId))
        assertReplayRejected(secondId)

        val thirdId = UUID(1, 3)
        val third = RecordingBatchReply(thirdId, timeline)
        assertEquals(SigningPreparationResult.Ready(thirdId), coordinator.prepare(request(thirdId), third))
        assertEquals(SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST), coordinator.confirm(secondId))
        assertFalse(coordinator.cancel(SigningCancelReason.USER, secondId))
        assertEquals(listOf("prepare", "complete"), adapter.events)
        assertEquals(2, engine.events.size)
        assertTrue(third.events.isEmpty())
        assertTrue(coordinator.cancel(SigningCancelReason.USER, thirdId))
    }

    @Test
    fun fullReplayLedgerRefusesNewConsentWithoutEvictingAnOldId() {
        BatchSigningCoordinator(
            session, adapter, localSignatureEngine = engine, currentOrigin = { MELILLA_ORIGIN },
            currentNavigationEpoch = { NAVIGATION_EPOCH }, expiryScheduler = expiryScheduler,
            profileDisplayName = "Melilla", compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        ).withMaxUsedRequestIdsForTesting(1).use { bounded ->
            val first = RecordingBatchReply(REQUEST_ID, timeline)
            assertEquals(SigningPreparationResult.Ready(REQUEST_ID), bounded.prepare(request(), first))
            assertTrue(bounded.cancel(SigningCancelReason.USER, REQUEST_ID))
            val fresh = UUID(1, 2)
            assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.PROTOCOL_FAILED),
                bounded.prepare(request(fresh), RecordingBatchReply(fresh, timeline)))
            assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.INVALID_REQUEST),
                bounded.prepare(request(), RecordingBatchReply(REQUEST_ID, timeline)))
            assertTrue(adapter.events.isEmpty())
            assertTrue(engine.events.isEmpty())
        }
    }

    @Test
    fun reviewedInputsCannotChangeBetweenConfirmationAndSigning() {
        val source = mutableListOf(
            NormalizedBatchSigningDocument("public-a", "ref-a", BatchSigningFormat.PADES),
            NormalizedBatchSigningDocument("public-b", "ref-b", BatchSigningFormat.PADES),
        )
        assertReviewedSnapshot(source)
    }

    @Test
    fun seededReviewedInputsStayFixedRegardlessOfCallerListLifetime() {
        val random = kotlin.random.Random(738492)
        repeat(40) {
            val docs = (1..random.nextInt(1, 129)).map { n ->
                NormalizedBatchSigningDocument("doc-" + n, "reference-" + random.nextInt(9999), BatchSigningFormat.CADES)
            }.toMutableList()
            assertReviewedSnapshot(docs)
        }
    }

    private fun assertReviewedSnapshot(source: MutableList<NormalizedBatchSigningDocument>) {
        val expected = source.toList()
        request(documents = source).use { request ->
            val review = BatchSigningDocumentReview(request.documents)
            source.clear()
            org.junit.Assert.assertThrows(UnsupportedOperationException::class.java) {
                (request.documents as MutableList<NormalizedBatchSigningDocument>).clear()
            }
            assertEquals(expected, request.documents)
            assertEquals(expected.map { it.id }, review.documentLabels)
        }
    }

    @Test
    fun partialReceiptIsDeliveredOnceWithoutShowingThatAllDocumentsWereSigned() = runBlocking {
        adapter.hasIncompleteDocuments = true
        val reply = RecordingBatchReply(REQUEST_ID, timeline)
        assertEquals(SigningPreparationResult.Ready(REQUEST_ID), coordinator.prepare(request(), reply))
        assertEquals(SigningExecutionResult.Delivered(REQUEST_ID), coordinator.confirm(REQUEST_ID))
        assertEquals(listOf("success"), reply.events)
        assertEquals(SigningUiState.Idle, coordinator.state.value)
    }

    private fun assertReplayRejected(id: UUID) {
        val replay = request(id)
        val reply = RecordingBatchReply(id, timeline)
        assertEquals(SigningPreparationResult.Rejected(SigningErrorCode.INVALID_REQUEST),
            coordinator.prepare(replay, reply))
        assertFalse(replay.isOpen())
        assertEquals(listOf("failure:INVALID_REQUEST"), reply.events)
    }

    private fun request(
        requestId: UUID = REQUEST_ID,
        protocolId: SigningProtocolId = MelillaBatchProtocolAdapter.ID,
        documents: List<NormalizedBatchSigningDocument>? = null,
    ): NormalizedBatchSigningRequest = NormalizedBatchSigningRequest(
        requestId = requestId,
        protocolId = protocolId,
        context = SigningContext(
            profileId = "melilla-sede",
            profileVersion = 2,
            origin = MELILLA_ORIGIN,
            navigationId = NavigationId(DOCUMENT_ID.toString()),
            navigationEpoch = NAVIGATION_EPOCH,
            observedAt = NOW,
        ),
        algorithm = SigningAlgorithm.SHA256_WITH_RSA,
        format = BatchSigningFormat.CADES,
        suboperation = "sign",
        stopOnError = false,
        operationId = OPERATION_ID,
        preSignerUrl = PRE_URL,
        postSignerUrl = POST_URL,
        documents = documents ?: listOf(
            NormalizedBatchSigningDocument(
                id = "doc-a",
                dataReference = "https://sede.melilla.es/sta/AutofirmaLote/getdata/${OPERATION_ID}/doc-a",
                format = BatchSigningFormat.CADES,
            ),
            NormalizedBatchSigningDocument(
                id = "doc-b",
                dataReference = "https://sede.melilla.es/sta/AutofirmaLote/getdata/${OPERATION_ID}/doc-b",
                format = BatchSigningFormat.PADES,
            ),
        ),
    )

    private class RecordingBatchAdapter(
        private val timeline: MutableList<String>,
        override val id: SigningProtocolId = MelillaBatchProtocolAdapter.ID,
    ) : BatchSigningProtocolAdapter {
        val events = mutableListOf<String>()
        val completedSignatures = mutableListOf<List<String>>()
        var hasIncompleteDocuments = false

        override fun prepare(
            request: NormalizedBatchSigningRequest,
            certificateChain: List<X509Certificate>,
        ): BatchProtocolPrepareResult {
            events += "prepare"
            timeline += "prepare"
            return BatchProtocolPrepareResult.Success(
                BatchPreSignResult(
                    requestOwner = request,
                    inputs = listOf(PRE_ONE.encodeToByteArray(), PRE_TWO.encodeToByteArray()),
                    state = RecordingBatchPreSignState(),
                ),
            )
        }

        override fun complete(
            request: NormalizedBatchSigningRequest,
            preSign: BatchPreSignResult,
            localSignatures: List<LocalSignature>,
        ): BatchProtocolCompletionResult {
            events += "complete"
            timeline += "complete"
            completedSignatures += localSignatures.map { signature ->
                signature.withBytes { it.decodeToString() }
            }
            return BatchProtocolCompletionResult.Success(
                BatchProtocolResponse(FINAL_RESPONSE.encodeToByteArray(), hasIncompleteDocuments),
            )
        }
    }

    private class RecordingBatchPreSignState : BatchPreSignState {
        override fun close() = Unit
    }

    private class RecordingBatchEngine(
        private val timeline: MutableList<String>,
    ) : LocalSignatureEngine {
        val events = mutableListOf<String>()
        val identities = mutableListOf<UnlockedIdentity>()
        val algorithms = mutableListOf<SigningAlgorithm>()
        var signAction: ((ByteArray, UnlockedIdentity, SigningAlgorithm) -> LocalSignatureResult)? = null

        override fun sign(
            input: ByteArray,
            identity: UnlockedIdentity,
            algorithm: SigningAlgorithm,
        ): LocalSignatureResult {
            val value = input.decodeToString()
            events += "sign:$value"
            identities += identity
            algorithms += algorithm
            timeline += "sign:$value"
            signAction?.let { return it(input, identity, algorithm) }
            return LocalSignatureResult.Success(
                LocalSignature("pk1-$value".encodeToByteArray()),
            )
        }
    }

    private class RecordingBatchReply(
        override val requestId: UUID,
        private val timeline: MutableList<String>,
        private val onReply: () -> Boolean = { true },
    ) : BatchSigningReplySink {
        val events = mutableListOf<String>()
        var deliveredResponse: String? = null

        override fun success(response: BatchProtocolResponse): Boolean {
            events += "success"
            timeline += "success"
            deliveredResponse = response.withBytes { it.decodeToString() }
            return onReply()
        }

        override fun failure(code: SigningErrorCode): Boolean {
            events += "failure:$code"
            timeline += "failure:$code"
            return onReply()
        }

        override fun abandon(): Boolean {
            events += "abandon"
            timeline += "abandon"
            return true
        }
    }

    private class RecordingExpiryScheduler : SigningExpiryScheduler {
        val scheduled = mutableListOf<Duration>()

        override fun schedule(delay: Duration, action: () -> Unit): SigningExpiryHandle {
            scheduled += delay
            return SigningExpiryHandle {}
        }
    }

    private companion object {
        val NOW: Instant = dev.junta.firmamobile.certificate.TestCertificateFactory.now
        val REQUEST_ID: UUID = UUID.fromString("123e4567-e89b-42d3-a456-426614174100")
        val DOCUMENT_ID: UUID = UUID.fromString("123e4567-e89b-42d3-a456-426614174101")
        val MELILLA_ORIGIN = TrustedOrigin("https", "sede.melilla.es", 443)
        const val NAVIGATION_EPOCH = 7L
        const val OPERATION_ID = "op-g54-a"
        const val PRE_URL = "https://sede.melilla.es/sta/AutofirmaLote/presign/op-g54-a"
        const val POST_URL = "https://sede.melilla.es/sta/AutofirmaLote/postsign/op-g54-a"
        const val PRE_ONE = "pre-one"
        const val PRE_TWO = "pre-two"
        const val FINAL_RESPONSE = "{\"result\":\"DONE_AND_SAVED\"}"
    }
}
