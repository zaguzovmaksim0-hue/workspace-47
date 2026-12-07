package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.security.SanitizedLogger
import java.time.Clock
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class UnifiedNativeAfirmaRouteTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val webView = WebView(context)
    private val logger = SanitizedLogger(Clock.systemUTC())
    private val callbacks = object : BrowserNavigationCallbacks {
        override fun openExternal(uri: Uri) = error("Unexpected external navigation")
        override fun openOfficialAutoFirma(uri: Uri) = error("Unexpected official fallback")
        override fun onAfirmaRequest(request: AfirmaRequest) = error("Unexpected legacy admission")
        override fun onNavigationBlocked(reason: NavigationBlockReason) = error("Unexpected rejection")
        override fun onBrowserError(error: BrowserErrorCode) = error("Unexpected browser error")
    }

    @Test
    fun modernGetVerifiedFrameAndReviewedUriShareSynchronousReservation() {
        val uri = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=c3ludGhldGlj"
        val origin = "https://www.juntadeandalucia.es"
        val documentId = "0123456789abcdef0123456789abcdef"
        val gate = NativeAfirmaAdmission<WebView>()
        val outcomes = mutableListOf<NativeAfirmaOutcome>()
        fun admit(owner: WebView, raw: String, page: String): Boolean {
            val token = NativeAfirmaAdmission.Reservation(owner, 1L, origin, page)
            val outcome = gate.reserve(token, raw, "response", true, false)
            outcomes += outcome
            return outcome != NativeAfirmaOutcome.Rejected
        }
        val reviewed = JuntaWebViewClient(
            callbacks = callbacks, logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            onNativeAfirmaInvocation = ::admit,
        ).also { it.requireUnifiedNativeAdmission = true }
        assertTrue(reviewed.shouldOverrideUrlLoading(webView, request(uri)))
        val reserved = checkNotNull(gate.reservation)
        val frame = checkNotNull(VerifiedAfirmaFrameSource.parseMessage("$documentId\n$uri"))
        val document = AfirmaFrameDocument(TRUSTED_PAGE, 1L, documentId)
        assertTrue(VerifiedAfirmaFrameSource.permitsSource(origin, true, document))
        assertTrue(VerifiedAfirmaFrameSource.isCurrent(document, document.copy(documentId = frame.documentId)))
        assertTrue(admit(webView, frame.uri, TRUSTED_PAGE))
        val envelope = JSONObject().put("type", "AFIRMA_URI")
            .put("requestId", "123e4567-e89b-12d3-a456-426614174000")
            .put("uri", uri).put("documentId", documentId)
        val routed = WebMessageRouter(ProfileId("junta-andalucia")).route(
            envelope.toString(), Uri.parse(origin), true, nativeUriOnly = true,
        ) as WebMessageRouteResult.NativeAccepted
        assertTrue(admit(webView, routed.message.uri, TRUSTED_PAGE))
        assertEquals(
            listOf(NativeAfirmaOutcome.Consumed, NativeAfirmaOutcome.Duplicate, NativeAfirmaOutcome.Duplicate),
            outcomes,
        )
        assertSame(reserved, gate.reservation)
        assertTrue(gate.isPreparing)
        assertEquals(1, gate.size)
    }

    private fun request(rawUrl: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(rawUrl)
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = true
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private companion object {
        const val TRUSTED_PAGE = "https://www.juntadeandalucia.es/portal"
    }
}
