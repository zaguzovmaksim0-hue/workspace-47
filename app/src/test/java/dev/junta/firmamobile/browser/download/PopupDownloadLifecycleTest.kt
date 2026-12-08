package dev.junta.firmamobile.browser.download

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.HttpAuthWebViewClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class PopupDownloadLifecycleTest {
    private enum class Rejection { UNATTACHED, HIDDEN, BUSY, NULL_URL, INVALID_URL }

    @Test
    fun rejectedListenerAttemptsRevokeActualCaptureBinding() {
        for (rejection in Rejection.entries) {
            val view = ListenerView(ApplicationProvider.getApplicationContext<Context>(), rejection)
            val capture = BrowserDownloadCapture(view)
            try {
                capture.configure({ rejection != Rejection.BUSY }) { _, _ -> error("Rejected offer cannot launch") }
                val record = PopupDownloadProvenance<WebView>(ORIGIN, 1)
                assertTrue(record.bind(view))
                capture.bindPopup(record) { 1L }
                capture.observe(Request())
                val url = when (rejection) {
                    Rejection.NULL_URL -> null
                    Rejection.INVALID_URL -> "file:///invalid.pdf"
                    else -> TARGET
                }
                assertFalse(rejection.name, capture.offer(url, null, null, "application/pdf", -1))
                capture.observe(Request())
                assertNull(rejection.name, record.consume(view, 1, TARGET))
                assertFalse(record.bind(view))
            } finally {
                capture.close()
                view.destroy()
            }
        }
    }

    private class ListenerView(context: Context, private val rejection: Rejection) : WebView(context) {
        override fun isAttachedToWindow() = rejection != Rejection.UNATTACHED
        override fun isShown() = rejection != Rejection.HIDDEN
        override fun hasWindowFocus() = true
    }

    @Test
    fun adapterPageStartedRevokesEvidenceBeforeDelegate() {
        val view = WebView(ApplicationProvider.getApplicationContext<Context>())
        val capture = BrowserDownloadCapture(view)
        val record = PopupDownloadProvenance<WebView>(ORIGIN, 1)
        assertTrue(record.bind(view))
        capture.bindPopup(record) { 1L }
        val client = HttpAuthWebViewClient(
            object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    assertNull(record.consume(view, 1, TARGET))
                }
            },
            capture::observe, capture::observePopup, capture::invalidatePopup, capture::popupPageStarted,
        )
        try {
            client.shouldOverrideUrlLoading(view, Request())
            client.shouldInterceptRequest(view, Request())
            client.onPageStarted(view, TARGET, null)
            assertFalse(record.bind(view))
        } finally {
            client.close()
            capture.close()
            view.destroy()
        }
    }

    private class Request : WebResourceRequest {
        override fun getUrl() = Uri.parse(TARGET)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    private companion object {
        const val ORIGIN = "https://sede.synthetic.example"
        const val TARGET = "$ORIGIN/recibo.pdf"
    }
}
