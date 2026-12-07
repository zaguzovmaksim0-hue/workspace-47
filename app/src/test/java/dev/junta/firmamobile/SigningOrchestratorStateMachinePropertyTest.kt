package dev.junta.firmamobile

import dev.junta.firmamobile.browser.BatchBridgeSigningRoutes
import dev.junta.firmamobile.browser.MiniAppletBridgeRequest
import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.network.ProfileHttpTransport
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.signing.BatchSigningCoordinator
import dev.junta.firmamobile.signing.JcaLocalSignatureEngine
import dev.junta.firmamobile.signing.JuntaTriPhaseAdapter
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.MelillaBatchProtocolAdapter
import dev.junta.firmamobile.signing.NormalizedSignRequest
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.SigningCancelReason
import dev.junta.firmamobile.signing.SigningContext
import dev.junta.firmamobile.signing.SigningCoordinator
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningExpiryHandle
import dev.junta.firmamobile.signing.SigningFormat
import dev.junta.firmamobile.signing.SigningReplySink
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.signing.syntheticIdentity
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningOrchestratorStateMachinePropertyTest {
    @Test
    fun lazyRegistrationOwnsTheSlotBeforeStartAndThroughCancellationHandoff() {
        val registry = SigningJobRegistry()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val starts = AtomicInteger()
        val first = scope.launch(start = CoroutineStart.LAZY) { starts.incrementAndGet() }
        val duplicate = Job()
        val id = UUID(0L, 1L)
        try {
            assertTrue(registry.register(id, first))
            assertFalse(registry.register(id, duplicate))
            assertSame(first, registry.takeForCancellation(id, coordinatorAccepted = true))
            assertNull(registry.takeForCancellation(id, coordinatorAccepted = true))
            assertFalse(registry.register(id, duplicate))
            first.cancel()
            assertTrue(first.isCompleted)
            assertFalse(registry.register(id, first))
            assertTrue(registry.register(id, duplicate))
            assertEquals(0, starts.get())
        } finally {
            first.cancel()
            duplicate.cancel()
            scope.cancel()
        }
    }

    @Test
    fun dismissalAndSecondGlobalCancellationCannotReleaseADrainingJob() = Harness().use { h ->
        val first = UUID(0, 1)
        val reply = h.start(first)
        h.signing.confirmSigning(first)
        h.signing.cancelSigning(SigningCancelReason.NAVIGATION)
        h.signing.dismissSigningState()
        h.signing.cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
        assertTrue(h.signing.hasOwner())
        assertEquals(listOf(SigningErrorCode.NAVIGATION_CHANGED), reply.failures)
        val next = UUID(0, 2)
        assertEquals(listOf(SigningErrorCode.PROTOCOL_FAILED), h.start(next).failures)
        h.dispatcher.drain()
        assertFalse(h.signing.hasOwner())
        assertTrue(h.start(next).failures.isEmpty())
        assertEquals(SigningUiState.Idle, h.signing.visibleState(SigningUiState.Completed(first), SigningUiState.Idle))
    }

    @Test
    fun callbacksAfterHostCloseCannotStartANewOperation() = Harness().use { h ->
        h.signing.close()
        val reply = h.start(UUID(0, 5))
        assertEquals(listOf(SigningErrorCode.PROTOCOL_FAILED), reply.failures)
        assertFalse(h.signing.hasOwner())
    }

    @Test
    fun seededSigningEventsMatchExclusiveOwnershipAndSingleReply() = Harness().use { h ->
        val random = Random(0x51_47_04)
        var pending: Reply? = null
        var confirmed = false
        var retired = UUID(0L, -1L)
        val seen = mutableSetOf<Event>()
        repeat(450) { step ->
            val event = Event.entries.random(random)
            seen.add(event)
            when (event) {
                Event.START -> {
                    val reply = h.start(UUID(0L, step + 1L))
                    if (pending == null) {
                        pending = reply
                        assertTrue(reply.failures.isEmpty())
                    } else assertEquals(listOf(SigningErrorCode.PROTOCOL_FAILED), reply.failures)
                }
                Event.CONFIRM, Event.DOUBLE_CONFIRM -> pending?.let { active ->
                    repeat(if (event == Event.CONFIRM) 1 else 2) { h.signing.confirmSigning(active.requestId) }
                    confirmed = true
                }
                Event.CANCEL, Event.LOCK, Event.NAVIGATE -> {
                    val reason = event.reason()
                    h.signing.cancelSigning(reason)
                    h.dispatcher.drain()
                    pending?.let {
                        assertEquals(listOf(reason.code), it.failures)
                        retired = it.requestId
                    }
                    pending = null
                    confirmed = false
                }
                Event.STALE_CALLBACK -> {
                    h.signing.confirmSigning(retired)
                    h.signing.cancelSigning(SigningCancelReason.JAVASCRIPT, retired)
                    h.expiries[retired]?.invoke()
                    h.signing.dismissSigningState()
                }
            }
            assertEquals("event=$event step=$step", pending != null, h.signing.hasOwner())
            assertEquals(if (confirmed) 1 else 0, h.dispatcher.size)
            val actual = h.signing.visibleState(h.signing.ordinaryState.value, h.signing.batchState.value)
            assertEquals(pending?.requestId, (actual as? SigningUiState.AwaitingConfirmation)?.requestId)
        }
        assertEquals(Event.entries.toSet(), seen)
    }

    @Test
    fun catalogHandoffKeepsOutgoingPresentationUntilItsDisposal() {
        val nav = AppNavigationState()
        nav.showCatalog()
        val sessionId = nav.openBrowser(null, ENTRY)
        assertEquals(ENTRY, nav.resolveBrowserSession(sessionId)?.entryUrl)

        nav.showCatalog()

        assertEquals(AppDestination.Catalog, nav.destination)
        assertNull(nav.activeBrowserSessionId)
        // The old composable can still read its presentation without redirecting the host.
        assertEquals(ENTRY, nav.resolveBrowserSession(sessionId)?.entryUrl)
        nav.invalidateBrowserSession(sessionId)
        assertNull(nav.resolveBrowserSession(sessionId))
        assertEquals(AppDestination.Catalog, nav.destination)
    }

    @Test
    fun unknownProfilesAndDelayedDisposalDoNotReplaceNewerNavigation() {
        val nav = AppNavigationState()
        val first = nav.openBrowser(null, ENTRY)
        assertEquals(ENTRY, nav.resolveBrowserSession(first)?.entryUrl)
        val denied = nav.openBrowser(ProfileId("missing-profile"), ENTRY)
        assertNull(nav.resolveBrowserSession(denied))
        assertEquals(first, nav.activeBrowserSessionId)

        val second = nav.openBrowser(null, ENTRY)
        val third = nav.openBrowser(null, ENTRY)
        assertNull(nav.resolveBrowserSession(second))
        assertEquals(ENTRY, nav.resolveBrowserSession(first)?.entryUrl)
        nav.invalidateBrowserSession(first)
        assertNull(nav.resolveBrowserSession(first))
        assertEquals(third, nav.activeBrowserSessionId)

        nav.clearBrowserSessions()
        assertNull(nav.activeBrowserSessionId)
        assertEquals(AppDestination.Certificate, nav.destination)
        assertNull(nav.resolveBrowserSession(third))
    }

    @Test
    fun clearAllInvalidatesCurrentAndRetiringPresentationHandlesImmediately() {
        val nav = AppNavigationState()
        val first = nav.openBrowser(null, ENTRY)
        assertEquals(ENTRY, nav.resolveBrowserSession(first)?.entryUrl)
        val second = nav.openBrowser(null, ENTRY)
        assertEquals(ENTRY, nav.resolveBrowserSession(second)?.entryUrl)

        nav.clearBrowserSessions()

        assertNull(nav.resolveBrowserSession(first))
        assertNull(nav.resolveBrowserSession(second))
        assertNull(nav.activeBrowserSessionId)
        assertEquals(AppDestination.Certificate, nav.destination)
    }

    @Test
    fun seededNavigationSeparatesAuthorityFromOutgoingPresentation() {
        val nav = AppNavigationState()
        val random = Random(0x42_47_04)
        val ids = mutableListOf<String>()
        val rendered = mutableSetOf<String>()
        var current: String? = null
        repeat(180) {
            when (random.nextInt(7)) {
                0, 1 -> {
                    val id = nav.openBrowser(null, ENTRY)
                    assertEquals(4, UUID.fromString(id).version())
                    assertFalse(ids.contains(id))
                    ids.add(id)
                    current = id
                }
                2 -> current?.let { id ->
                    assertEquals(ENTRY, nav.resolveBrowserSession(id)?.entryUrl)
                    rendered.add(id)
                }
                3 -> {
                    nav.showCatalog()
                    current = null
                }
                4 -> {
                    nav.showCertificate()
                    current = null
                }
                5 -> ids.randomOrNull(random)?.let { stale ->
                    nav.invalidateBrowserSession(stale)
                    rendered.remove(stale)
                    if (current == stale) current = null
                }
                else -> {
                    nav.clearBrowserSessions()
                    rendered.clear()
                    current = null
                }
            }
            assertEquals(current, nav.activeBrowserSessionId)
            for (id in ids) if (id != current) {
                val expected = ENTRY.takeIf { id in rendered }
                assertEquals(expected, nav.resolveBrowserSession(id)?.entryUrl)
            }
        }
    }

    private enum class Event {
        START, CONFIRM, DOUBLE_CONFIRM, CANCEL, LOCK, NAVIGATE, STALE_CALLBACK;

        fun reason(): SigningCancelReason = when (this) {
            CANCEL -> SigningCancelReason.USER
            LOCK -> SigningCancelReason.CERTIFICATE_LOCKED
            NAVIGATE -> SigningCancelReason.NAVIGATION
            else -> error("Not a cancellation event")
        }
    }

    /** Dispatch is explicitly stepped: confirm queues once; cancellation can win before dequeue. */
    private class ManualDispatcher : CoroutineDispatcher() {
        private val queued = ArrayDeque<Runnable>()
        val size get() = queued.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { queued.addLast(block) }
        fun drain() {
            while (queued.isNotEmpty()) queued.removeFirst().run()
        }
    }

    private class Reply(override val requestId: UUID) : SigningReplySink {
        val failures = mutableListOf<SigningErrorCode>()
        override fun failure(code: SigningErrorCode) = failures.add(code)
        override fun abandon() = true
        override fun success(signature: LocalSignature, certificateDer: ByteArray): Boolean =
            error("Cancelled synthetic operation must not sign")
    }

    private class Harness : AutoCloseable {
        val dispatcher = ManualDispatcher()
        val expiries = mutableMapOf<UUID, () -> Unit>()
        private val scope = CoroutineScope(SupervisorJob() + dispatcher)
        private val origin = TrustedOrigin("https", "www.juntadeandalucia.es", 443)
        private val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        private val session = CertificateSession(clock).apply { unlock(syntheticIdentity()) }
        private val transport = ProfileHttpTransport { _, _ -> error("No network in state-machine tests") }
        private val engine = JcaLocalSignatureEngine()
        private var incoming = UUID(0, 0)
        private val ordinary = SigningCoordinator(
            certificateSession = session, adapter = JuntaTriPhaseAdapter(transport), localSignatureEngine = engine,
            currentOrigin = { origin }, clock = clock,
            expiryScheduler = { _, action -> expiries[incoming] = action; SigningExpiryHandle {} },
        )
        private val batch = BatchSigningCoordinator(
            certificateSession = session, adapter = MelillaBatchProtocolAdapter(transport),
            localSignatureEngine = engine, currentOrigin = { null },
            expiryScheduler = { _, _ -> SigningExpiryHandle {} },
            profileDisplayName = "synthetic", compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        )
        val signing = SigningOrchestrator(
            ordinary, batch, BatchBridgeSigningRoutes(BuiltInSiteProfiles.runtimeRegistry),
            scope, { false }, { _, _, _ -> },
        )

        fun start(id: UUID): Reply {
            incoming = id
            val request = NormalizedSignRequest(
                requestId = id, protocolId = JuntaTriPhaseAdapter.ID,
                context = SigningContext(
                    profileId = "junta-andalucia", profileVersion = 1, origin = origin,
                    navigationId = NavigationId("123e4567-e89b-42d3-a456-426614174001"),
                    navigationEpoch = 0L, observedAt = clock.instant(),
                ),
                algorithm = SigningAlgorithm.SHA256_WITH_RSA, format = SigningFormat.CADES,
                safeDescription = "Synthetic", payload = byteArrayOf(1, 2, 3),
            )
            return Reply(id).also { signing.prepareMiniAppletSigning(MiniAppletBridgeRequest(request), it) }
        }

        override fun close() {
            signing.close()
            scope.cancel()
            dispatcher.drain()
            session.lock()
        }
    }

    private companion object {
        val ENTRY = URI("https://public.example/document?private=synthetic")
    }
}
