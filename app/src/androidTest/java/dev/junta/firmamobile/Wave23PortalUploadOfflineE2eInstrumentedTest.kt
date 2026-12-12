package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.ValueCallback
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.browser.BrowserFileChooser
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Component E2E: the registered debug ComponentActivity hosts the production WebView,
 * ChromeClient and chooser, with MainActivity's StartActivityForResult contract.
 * No production portal, DocumentsUI, MainActivity navigation UI or external service.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave23PortalUploadOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val picker = hasAction(Intent.ACTION_OPEN_DOCUMENT)

    @Test
    fun cancelledAndSuccessfulAttachmentsStayScopedToTheirDocumentAtBothFontScales() {
        val original = shell("settings get system font_scale").trim()
        val originalScale = original.toFloatOrNull() ?: context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        withCleanup({
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale").trim())
            ActivityScenario.launch(ComponentActivity::class.java).use { awaitFontScale(it, originalScale) }
        }) {
            withOfflineProxy {
                for (scale in listOf(1f, 2f)) {
                    exercise(scale)
                }
            }
        }
    }

    private fun exercise(scale: Float) {
        val owned = mutableListOf<Uri>()
        withCleanup({ cleanupAll(owned.map { uri -> { deleteFixture(uri) } }) }) {
            val files = (1..4).map { createFixture(it, owned) }
            Intents.init()
            withCleanup({ Intents.release() }) {
                val scenario = ActivityScenario.launch(ComponentActivity::class.java)
                withCleanup({ scenario.close() }) {
                    shell("settings put system font_scale $scale")
                    assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                    awaitFontScale(scenario, scale)
                    val host = PortalHost()
                    withCleanup({ scenario.onActivity { host.close() } }) {
                        scenario.onActivity {
                            assertEquals(scale, it.resources.configuration.fontScale, 0f)
                            host.attach(it)
                        }
                        awaitCookieCleanup(scenario)
                        exercisePages(scenario, host, files)
                    }
                    assertEquals(0, host.externalRequests.get())
                }
            }
        }
    }

    private fun awaitCookieCleanup(scenario: ActivityScenario<ComponentActivity>) {
        val done = CountDownLatch(1)
        val success = AtomicBoolean()
        scenario.onActivity {
            SessionThirdPartyCookies.afterCleanup {
                success.set(it)
                done.countDown()
            }
        }
        assertTrue("Cookie cleanup timed out", done.await(TIMEOUT, TimeUnit.MILLISECONDS))
        assertTrue("Cookie cleanup failed", success.get())
        assertTrue("Network admission remains closed", SessionThirdPartyCookies.admitsNetwork())
    }

    private fun awaitFontScale(scenario: ActivityScenario<ComponentActivity>, expected: Float) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var ready = false
            scenario.onActivity { ready = kotlin.math.abs(it.resources.configuration.fontScale - expected) < 0.01f }
            ready
        }
    }

    private fun exercisePages(
        scenario: ActivityScenario<ComponentActivity>,
        host: PortalHost,
        files: List<Fixture>,
    ) {
        navigate(scenario, host, "aeat", multiple = false)
        choose(host, ActivityResult(Activity.RESULT_CANCELED, null), emptyList(), false)
        awaitDom(host, clicks = 1, changes = 0, cancels = 1, files = emptyList())
        choose(host, resultFor(listOf(files[0])), listOf(files[0]), false)
        awaitDom(host, clicks = 2, changes = 1, cancels = 1, files = listOf(files[0]))

        navigate(scenario, host, "sepe", multiple = true)
        choose(host, resultFor(listOf(files[1])), listOf(files[1]), true)
        awaitDom(host, clicks = 1, changes = 1, cancels = 0, files = listOf(files[1]))

        navigate(scenario, host, "sede", multiple = true)
        val pair = files.drop(2)
        choose(host, resultFor(pair), pair, true)
        awaitDom(host, clicks = 1, changes = 1, cancels = 0, files = pair)
        instrumentation.waitForIdleSync()
        assertEquals(4, host.requests.get())
        assertEquals(4, host.results.get())
        assertEquals(4, host.replies.size)
        assertEquals(4, Intents.getIntents().count(picker::matches))
        assertEquals(0, host.externalRequests.get())
    }

    private fun navigate(
        scenario: ActivityScenario<ComponentActivity>,
        host: PortalHost,
        page: String,
        multiple: Boolean,
    ) {
        scenario.onActivity { host.navigate(page, multiple) }
        try {
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                host.client.finished.get() == "$ORIGIN/$page" || host.client.failure.get() != null
            }
        } catch (failure: Throwable) {
            var diagnostic = ""
            scenario.onActivity {
                diagnostic = "url=${host.web().url};progress=${host.web().progress};" +
                    "intercepted=${host.client.intercepted.get()};" +
                    "networkAllowed=${SessionThirdPartyCookies.admitsNetwork()}"
            }
            throw AssertionError("Offline document $page did not finish: $diagnostic", failure)
        }
        assertEquals("Local navigation error", null, host.client.failure.get())
        assertEquals("$ORIGIN/$page", host.client.intercepted.get())
        rule.waitUntil(timeoutMillis = TIMEOUT) { snapshot(host)?.optString("page") == page }
        // The same native WebView has a new document; neither FileList nor JS events may survive.
        awaitDom(host, clicks = 0, changes = 0, cancels = 0, files = emptyList())
        val state = checkNotNull(snapshot(host))
        assertEquals(multiple, state.getBoolean("multiple"))
        assertEquals(PDF_MIME, state.getString("accept"))
        val frame = CountDownLatch(1)
        scenario.onActivity {
            host.web().postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { frame.countDown() }
            })
        }
        assertTrue("Local page never became visible", frame.await(TIMEOUT, TimeUnit.MILLISECONDS))
    }

    private fun choose(host: PortalHost, result: ActivityResult, files: List<Fixture>, multiple: Boolean) {
        val before = host.requests.get()
        assertEquals(before, host.replies.size)
        // Espresso matches newest stubs first. Match action broadly, then independently
        // assert the exact filter/flags so a wrong filter cannot launch DocumentsUI.
        Intents.intending(picker).respondWith(result)
        awaitChooserFocus(host)
        // A second real tap must not be consumed as a Chromium double-tap gesture.
        if (before > 0) SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout().toLong())
        tapVisibleAttachment(host)
        awaitChooserReply(host, before)
        instrumentation.waitForIdleSync()
        assertEquals(before + 1, host.requests.get())
        assertEquals(before + 1, host.results.get())
        assertEquals(before + 1, host.replies.size)
        assertEquals(files.map { it.uri }, host.replies[before].uris)
        assertEquals(files.isEmpty(), host.replies[before].cancelled)
        val intents = Intents.getIntents().filter(picker::matches)
        assertEquals(before + 1, intents.size)
        val request = intents.last()
        assertEquals(PDF_MIME, request.type)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), request.categories)
        assertEquals(multiple, request.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertTrue(request.hasExtra(Intent.EXTRA_ALLOW_MULTIPLE))
        assertFalse(request.hasExtra(Intent.EXTRA_MIME_TYPES))
        assertTrue(request.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    /**
     * Espresso's timed click can turn into a long press on a stalled emulator. Dispatch
     * exactly one consecutive DOWN/UP pair at the window root so Android still hit-tests
     * the visible attachment. The fixture independently checks trusted DOM click counts.
     */
    private fun tapVisibleAttachment(host: PortalHost) {
        instrumentation.runOnMainSync {
            val web = host.web()
            val bounds = Rect()
            assertTrue(web.isShown && web.hasWindowFocus() && web.getGlobalVisibleRect(bounds))
            assertEquals(web.width, bounds.width())
            assertEquals(web.height, bounds.height())
            val root = web.rootView
            val down = SystemClock.uptimeMillis()
            for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(
                    down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0,
                )
                try {
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    assertTrue("Window did not handle touch $action", root.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
        }
    }

    private fun awaitChooserFocus(host: PortalHost) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var ready = false
            instrumentation.runOnMainSync {
                val web = host.web()
                ready = web.isAttachedToWindow && web.hasWindowFocus() && web.width > 0 && web.height > 0
            }
            ready
        }
    }

    private fun awaitChooserReply(host: PortalHost, before: Int) {
        try {
            rule.waitUntil(timeoutMillis = TIMEOUT) { host.replies.size > before }
        } catch (failure: ComposeTimeoutException) {
            val counts = "requests=${host.requests.get()}, results=${host.results.get()}, replies=${host.replies.size}"
            throw AssertionError("Chooser ${before + 1} did not settle: $counts; DOM=${snapshot(host)}", failure)
        }
    }

    private fun awaitDom(host: PortalHost, clicks: Int, changes: Int, cancels: Int, files: List<Fixture>) {
        var observed: JSONObject? = null
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            observed = snapshot(host)
            observed?.let {
                it.getString("error").isNotEmpty() ||
                    (it.getInt("clicks") >= clicks && it.getInt("changes") >= changes &&
                        it.getInt("cancels") >= cancels && it.getBoolean("settled"))
            } == true
        }
        val state = checkNotNull(observed)
        assertEquals("", state.getString("error"))
        assertEquals(clicks, state.getInt("clicks"))
        assertEquals(clicks, state.getInt("trustedClicks"))
        assertEquals(changes, state.getInt("changes"))
        assertEquals(cancels, state.getInt("cancels"))
        assertEquals(0, state.getInt("violations"))
        assertEquals(files.size, state.getInt("count"))
        val records = state.getJSONArray("records")
        assertEquals(files.size, records.length())
        files.forEachIndexed { index, fixture ->
            val actual = records.getJSONObject(index)
            assertEquals(fixture.name, actual.getString("name"))
            assertEquals(fixture.bytes.size.toLong(), actual.getLong("size"))
            assertEquals(fixture.digest, actual.getString("digest"))
        }
    }

    private fun snapshot(host: PortalHost): JSONObject? {
        val result = AtomicReference<String>()
        val ready = CountDownLatch(1)
        instrumentation.runOnMainSync {
            host.web().evaluateJavascript("window.fixture ? window.fixture.snapshot() : null") {
                result.set(it)
                ready.countDown()
            }
        }
        assertTrue("No WebView JS reply", ready.await(TIMEOUT, TimeUnit.MILLISECONDS))
        val json = checkNotNull(result.get())
        return if (json == "null") null else JSONObject(json)
    }

    private fun resultFor(files: List<Fixture>): ActivityResult {
        val data = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (files.size == 1) {
            data.data = files.single().uri
        } else {
            data.clipData = ClipData.newUri(context.contentResolver, "Synthetic PDFs", files.first().uri).apply {
                files.drop(1).forEach { addItem(ClipData.Item(it.uri)) }
            }
        }
        return ActivityResult(Activity.RESULT_OK, data)
    }

    private data class Fixture(val uri: Uri, val name: String, val bytes: ByteArray, val digest: String)
    private data class Reply(val uris: List<Uri>, val cancelled: Boolean)

    private inner class PortalHost {
        private var view: TrustedJuntaWebView? = null
        private var launcher: ActivityResultLauncher<Intent>? = null
        private var chooser: BrowserFileChooser? = null
        private var epoch = 0L
        val requests = AtomicInteger()
        val results = AtomicInteger()
        val replies = CopyOnWriteArrayList<Reply>()
        val externalRequests = AtomicInteger()
        val client = OfflineClient(externalRequests)

        fun web(): TrustedJuntaWebView = checkNotNull(view)

        fun attach(activity: ComponentActivity) {
            val web = TrustedJuntaWebView(activity)
            view = web
            // Bound the Chromium surface: API 36's 1440x3120 AVD exceeded its tile budget.
            // A real, visible, clickable WebView still runs at the actual system font scale.
            val density = activity.resources.displayMetrics.density
            val frame = FrameLayout(activity)
            frame.addView(web, FrameLayout.LayoutParams(
                (320 * density).toInt(), (240 * density).toInt(), Gravity.CENTER,
            ))
            activity.setContentView(frame)
            web.settings.safeBrowsingEnabled = false
            // Only intercepted local HTTPS responses can succeed; the process proxy
            // additionally traps every unexpected network request on loopback.
            web.webViewClient = client
            val fileChooser = BrowserFileChooser(
                navigationEpoch = { epoch },
                isCurrentView = { it === view },
                // Espresso returns an app-owned MediaStore URI, not a real
                // external picker grant. Validate readability with the real provider.
                canRead = { uri ->
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                },
                launch = { checkNotNull(launcher).launch(it) },
            )
            chooser = fileChooser
            // The non-lifecycle registry overload permits registration after
            // ActivityScenario has resumed the already-declared ComponentActivity.
            launcher = activity.activityResultRegistry.register(
                "wave23-upload-" + UUID.randomUUID(),
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                results.incrementAndGet()
                fileChooser.deliver(result.resultCode, result.data)
            }
            web.setFileChooserListener { owner, callback, params ->
                requests.incrementAndGet()
                fileChooser.open(owner, ValueCallback<Array<Uri>> { selection ->
                    replies.add(Reply(selection?.toList().orEmpty(), selection == null))
                    callback.onReceiveValue(selection)
                }, params)
            }
        }

        fun navigate(page: String, multiple: Boolean) {
            checkNotNull(chooser).cancel()
            epoch++
            val url = "$ORIGIN/$page"
            client.prepare(url, fixtureHtml(page, multiple))
            web().loadUrl(url)
        }

        fun close() {
            val web = view
            cleanupAll(listOf(
                { chooser?.cancel() },
                { launcher?.unregister() },
                { web?.stopLoading() },
                { (web?.parent as? ViewGroup)?.removeView(web) },
                { web?.destroy() },
            ))
            view = null
        }
    }

    private class OfflineClient(private val external: AtomicInteger) : WebViewClient() {
        private val document = AtomicReference<Pair<String, String>>()
        val intercepted = AtomicReference<String?>()
        val finished = AtomicReference<String?>()
        val failure = AtomicReference<String?>()

        fun prepare(url: String, html: String) {
            intercepted.set(null)
            finished.set(null)
            failure.set(null)
            document.set(url to html)
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url.toString()
            val fixture = document.get()
            if (fixture != null && request.isForMainFrame && request.method == "GET" && url == fixture.first) {
                intercepted.set(url)
                return WebResourceResponse(
                    "text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"),
                    ByteArrayInputStream(fixture.second.toByteArray(Charsets.UTF_8)),
                )
            }
            // Favicon discovery is local housekeeping; deny every other resource.
            if (url != "$ORIGIN/favicon.ico" || request.method != "GET") external.incrementAndGet()
            return WebResourceResponse(
                "text/plain", "UTF-8", 404, "Not Found",
                mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(byteArrayOf()),
            )
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == document.get()?.first) finished.set(url)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) failure.set("code=${error.errorCode};url=${request.url}")
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            external.incrementAndGet()
            return true
        }
    }

    private fun withOfflineProxy(block: () -> Unit) {
        assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { sink ->
            val applied = CountDownLatch(1)
            instrumentation.runOnMainSync {
                ProxyController.getInstance().setProxyOverride(
                    ProxyConfig.Builder().addProxyRule("127.0.0.1:${sink.localPort}").build(),
                    { it.run() }, { applied.countDown() },
                )
            }
            withCleanup({
                val cleared = CountDownLatch(1)
                instrumentation.runOnMainSync {
                    ProxyController.getInstance().clearProxyOverride({ it.run() }, { cleared.countDown() })
                }
                assertTrue("Offline proxy was not cleared", cleared.await(5, TimeUnit.SECONDS))
            }) {
                assertTrue("Offline proxy was not applied", applied.await(5, TimeUnit.SECONDS))
                block()
            }
        }
    }

    private fun createFixture(number: Int, owned: MutableList<Uri>): Fixture {
        val name = "W23-${UUID.randomUUID()}-$number.pdf"
        val bytes = pdf(number)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, PDF_MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = checkNotNull(resolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
        ))
        owned.add(uri)
        checkNotNull(resolver.openOutputStream(uri, "w")).use { it.write(bytes) }
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null))
        checkNotNull(resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)).use {
            assertTrue(it.moveToFirst())
            assertEquals(name, it.getString(0))
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
        return Fixture(uri, name, bytes, digest)
    }

    private fun deleteFixture(uri: Uri) {
        val resolver = context.contentResolver
        withCleanup({
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            checkNotNull(resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), args, null)) {
                "Cannot verify removal of test fixture: $uri"
            }.use { assertEquals("Test fixture still exists: $uri", 0, it.count) }
        }) {
            assertTrue("Unexpected delete count for $uri", resolver.delete(uri, null, null) in 0..1)
        }
    }

    private fun pdf(number: Int): ByteArray {
        val document = PdfDocument()
        return withCleanup({ document.close() }) {
            val page = document.startPage(PdfDocument.PageInfo.Builder(320, 480, 1).create())
            withCleanup({ document.finishPage(page) }) {
                page.canvas.drawText("Justificante sintetico $number", 20f, 40f, Paint())
            }
            ByteArrayOutputStream().use { output ->
                document.writeTo(output)
                output.toByteArray()
            }
        }
    }

    private fun shell(command: String): String =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun <T> withCleanup(cleanup: () -> Unit, block: () -> T): T {
        var primary: Throwable? = null
        try {
            return block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                cleanup()
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

    private fun cleanupAll(actions: List<() -> Unit>) {
        var first: Throwable? = null
        for (action in actions) {
            try {
                action()
            } catch (failure: Throwable) {
                if (first == null) first = failure else if (first !== failure) first.addSuppressed(failure)
            }
        }
        first?.let { throw it }
    }

    private companion object {
        const val TIMEOUT = 25_000L
        const val ORIGIN = "https://upload.synthetic.invalid"
        const val PDF_MIME = "application/pdf"

        fun fixtureHtml(page: String, multiple: Boolean): String = """
            <!doctype html>
            <html lang="es"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta http-equiv="Content-Security-Policy"
              content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline';
                       img-src data:; connect-src 'none'; form-action 'none'; base-uri 'none'">
            <link rel="icon" href="data:,">
            <title>Adjuntar justificante</title>
            <style>
            html,body { margin:0; width:100%; height:100%; }
            #attachment { width:100%; height:100%; font-size:1.2rem; }
            #attachment::file-selector-button { width:100%; height:100%; font-size:inherit; }
            </style></head><body>
            <input id="attachment" type="file" aria-label="Adjuntar documento PDF"
              accept="application/pdf" ${if (multiple) "multiple" else ""}>
            <script>
            const input = document.getElementById('attachment');
            const state = {page:'$page', clicks:0, trustedClicks:0, changes:0, cancels:0,
                           records:[], settled:true, error:'', violations:0};
            document.addEventListener('securitypolicyviolation', () => state.violations++);
            function read(file) {
              return new Promise((resolve,reject) => {
                const reader = new FileReader();
                reader.onerror = () => reject(new Error('FileReader error'));
                reader.onload = async () => {
                  try {
                    const hash = await crypto.subtle.digest('SHA-256', reader.result);
                    const digest = Array.from(new Uint8Array(hash),
                      byte => byte.toString(16).padStart(2,'0')).join('');
                    resolve({name:file.name,size:file.size,digest:digest});
                  } catch (error) { reject(error); }
                };
                reader.readAsArrayBuffer(file);
              });
            }
            input.addEventListener('click', event => {
              state.clicks++;
              if (event.isTrusted) state.trustedClicks++;
              state.settled = false;
            });
            input.addEventListener('cancel', () => {
              state.cancels++;
              state.settled = true;
            });
            input.addEventListener('change', async () => {
              state.changes++;
              try { state.records = await Promise.all(Array.from(input.files,read)); }
              catch (error) { state.error = String(error); }
              finally { state.settled = true; }
            });
            window.fixture = {snapshot: () => Object.assign({},state,{
              count:input.files.length, multiple:input.multiple, accept:input.accept
            })};
            </script></body></html>
        """.trimIndent()
    }
}
