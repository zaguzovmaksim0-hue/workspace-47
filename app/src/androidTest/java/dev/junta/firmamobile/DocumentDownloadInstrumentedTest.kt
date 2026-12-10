package dev.junta.firmamobile

import android.content.Intent
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.browser.download.CookieLookup
import dev.junta.firmamobile.browser.download.DocumentDownloadActivity
import dev.junta.firmamobile.browser.download.DocumentDownloadPlan
import dev.junta.firmamobile.browser.download.DocumentDownloadScreen
import dev.junta.firmamobile.browser.download.DownloadPresentation
import dev.junta.firmamobile.browser.download.DocumentDownloadState
import dev.junta.firmamobile.browser.download.DocumentDownloadTickets
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentDownloadInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun reviewIsExplicitAndContainsNoSilentDownloadOrSaveAction() {
        var downloads = 0; var saves = 0; var closes = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                DocumentDownloadScreen(plan(), DownloadPresentation(DocumentDownloadState.OFFER, 0),
                    onStart = { downloads++ }, onSave = { saves++ }, onClose = { closes++ })
            } }
            rule.onNodeWithTag("download-start").assertIsDisplayed()
            rule.onNodeWithTag("download-save").assertDoesNotExist()
            rule.runOnIdle { assertEquals(0, downloads); assertEquals(0, saves) }
            rule.onNodeWithTag("download-close").performClick()
            rule.runOnIdle { assertEquals(1, closes); assertEquals(0, downloads) }
        }
    }

    @Test fun preparedDocumentOffersOnlyLocalSavingNotAnotherNetworkRequest() {
        var saves = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                DocumentDownloadScreen(
                    plan(), DownloadPresentation(DocumentDownloadState.READY, 123, fileName = "Resolución+.pdf"),
                    onStart = { error("No second GET") }, onSave = { saves++ }, onClose = {})
            } }
            rule.onNodeWithTag("download-file-name").assertTextEquals("Resolución+.pdf")
            rule.onNodeWithTag("download-start").assertDoesNotExist()
            rule.onNodeWithTag("download-save").assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(1, saves) }
        }
    }

    @Test fun actualDownloadActivityReceivesOnlyATicketAndCanCancelWithoutFetching() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val intent = checkNotNull(DocumentDownloadActivity.prepare(context, plan()))
        val extras = checkNotNull(intent.extras)
        assertEquals(setOf("download-ticket"), extras.keySet())
        assertTrue(checkNotNull(extras.getString("download-ticket")).matches(Regex("[a-f0-9-]{36}")))
        ActivityScenario.launch<DocumentDownloadActivity>(intent).use {
            rule.onNodeWithTag("download-start").assertIsDisplayed()
            rule.onNodeWithTag("download-progress").assertDoesNotExist()
            rule.onNodeWithTag("download-close").performClick()
        }
    }

    @Test fun actualChromiumAttachmentCallbackCreatesOneOfferWithoutFetchingAgain() {
        val responses = AtomicInteger()
        val html = "<html><head><title>DOWNLOAD_FIXTURE</title></head>" +
            "<body><a id='file' href='/attachment'>Save</a></body></html>"
        withDownloadFixture(html, "GET", responses) { scenario, view, offer ->
            triggerOffer(scenario, view, offer, "document.getElementById('file').click()")
            assertEquals(1, responses.get())
            assertEquals(setOf("download-ticket"), checkNotNull(offer.get()?.extras).keySet())
        }
    }

    @Test fun failedFixtureReleasesNativeRootBeforeNextSession() {
        val failure = IllegalStateException("synthetic fixture failure")
        var released: TrustedJuntaWebView? = null
        val caught = runCatching {
            withDownloadFixture<Unit>("<html>Fixture</html>", null, AtomicInteger()) { _, view, _ ->
                released = view
                throw failure
            }
        }.exceptionOrNull()
        assertSame(failure, caught)
        assertTrue(checkNotNull(released).nativeDestroyed)

        withDownloadFixture("<html>Next fixture</html>", null, AtomicInteger()) { scenario, view, _ ->
            scenario.onActivity {
                assertTrue("Previous fixture must not retain cookie ownership", view.thirdPartyCookies.available)
            }
        }
    }

    @Test fun formPostAttachmentOffersToResubmitTheSameFields() {
        val page = """<html><head><title>FORM_FIXTURE</title></head><body>
            <form id='f' method='post' action='/attachment'><input name='field' value='valor 1'>
            <button id='b' name='btn' value='ok'>Obtener</button></form></body></html>"""
        val plan = offeredPlan(page, "POST", "document.getElementById('b').click()")
        try {
            assertTrue(plan.replaysForm); assertFalse(plan.isInline)
            assertEquals("https://download.synthetic.example/attachment", plan.url!!.toASCIIString())
            assertEquals("field=valor+1&btn=ok", String(plan.form!!.body()))
        } finally { plan.discard() }
    }

    @Test fun blobAttachmentIsCopiedFromThePageWithoutARequest() {
        val page = """<html><head><title>BLOB_FIXTURE</title></head><body><button id='b'>Guardar</button><script>
            document.getElementById('b').onclick = function () {
              var url = URL.createObjectURL(new Blob(['%PDF-blob-fixture'], { type: 'application/pdf' }));
              var a = document.createElement('a'); a.href = url; a.download = 'Justificante.pdf';
              document.body.appendChild(a); a.click(); URL.revokeObjectURL(url);
            };</script></body></html>"""
        val plan = offeredPlan(page, null, "document.getElementById('b').click()")
        try {
            assertTrue(plan.isInline); assertNull(plan.url)
            assertEquals("Justificante.pdf", plan.fileName); assertEquals("application/pdf", plan.mimeType)
            assertEquals("%PDF-blob-fixture", plan.inline!!.file.readText())
        } finally { plan.discard() }
    }

    /** Returns the real Chromium offer, transferring ownership of the claimed ticket to the caller. */
    private fun offeredPlan(html: String, documentMethod: String?, trigger: String): DocumentDownloadPlan {
        val responses = AtomicInteger()
        var claimed: DocumentDownloadPlan? = null
        return runCatching {
            withDownloadFixture(html, documentMethod, responses) { scenario, view, offer ->
                triggerOffer(scenario, view, offer, trigger)
                assertEquals(if (documentMethod == null) 0 else 1, responses.get())
                val ticket = checkNotNull(offer.get()?.getStringExtra("download-ticket"))
                checkNotNull(DocumentDownloadTickets.store.take(ticket)).also { claimed = it }
            }
        }.getOrElse { failure ->
            claimed?.discard()
            throw failure
        }
    }

    private fun <T> withDownloadFixture(
        html: String,
        documentMethod: String?,
        responses: AtomicInteger,
        block: (ActivityScenario<ComponentActivity>, TrustedJuntaWebView, AtomicReference<Intent?>) -> T,
    ): T {
        val offer = AtomicReference<Intent?>()
        val ready = AtomicBoolean()
        var owned: TrustedJuntaWebView? = null
        return ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            wave22WithCleanup({ releaseDownloadFixture(scenario, owned, offer) }) {
                scenario.onActivity { activity ->
                    val view = TrustedJuntaWebView(activity)
                    owned = view
                    // A bounded, standalone window avoids unrelated app UI and oversized Chromium tiles.
                    activity.setContentView(view, ViewGroup.LayoutParams(480, 640))
                    view.settings.safeBrowsingEnabled = false
                    view.webViewClient = DownloadFixtureClient(html, documentMethod, responses, ready)
                    view.setDocumentDownloadLauncher({ true }) { _, request ->
                        offer.compareAndSet(null, request)
                    }
                }
                val view = checkNotNull(owned)
                awaitBrowserFixtureCookieCleanup(scenario)
                scenario.onActivity { view.loadUrl(START) }
                rule.waitUntil(timeoutMillis = 15_000) {
                    var focusedPage = false
                    scenario.onActivity {
                        focusedPage = view.isAttachedToWindow && view.isShown && view.hasWindowFocus() &&
                            view.url == START && view.progress == 100
                    }
                    ready.get() && focusedPage
                }
                block(scenario, view, offer)
            }
        }
    }

    private fun releaseDownloadFixture(
        scenario: ActivityScenario<ComponentActivity>,
        view: TrustedJuntaWebView?,
        offer: AtomicReference<Intent?>,
    ) {
        wave22WithCleanup({ awaitBrowserFixtureCookieCleanup(scenario) }) {
            // Stop callbacks before revoking the ticket, including a late offer after a test timeout.
            wave22WithCleanup({ offer.get()?.let(DocumentDownloadActivity::revoke) }) {
                scenario.onActivity {
                    view?.let {
                        (it.parent as? ViewGroup)?.removeView(it)
                        it.destroy()
                    }
                }
            }
        }
    }

    private fun triggerOffer(
        scenario: ActivityScenario<ComponentActivity>,
        view: TrustedJuntaWebView,
        offer: AtomicReference<Intent?>,
        script: String,
    ) {
        scenario.onActivity {
            assertTrue("The download gate requires a focused page", view.hasWindowFocus() && view.isShown)
            view.evaluateJavascript(script, null)
        }
        rule.waitUntil(timeoutMillis = 20_000) { offer.get() != null }
    }

    /** Every request is answered locally; attachment metadata models a real HTTP response. */
    private class DownloadFixtureClient(
        private val html: String,
        private val documentMethod: String?,
        private val responses: AtomicInteger,
        private val ready: AtomicBoolean,
    ) : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url.toString()
            return when {
                url == START && request.method == "GET" ->
                    response("text/html", html, emptyMap())
                url == ATTACHMENT && request.method == documentMethod -> {
                    responses.incrementAndGet()
                    response("application/pdf", "%PDF-synthetic", mapOf(
                        "Content-Disposition" to "attachment; filename=fixture.pdf",
                    ))
                }
                else -> WebResourceResponse(
                    "text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(byteArrayOf()),
                )
            }
        }

        override fun onPageFinished(v: WebView, url: String) {
            if (url == START) ready.set(true)
        }

        private fun response(type: String, body: String, headers: Map<String, String>): WebResourceResponse {
            val bytes = body.toByteArray(Charsets.UTF_8)
            return WebResourceResponse(
                type, "UTF-8", 200, "OK",
                headers + mapOf("Cache-Control" to "no-store", "Content-Length" to bytes.size.toString()),
                ByteArrayInputStream(bytes),
            )
        }
    }

    private fun plan() = checkNotNull(DocumentDownloadPlan.create(
        "https://download.synthetic.example/page", "https://download.synthetic.example/document?token=synthetic",
        "Comprobante.pdf", "application/pdf", 123, "Synthetic", CookieLookup { "sid=not-real" }))

    private companion object {
        const val START = "https://download.synthetic.example/start"
        const val ATTACHMENT = "https://download.synthetic.example/attachment"
    }
}
