package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentController
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaRelayStore
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser
import dev.junta.firmamobile.afirma.servlet.AfirmaServletParseResult
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaOperation
import dev.junta.firmamobile.afirma.servlet.RelayResultTransport
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Synthetic component integration: real admission, consent, CAdES and relay store.
 * The WebView document-start hooks themselves are exercised by androidTest. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ZeroMatryoshkaNativeAcceptanceTest {
    @Test fun profiledDirectSignsOnlyAfterConsent() = exercise(true, Route.DIRECT)
    @Test fun unprofiledDirectSignsOnlyAfterConsent() = exercise(false, Route.DIRECT)
    @Test fun profiledFrameSignsOnlyOnceAfterConsent() = exercise(true, Route.FRAME)
    @Test fun unprofiledFrameSignsOnlyOnceAfterConsent() = exercise(false, Route.FRAME)
    @Test fun profiledRelayReturnsOneSignedResult() = exercise(true, Route.RELAY)
    @Test fun unprofiledRelayReturnsOneSignedResult() = exercise(false, Route.RELAY)
    @Test fun profiledDirectOldEpochCannotConfirm() = exercise(true, Route.DIRECT, invalidate = true)
    @Test fun unprofiledDirectOldEpochCannotConfirm() = exercise(false, Route.DIRECT, invalidate = true)
    @Test fun profiledRelayOldEpochCannotConfirm() = exercise(true, Route.RELAY, invalidate = true)
    @Test fun unprofiledRelayOldEpochCannotConfirm() = exercise(false, Route.RELAY, invalidate = true)
    @Test fun profiledOldEpochCannotConfirm() = exercise(true, Route.FRAME, invalidate = true)
    @Test fun unprofiledOldEpochCannotConfirm() = exercise(false, Route.FRAME, invalidate = true)

    private enum class Route { DIRECT, FRAME, RELAY }

    private fun exercise(profiled: Boolean, route: Route, invalidate: Boolean = false) = runBlocking {
        val fixture = Fixture(this, profiled, route)
        try {
            fixture.rejectSpoof()
            fixture.launch()
            val token = checkNotNull(fixture.prompt).token
            assertTrue(checkNotNull(fixture.prompt).canConfirm)
            assertEquals(0, fixture.transfers)
            if (invalidate) {
                fixture.navigate()
                assertFalse(fixture.controller.confirm(token))
                assertEquals(AfirmaConsentProblem.EXPIRED, fixture.prompt?.problem)
                assertEquals(0, fixture.transfers)
            } else {
                assertTrue(fixture.controller.confirm(token))
                assertFalse(fixture.controller.confirm(token))
                val expectedOutcome = if (route == Route.RELAY) {
                    AfirmaConsentProblem.HANDED_TO_PAGE
                } else {
                    AfirmaConsentProblem.ACKNOWLEDGED
                }
                assertEquals(expectedOutcome, withTimeout(15_000) { fixture.finished.await() })
                assertEquals(1, fixture.transfers)
                assertFalse(fixture.controller.confirm(token))
                assertEquals(0, fixture.identity.encodedReads.get())
            }
        } finally {
            fixture.close()
        }
    }

    private class Fixture(scope: CoroutineScope, profiled: Boolean, private val route: Route) {
        val identity = nonExportableSyntheticIdentity()
        private val profile = if (profiled) ProfileId("junta-andalucia") else null
        private val origin = if (profiled) "https://www.juntadeandalucia.es" else "https://public.example"
        private val page = "$origin/fixture"
        private val view = WebView(ApplicationProvider.getApplicationContext<Context>())
        private val documentGate = NativeAfirmaDocumentGate<WebView>()
        private val admission = NativeAfirmaAdmission<WebView>()
        private val store = AfirmaRelayStore()
        private var epoch = 1L
        private val handler = UniversalAfirmaRelayHandler(AfirmaRelayStoreOperations(store)) { epoch }
        val finished = CompletableDeferred<AfirmaConsentProblem?>()
        var prompt: AfirmaConsentPrompt? = null
            private set
        var transfers = 0
            private set
        val controller = AfirmaConsentController<WebView>(
            scope, { owner, version -> owner === view && version == epoch },
            { identity.identity }, { true },
            { value ->
                prompt = value
                if (value?.phase == AfirmaConsentPhase.FINISHED) finished.complete(value.problem)
            },
        )
        private val clock = Clock.fixed(identity.identity.summary.validFrom.plusSeconds(60), ZoneOffset.UTC)

        init {
            assertTrue(documentGate.commit(documentGate.probe(), view, epoch, JSONObject.quote(DOCUMENT_ID)))
        }

        suspend fun rejectSpoof() {
            assertFalse(offerFrame("https://foreign.example", true))
            assertFalse(offerFrame(origin, false))
            assertNull(relayMessage("check", "https://foreign.example"))
            for (endpoint in listOf("127.0.0.1", "localhost")) {
                val local = RAW.replace("storage.synthetic.example", endpoint)
                assertFalse(AfirmaServletInvocationParser.parse(local, page) is AfirmaServletParseResult.Accepted)
            }
            assertNull(prompt)
            assertEquals(0, admission.size)
        }

        suspend fun launch() {
            if (route == Route.RELAY) {
                assertEquals("ok", JSONObject(checkNotNull(relayMessage("check"))).getString("status"))
            }
            if (route == Route.FRAME) {
                assertTrue(offerFrame(origin, true))
                assertTrue(offerFrame(origin, true))
            } else {
                val client = JuntaWebViewClient(
                    callbacks = NO_LEGACY, logger = SanitizedLogger(),
                    navigationPolicy = JuntaNavigationPolicy(profile),
                    currentPageUrl = { page }, isActiveWebView = { it === view },
                    activeProfileId = { profile },
                    onNativeAfirmaInvocation = { owner, uri, source ->
                        assertTrue(owner === view)
                        assertEquals(page, source)
                        admit(uri)
                    },
                ).apply { requireUnifiedNativeAdmission = true }
                assertTrue(client.shouldOverrideUrlLoading(view, request()))
                assertTrue(offerFrame(origin, true))
            }
            assertEquals(1, admission.size)
        }

        private fun offerFrame(sourceOrigin: String, main: Boolean): Boolean {
            val frame = checkNotNull(VerifiedAfirmaFrameSource.parseMessage("$DOCUMENT_ID\n$RAW"))
            val document = AfirmaFrameDocument(page, epoch, DOCUMENT_ID)
            return VerifiedAfirmaFrameSource.permitsSource(sourceOrigin, main, document) &&
                documentGate.matches(view, epoch, frame.documentId) && admit(frame.uri)
        }

        private fun admit(uri: String): Boolean {
            val token = NativeAfirmaAdmission.Reservation(view, epoch, origin, page)
            return when (admission.reserve(token, uri, SESSION, documentGate.isReady(view, epoch), controller.hasPending)) {
                NativeAfirmaOutcome.Duplicate -> true
                NativeAfirmaOutcome.Consumed -> {
                    val parsed = AfirmaServletInvocationParser.parse(uri, page) as AfirmaServletParseResult.Accepted
                    val operation = NativeAfirmaOperation(parsed.invocation, transport(), clock)
                    controller.offer(view, epoch, operation)
                }
                else -> false
            }
        }

        private fun transport(): AfirmaResultTransport {
            val direct = AfirmaResultTransport { _, _, result ->
                check(route != Route.RELAY) { "Unexpected real-network fallback" }
                validateResult(result)
                AfirmaDeliveryResult.ACKNOWLEDGED
            }
            if (route != Route.RELAY) return direct
            val relayScope = AfirmaRelayStore.Scope(epoch, origin)
            val lease = checkNotNull(store.expectResult(relayScope, SESSION, STORAGE_ORIGIN))
            val transport = RelayResultTransport(store, lease, direct)
            return AfirmaResultTransport { endpoint, session, result ->
                coroutineScope {
                    val delivery = async(start = CoroutineStart.UNDISPATCHED) {
                        transport.store(endpoint, session, result)
                    }
                    val reply = JSONObject(checkNotNull(relayMessage("get")))
                    assertEquals("ready", reply.getString("status"))
                    assertEquals(result, reply.getString("text"))
                    validateResult(reply.getString("text"))
                    assertEquals("pass", JSONObject(checkNotNull(relayMessage("get"))).getString("status"))
                    delivery.await()
                }
            }
        }

        private fun validateResult(result: String) {
            assertEquals(2, result.split('|').size)
            assertTrue(result.split('|').all { it.isNotBlank() })
            transfers++
        }

        private suspend fun relayMessage(op: String, source: String = origin): String? {
            val message = JSONObject().put("v", 1).put("rid", 1).put("op", op)
                .put("servlet", STORAGE_ORIGIN).put("id", SESSION).put("documentId", DOCUMENT_ID)
            return handler.handle(message.toString(), source, true, page,
                RelayDocumentAdmission(epoch) { documentGate.matches(view, epoch, it) })
        }

        suspend fun navigate() {
            val queuedProbe = documentGate.probe()
            documentGate.invalidate()
            store.invalidate(epoch)
            epoch++
            assertFalse(documentGate.commit(queuedProbe, view, epoch, JSONObject.quote(DOCUMENT_ID)))
            assertTrue(documentGate.commit(documentGate.probe(), view, epoch, JSONObject.quote("a".repeat(32))))
            assertFalse(offerFrame(origin, true))
            assertNull(relayMessage("get"))
        }

        fun close() {
            controller.close()
            store.close()
            view.destroy()
        }
    }

    private companion object {
        const val DOCUMENT_ID = "0123456789abcdef0123456789abcdef"
        const val SESSION = "Matrix123"
        const val STORAGE_ORIGIN = "https://storage.synthetic.example"
        const val RAW = "afirma://sign?id=Matrix123&stservlet=https%3A%2F%2Fstorage.synthetic.example%2Fput" +
            "&format=CAdES&algorithm=SHA256withRSA&dat=QUJDRA%3D%3D"
        val NO_LEGACY = object : BrowserNavigationCallbacks {
            override fun openExternal(uri: Uri) = error("Unexpected external navigation")
            override fun openOfficialAutoFirma(uri: Uri) = error("Unexpected external fallback")
            override fun onAfirmaRequest(request: AfirmaRequest) = error("Unexpected legacy signing")
            override fun onNavigationBlocked(reason: NavigationBlockReason) = error("Unexpected navigation block")
            override fun onBrowserError(error: BrowserErrorCode) = error("Unexpected browser error")
        }
        fun request() = object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(RAW)
            override fun isForMainFrame() = true
            override fun isRedirect() = false
            override fun hasGesture() = true
            override fun getMethod() = "GET"
            override fun getRequestHeaders(): Map<String, String> = emptyMap()
        }
    }
}
