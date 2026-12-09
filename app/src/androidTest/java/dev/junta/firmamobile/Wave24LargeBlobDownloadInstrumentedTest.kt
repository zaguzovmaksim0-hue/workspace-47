package dev.junta.firmamobile

import android.content.Intent
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.download.BrowserDownloadCapture
import dev.junta.firmamobile.browser.download.DocumentDownloadActivity
import dev.junta.firmamobile.browser.download.DocumentDownloadPlan
import dev.junta.firmamobile.browser.download.DocumentDownloadTickets
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave24LargeBlobDownloadInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "browser-documents")

    @Test fun largeRevokedBlobHasExactDigestAndOneShotTicket() {
        withFixture { fixture ->
            val size = 6 * 1024 * 1024 + 1
            fixture.offer(size)
            rule.waitUntil(timeoutMillis = TIMEOUT) { fixture.offered.get() != null }
            fixture.verify(size)
            assertEquals(1, fixture.offers.get())
            assertTrue(fixture.newFiles().isEmpty())
        }
    }

    @Test fun oversizeAndEmptyRejectionRecoverForOneByteDownload() {
        withFixture { fixture ->
            fixture.offer(DocumentDownloadPlan.MAX_BYTES.toInt() + 1)
            fixture.offerWhenIdle(0)
            fixture.offerWhenIdle(1)
            rule.waitUntil(timeoutMillis = TIMEOUT) { fixture.offered.get() != null }
            fixture.verify(1)
            assertEquals(1, fixture.offers.get())
            assertTrue(fixture.newFiles().isEmpty())
        }
    }

    @Test fun cancellationBeforeAndAfterOpenReleasesStaging() {
        withFixture { fixture ->
            fixture.offer(6 * 1024 * 1024, cancelImmediately = true)
            fixture.offerWhenIdle(6 * 1024 * 1024, slow = true)
            rule.waitUntil(timeoutMillis = TIMEOUT) { fixture.newFiles().isNotEmpty() }
            fixture.scenario.onActivity { fixture.capture.clear() }
            rule.waitUntil(timeoutMillis = TIMEOUT) { fixture.newFiles().isEmpty() }
            assertNull(fixture.offered.get())
            fixture.offerWhenIdle(3)
            rule.waitUntil(timeoutMillis = TIMEOUT) { fixture.offered.get() != null }
            fixture.verify(3)
            assertEquals(1, fixture.offers.get())
        }
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val fixture = Fixture(scenario)
            try {
                fixture.start()
                block(fixture)
            } finally {
                fixture.close()
            }
        }
    }

    private inner class Fixture(val scenario: ActivityScenario<ComponentActivity>) {
        val offered = AtomicReference<Intent?>()
        val offers = AtomicInteger()
        private val ready = AtomicBoolean()
        private val external = AtomicInteger()
        private val before = directory.listFiles().orEmpty().toSet()
        private var web: WebView? = null
        lateinit var capture: BrowserDownloadCapture
            private set

        fun newFiles(): List<File> = directory.listFiles().orEmpty().filter {
            it !in before && it.name.startsWith("document-") && it.name.endsWith(".part")
        }

        fun start() {
            scenario.onActivity { activity ->
                val view = WebView(activity)
                web = view
                activity.setContentView(view)
                view.settings.javaScriptEnabled = true
                view.settings.safeBrowsingEnabled = false
                capture = BrowserDownloadCapture(view)
                capture.configure({ true }) { _, intent ->
                    offers.incrementAndGet()
                    offered.set(intent)
                    true
                }
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse {
                        val address = request.url.toString()
                        if (address == PAGE) return response("text/html", HTML, 200, "OK")
                        if (address != "$ORIGIN/favicon.ico") external.incrementAndGet()
                        return response("text/plain", "", 404, "Not Found")
                    }

                    override fun onPageFinished(v: WebView, url: String) {
                        if (url == PAGE) ready.set(true)
                    }
                }
                view.loadUrl(PAGE)
            }
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                var focused = false
                scenario.onActivity { focused = web?.hasWindowFocus() == true }
                ready.get() && focused
            }
        }

        fun offer(size: Int, cancelImmediately: Boolean = false) {
            val url = createBlob(size, false)
            scenario.onActivity {
                assertTrue(capture.offer(url, "SyntheticWebView", "attachment; filename=receipt.pdf", "application/pdf", -1))
                if (cancelImmediately) capture.clear()
            }
        }

        fun offerWhenIdle(size: Int, slow: Boolean = false) {
            val url = createBlob(size, slow)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                assertNull(offered.get())
                var accepted = false
                scenario.onActivity {
                    accepted = capture.offer(url, "SyntheticWebView", "attachment; filename=receipt.pdf", "application/pdf", -1)
                }
                accepted
            }
        }

        private fun createBlob(size: Int, slow: Boolean): String {
            val result = AtomicReference<String?>()
            scenario.onActivity {
                checkNotNull(web).evaluateJavascript("makeBlob($size, $slow)") {
                    result.set(JSONArray("[$it]").getString(0))
                }
            }
            rule.waitUntil(timeoutMillis = TIMEOUT) { result.get() != null }
            return checkNotNull(result.get())
        }

        fun verify(size: Int) {
            val intent = checkNotNull(offered.getAndSet(null))
            val token = checkNotNull(intent.getStringExtra("download-ticket"))
            val plan = checkNotNull(DocumentDownloadTickets.store.take(token))
            try {
                assertNull(DocumentDownloadTickets.store.take(token))
                assertEquals(size.toLong(), plan.lengthHint)
                assertEquals("receipt.pdf", plan.fileName)
                val staged = checkNotNull(plan.inline)
                val expected = ByteArray(size) { (it * 31 + 7).toByte() }
                assertEquals(size.toLong(), staged.file.length())
                assertEquals(hash(expected), staged.sha256)
                assertEquals(hash(expected), hash(staged.file.readBytes()))
            } finally {
                plan.discard()
            }
        }

        fun close() {
            scenario.onActivity {
                web?.let { view ->
                    capture.close()
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.destroy()
                }
            }
            offered.getAndSet(null)?.let(DocumentDownloadActivity::revoke)
            rule.waitUntil(timeoutMillis = TIMEOUT) { newFiles().isEmpty() }
            assertEquals(0, external.get())
        }
    }

    private fun response(type: String, body: String, status: Int, reason: String) =
        WebResourceResponse(type, "UTF-8", status, reason, mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val TIMEOUT = 30_000L
        private const val ORIGIN = "https://download.synthetic.example"
        private const val PAGE = "$ORIGIN/large"
        private val HTML = """
            <!doctype html><meta charset="utf-8"><title>Offline large Blob</title>
            <script>
            var originalRead = FileReader.prototype.readAsDataURL;
            function makeBlob(size, slow) {
              FileReader.prototype.readAsDataURL = slow ? function () {} : originalRead;
              var data = new Uint8Array(size);
              for (var i = 0; i < data.length; i++) data[i] = (i * 31 + 7) & 255;
              var url = URL.createObjectURL(new Blob([data], {type: 'application/pdf'}));
              URL.revokeObjectURL(url);
              return url;
            }
            </script>
        """.trimIndent()
    }
}
