package dev.junta.firmamobile.browser.download

import android.content.Context
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class DownloadFailurePresentationTest {
    @Test
    fun unknownHttpsMethodShowsAReceiptHintWithoutLaunchingOrRepeatingAnyRequest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = object : WebView(context) {
            override fun getUrl() = PORTAL
            override fun isAttachedToWindow() = true
            override fun isShown() = true
            override fun hasWindowFocus() = true
        }
        val capture = BrowserDownloadCapture(view)
        var launches = 0
        try {
            capture.configure({ true }) { _, _ -> launches++; true }
            for (length in listOf(-1L, 0L, LIMIT, LIMIT + 1)) {
                assertFalse(capture.offer(RECEIPT, null, null, "application/pdf", length))
                assertEquals(context.getString(R.string.wave13_download_unknown_request), ShadowToast.getTextOfLatestToast())
            }
            assertEquals(0, launches)
        } finally {
            capture.close()
            view.destroy()
        }
    }

    @Test
    fun anUploadedFormOrInaccessibleBlobNeverLaunchesAFileDownload() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = object : WebView(context) {
            var reply = "null"
            override fun getUrl() = PORTAL
            override fun isAttachedToWindow() = true
            override fun isShown() = true
            override fun hasWindowFocus() = true
            override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                resultCallback?.onReceiveValue(reply)
            }
        }
        var launches = 0
        val capture = BrowserDownloadCapture(view)
        try {
            capture.configure({ true }) { _, _ -> launches++; true }
            capture.observe(object : WebResourceRequest {
                override fun getUrl() = Uri.parse(RECEIPT)
                override fun getMethod() = "POST"
                override fun isForMainFrame() = true
                override fun isRedirect() = false
                override fun hasGesture() = true
                override fun getRequestHeaders() = mutableMapOf<String, String>()
            })
            val fileForm = JSONObject().put("action", RECEIPT).put("files", true).toString()
            for (reply in listOf(JSONObject.quote(fileForm), "null")) {
                view.reply = reply
                assertTrue(capture.offer(RECEIPT, null, null, "application/pdf", -1))
                assertEquals(context.getString(R.string.wave13_download_form_unavailable), ShadowToast.getTextOfLatestToast())
            }
            view.reply = "false"
            assertTrue(capture.offer("blob:$PORTAL/id", null, null, "application/pdf", -1))
            assertEquals(context.getString(R.string.wave13_download_page_unavailable), ShadowToast.getTextOfLatestToast())
            assertEquals(0, launches)
        } finally {
            capture.close()
            view.destroy()
        }
    }

    @Test
    fun seededRejectedRequestsKeepMethodAddressAndSizeFailuresDistinct() {
        val methods = listOf(null, ObservedMethod.OTHER, ObservedMethod.POST, ObservedMethod.GET)
        val addresses = listOf("https://sede.synthetic.example", "https://sede.synthetic.example:8443",
            "http://sede.synthetic.example", "file:///local", "ftp://sede.synthetic.example")
        val lengths = listOf(Long.MIN_VALUE, -1L, 0L, LIMIT, LIMIT + 1, Long.MAX_VALUE)
        val random = Random(0x1321)
        for (base in addresses.shuffled(random)) for (method in methods.shuffled(random)) {
            for (length in lengths.shuffled(random)) {
                val url = "$base/recibo/${random.nextInt(10_000)}#pdf"
                val reason = rejectedNetworkDownload(url, method, length)
                val expected = when {
                    !base.startsWith("https://") -> DownloadFailureReason.INVALID_ADDRESS
                    method !in setOf(ObservedMethod.POST, ObservedMethod.GET) -> DownloadFailureReason.UNKNOWN_HTTP_METHOD
                    length > LIMIT -> DownloadFailureReason.SIZE_LIMIT_EXCEEDED
                    else -> DownloadFailureReason.DOCUMENT_UNAVAILABLE // e.g. the rejected plan had invalid metadata
                }
                assertEquals("$url / $method / $length", expected, reason)
            }
        }
    }

    @Test
    fun missingDocumentFrameIsNotAnAddressOrSizeFailure() {
        for (url in listOf(RECEIPT, "blob:$PORTAL/id", "DATA:application/pdf;base64,eA==")) {
            assertEquals(DownloadFailureReason.BLOB_OR_FRAME_UNAVAILABLE, unavailableDownloadSource(url))
        }
        assertEquals(DownloadFailureReason.INVALID_ADDRESS, unavailableDownloadSource("file:///recibo.pdf"))
    }

    @Test
    fun inlineSizeLimitIsReportedOnlyForAKnownLimitError() {
        try {
            DataUrlDocument.write("data:text/plain;base64,YWJjZA==", ByteArrayOutputStream(), 3)
            throw AssertionError("Oversize input must fail")
        } catch (failure: IOException) {
            assertEquals(DownloadFailureReason.SIZE_LIMIT_EXCEEDED, inlineReadFailure(failure))
        }
        assertEquals(DownloadFailureReason.DOCUMENT_UNAVAILABLE, inlineReadFailure(IOException("storage unavailable")))
    }

    @Test
    fun everyRefusalHasItsOwnMessageAndNeverUsesTheCombinedAddressOrSizeMessage() {
        val reasons = DownloadFailureReason.entries
        val context = ApplicationProvider.getApplicationContext<Context>()
        val messages = reasons.map { reason ->
            val id = DownloadFailurePresentation.message(reason)
            assertNotEquals(R.string.document_download_unsupported, id)
            context.getString(id).also { assertTrue(it.isNotBlank()) }
        }
        assertEquals(reasons.size, messages.distinct().size)
    }

    private companion object {
        const val PORTAL = "https://sede.synthetic.example"
        const val RECEIPT = "$PORTAL/expedientes/justificante.pdf"
        const val LIMIT = DocumentDownloadPlan.MAX_BYTES
    }
}
