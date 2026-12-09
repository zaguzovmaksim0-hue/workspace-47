package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.browser.download.DocumentDownloadActivity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.not
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave31ReceiptShareOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val picker = hasAction(Intent.ACTION_CREATE_DOCUMENT)

    @Test fun savedBlobReceiptOpensAndSharesOfflineAtTwoFontScales() {
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        // Only numeric values (or the absent setting) may enter the restore command.
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        withCleanup({
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale").trim())
            val restored = originalScale
            rule.waitUntil(timeoutMillis = TIMEOUT) { context.resources.configuration.fontScale == restored }
        }) {
            for ((pages, scale) in listOf(1 to 1f, 3 to 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) { context.resources.configuration.fontScale == scale }
                val prefix = "Receipt-${UUID.randomUUID()}-"
                val name = prefix + (if (pages == 1) "one" else "long-confirmation-".repeat(6)) + ".pdf"
                exerciseReceipt(pages, scale, name)
            }
        }
    }

    private fun exerciseReceipt(pages: Int, scale: Float, name: String) {
        val expected = pdf(pages)
        val directory = File(context.cacheDir, "browser-documents")
        val before = directory.listFiles().orEmpty().toSet()
        val offered = AtomicReference<Intent?>()
        val external = AtomicInteger()
        val pageRequests = AtomicInteger()
        val offers = AtomicInteger()
        val destination = AtomicReference<Uri?>()
        withCleanup({
            // Every fixture uses its own URI. Never delete existing documents.
            val actions = listOf<() -> Unit>(
                { offered.get()?.let(DocumentDownloadActivity::revoke) },
                { destination.get()?.let(::deleteDestination) },
                { cleanupStagedFiles(directory, before) },
            )
            cleanupAll(actions)
        }) {
            captureBlob(expected, name, scale, offered, offers, external, pageRequests)
            val ticket = checkNotNull(offered.get())
            assertEquals(DocumentDownloadActivity::class.java.name, ticket.component?.className)
            assertEquals(setOf("download-ticket"), checkNotNull(ticket.extras).keySet())
            assertTrue(checkNotNull(ticket.getStringExtra("download-ticket")).matches(Regex("[a-f0-9-]{36}")))
            assertEquals(1, offers.get())
            assertEquals(1, pageRequests.get())
            assertEquals(0, external.get())

            val uri = createDestination(name)
            destination.set(uri)
            checkNotNull(context.contentResolver.openOutputStream(uri, "w")).use { }
            // Only this Activity consumes the one-use ticket. No direct store/model calls.
            ActivityScenario.launch<DocumentDownloadActivity>(ticket).use { scenario ->
                lateinit var ready: String
                lateinit var saved: String
                scenario.onActivity {
                    assertEquals(scale, it.resources.configuration.fontScale, 0f)
                    ready = it.getString(R.string.document_download_ready)
                    saved = it.getString(R.string.saved_receipt_title)
                }
                assertReady(name, ready)
                exerciseSavedActions(scenario, uri, expected, pages, name, saved, directory, before)
            }
            assertEquals(1, pageRequests.get())
            assertEquals(1, offers.get())
            assertEquals(0, external.get())
        }
    }

    private fun exerciseSavedActions(
        scenario: ActivityScenario<DocumentDownloadActivity>,
        uri: Uri,
        expected: ByteArray,
        pages: Int,
        name: String,
        saved: String,
        directory: File,
        before: Set<File>,
    ) {
        Intents.init()
        withCleanup({ Intents.release() }) {
            // Stub every outgoing action, not just correct MIME/URI combinations.
            // Register after launching the real ActivityScenario; nothing external may open.
            Intents.intending(not(picker)).respondWith(ActivityResult(Activity.RESULT_CANCELED, null))
            Intents.intending(picker).respondWith(ActivityResult(Activity.RESULT_OK, Intent().setData(uri)))
            click("download-save")
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                rule.onAllNodesWithText(saved).fetchSemanticsNodes().isNotEmpty()
            }
            val request = Intents.getIntents().single()
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.action)
            assertEquals("application/pdf", request.type)
            assertEquals(setOf(Intent.CATEGORY_OPENABLE), request.categories)
            assertEquals(name, request.getStringExtra(Intent.EXTRA_TITLE))
            assertSaved(scenario, saved, name)
            verifyDestination(uri, expected, pages, name)
            assertNoNewStage(directory, before)

            // Publish only the owned fixture after its bytes have been verified.
            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            assertEquals(1, context.contentResolver.update(uri, published, null, null))

            click("download-open")
            assertOpen(nextIntent(2), uri)
            assertSaved(scenario, saved, name)
            verifyDestination(uri, expected, pages, name)
            assertNoNewStage(directory, before)

            click("download-share")
            assertShare(nextIntent(3), uri)
            assertSaved(scenario, saved, name)
            verifyDestination(uri, expected, pages, name)
            assertNoNewStage(directory, before)
            assertEquals(
                listOf(Intent.ACTION_CREATE_DOCUMENT, Intent.ACTION_VIEW, Intent.ACTION_CHOOSER),
                Intents.getIntents().map { it.action },
            )
            click("download-close")
            rule.waitUntil(timeoutMillis = TIMEOUT) { scenario.state == Lifecycle.State.DESTROYED }
            assertNoNewStage(directory, before)
        }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun nextIntent(count: Int): Intent {
        rule.waitUntil(timeoutMillis = TIMEOUT) { Intents.getIntents().size >= count }
        val recorded = Intents.getIntents()
        assertEquals(count, recorded.size)
        return recorded.last()
    }

    private fun assertSaved(scenario: ActivityScenario<DocumentDownloadActivity>, saved: String, name: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT) { scenario.state == Lifecycle.State.RESUMED }
        rule.onNodeWithTag("download-status").performScrollTo().assertTextEquals(saved)
        rule.onNodeWithTag("download-file-name").performScrollTo().assertTextEquals(name)
        rule.onNodeWithTag("download-save").assertDoesNotExist()
        rule.onNodeWithTag("download-start").assertDoesNotExist()
        rule.onNodeWithTag("download-open").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("download-share").performScrollTo().assertIsDisplayed()
        for (message in listOf(R.string.saved_receipt_open_failed, R.string.saved_receipt_share_failed)) {
            assertTrue(rule.onAllNodesWithText(context.getString(message)).fetchSemanticsNodes().isEmpty())
        }
    }

    private fun assertOpen(intent: Intent, uri: Uri) {
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertEquals("application/pdf", intent.type)
        assertNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertAllowedExtras(intent, emptySet())
        assertReadOnlyClip(intent, uri)
    }

    private fun assertShare(chooser: Intent, uri: Uri) {
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertNull(chooser.data)
        assertNull(chooser.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertAllowedExtras(chooser, setOf(Intent.EXTRA_INTENT, Intent.EXTRA_TITLE))
        assertReadOnlyClip(chooser, uri)
        val target = checkNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_SEND, target.action)
        assertNull(target.data)
        assertEquals("application/pdf", target.type)
        assertEquals(uri, target.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(setOf(Intent.EXTRA_STREAM), target.extras?.keySet())
        assertReadOnlyClip(target, uri)
    }

    private fun assertAllowedExtras(intent: Intent, payload: Set<String>) {
        val allowed = payload + setOf(Intent.EXTRA_REFERRER, Intent.EXTRA_REFERRER_NAME)
        assertTrue("Unexpected Intent extras", intent.extras?.keySet().orEmpty().all { it in allowed })
    }

    private fun assertReadOnlyClip(intent: Intent, uri: Uri) {
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val extraGrants = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        assertEquals(0, intent.flags and extraGrants)
        val clip = checkNotNull(intent.clipData)
        assertEquals(1, clip.itemCount)
        val item = clip.getItemAt(0)
        assertEquals(uri, item.uri)
        assertNull(item.intent)
        assertNull(item.text)
        assertNull(item.htmlText)
        assertNull(intent.selector)
    }

    private fun assertNoNewStage(directory: File, before: Set<File>) {
        assertTrue("Unexpected staged download", directory.listFiles().orEmpty().all { it in before })
    }

    private fun captureBlob(
        bytes: ByteArray, name: String, scale: Float, offered: AtomicReference<Intent?>,
        offers: AtomicInteger, external: AtomicInteger, pageRequests: AtomicInteger,
    ) {
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val html = """
            <!doctype html><html><head><title>OFFLINE_RECEIPT</title>
            <meta http-equiv="Content-Security-Policy"
                content="default-src 'none'; script-src 'unsafe-inline'; connect-src blob:; img-src 'none'">
            </head><body><button id="save">Save fixture</button><script>
            document.getElementById('save').onclick = function () {
                var raw = atob('$encoded');
                var data = Uint8Array.from(raw, function (c) { return c.charCodeAt(0); });
                var url = URL.createObjectURL(new Blob([data], {type:'application/pdf'}));
                var link = document.createElement('a');
                link.href = url; link.download = '$name';
                document.body.appendChild(link); link.click(); URL.revokeObjectURL(url);
            };
            </script></body></html>
        """.trimIndent()
        val ready = AtomicBoolean()
        var view: TrustedJuntaWebView? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            withCleanup({
                scenario.onActivity {
                    view?.let { web ->
                        (web.parent as? ViewGroup)?.removeView(web)
                        web.destroy()
                    }
                }
            }) {
                scenario.onActivity { activity ->
                    assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                    val web = TrustedJuntaWebView(activity)
                    view = web
                    // Bound Chromium tile allocation independently of emulator resolution.
                    activity.setContentView(web, ViewGroup.LayoutParams(480, 640))
                    web.settings.safeBrowsingEnabled = false
                    web.setDocumentDownloadLauncher({ true }) { _, intent ->
                        offers.incrementAndGet()
                        offered.compareAndSet(null, intent)
                    }
                    web.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            v: WebView, request: WebResourceRequest,
                        ): WebResourceResponse {
                            val url = request.url
                            if (url.toString() == FIXTURE && request.method == "GET") {
                                pageRequests.incrementAndGet()
                                return WebResourceResponse("text/html", "UTF-8", 200, "OK",
                                    mapOf("Cache-Control" to "no-store"),
                                    ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
                            }
                            // Even unexpected requests are answered locally, never delegated to Chromium.
                            if (url.toString() != "$ORIGIN/favicon.ico") external.incrementAndGet()
                            return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                                mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(byteArrayOf()))
                        }

                        override fun onPageFinished(v: WebView, url: String) {
                            if (url == FIXTURE) ready.set(true)
                        }
                    }
                    web.loadUrl(FIXTURE)
                }
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    var focused = false
                    scenario.onActivity { focused = view?.hasWindowFocus() == true }
                    ready.get() && focused
                }
                scenario.onActivity {
                    checkNotNull(view).evaluateJavascript("document.getElementById('save').click()", null)
                }
                rule.waitUntil(timeoutMillis = TIMEOUT) { offered.get() != null }
            }
        }
    }

    private fun assertReady(name: String, ready: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithText(ready).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("download-status").performScrollTo().assertTextEquals(ready)
        rule.onNodeWithTag("download-file-name").performScrollTo().assertTextEquals(name)
        rule.onNodeWithTag("download-start").assertDoesNotExist()
        rule.onNodeWithTag("download-save").performScrollTo().assertIsDisplayed()
    }

    private fun deleteDestination(uri: Uri) {
        val resolver = context.contentResolver
        val deleted = resolver.delete(uri, null, null)
        assertTrue("Unexpected delete count: $deleted", deleted in 0..1)
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        checkNotNull(resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), args, null)) {
            "Cannot verify absence of destination: $uri"
        }.use { cursor ->
            assertEquals("Destination still present: $uri", 0, cursor.count)
        }
    }

    private fun cleanupStagedFiles(directory: File, before: Set<File>) {
        fun stagedFiles(): List<File> = directory.listFiles().orEmpty().filter {
            it !in before && it.name.startsWith("document-") && it.name.endsWith(".part")
        }

        val remaining = stagedFiles()
        // Try every file, then re-scan even if individual deletions failed.
        val deletions = remaining.map { file ->
            { check(file.delete() || !file.exists()) { "Cannot remove staged fixture: $file" } }
        }
        cleanupAll(deletions + listOf<() -> Unit>(
            {
                val leaked = stagedFiles()
                assertTrue("Staged receipt remains after cleanup: $leaked", leaked.isEmpty())
            },
            // Preserve the original E2E assertion: emergency cleanup must not hide a leak.
            { assertTrue("Leaked staged receipt: $remaining", remaining.isEmpty()) },
        ))
    }

    private fun createDestination(name: String): Uri {
        // App-owned Downloads row: a real writable content URI, no external picker UI.
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return checkNotNull(context.contentResolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
        ))
    }

    private fun verifyDestination(uri: Uri, expected: ByteArray, pages: Int, name: String) {
        val resolver = context.contentResolver
        val actual = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        assertEquals(expected.size, actual.size)
        assertArrayEquals(expected, actual)
        assertArrayEquals(sha256(expected), sha256(actual))
        checkNotNull(resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null)).use {
            assertTrue(it.moveToFirst())
            assertEquals(name, it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
        }
        // PdfRenderer owns the descriptor after successful construction.
        val fd = checkNotNull(resolver.openFileDescriptor(uri, "r"))
        val renderer = try {
            assertEquals(expected.size.toLong(), fd.statSize)
            PdfRenderer(fd)
        } catch (failure: Throwable) {
            withCleanup({ fd.close() }) { throw failure }
        }
        renderer.use { assertEquals(pages, it.pageCount) }
    }

    private fun pdf(pages: Int): ByteArray {
        val document = PdfDocument()
        return withCleanup({ document.close() }) {
            for (pageNumber in 1..pages) {
                val page = document.startPage(PdfDocument.PageInfo.Builder(320, 480, pageNumber).create())
                withCleanup({ document.finishPage(page) }) {
                    page.canvas.drawText("Synthetic receipt page $pageNumber", 20f, 40f, Paint())
                }
            }
            ByteArrayOutputStream().use { output -> document.writeTo(output); output.toByteArray() }
        }
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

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
            try { cleanup() } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

    private fun cleanupAll(actions: List<() -> Unit>) {
        var first: Throwable? = null
        for (action in actions) {
            try { action() } catch (failure: Throwable) {
                if (first == null) first = failure else first.addSuppressed(failure)
            }
        }
        first?.let { throw it }
    }

    companion object {
        private const val TIMEOUT = 25_000L
        private const val ORIGIN = "https://download.synthetic.example"
        private const val FIXTURE = "$ORIGIN/start"
    }
}
