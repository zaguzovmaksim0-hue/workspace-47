package dev.junta.firmamobile.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Message
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowJsResult

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class JuntaWebChromeClientTest {
    @Test
    fun alertDelegatesToUserDialogWithoutAutoConfirmation() {
        withWebView { webView ->
            val result = newJsResult()

            assertFalse(
                JuntaWebChromeClient().onJsAlert(
                    webView,
                    "https://example.invalid/",
                    "secret",
                    result,
                ),
            )
        }
    }

    @Test
    fun beforeUnloadDelegatesToUserDialog() {
        withWebView { webView ->
            val result = newJsResult()

            assertFalse(
                JuntaWebChromeClient().onJsBeforeUnload(
                    webView,
                    "https://example.invalid/",
                    "secret",
                    result,
                ),
            )
        }
    }

    @Test
    fun confirmDoesNotAnswerOnBehalfOfUser() {
        withWebView { webView ->
            val result = newJsResult()

            assertFalse(
                JuntaWebChromeClient().onJsConfirm(
                    webView,
                    "https://example.invalid/",
                    "secret",
                    result,
                ),
            )
            assertFalse(Shadow.extract<ShadowJsResult>(result).wasCancelled())
        }
    }

    @Test
    fun promptDoesNotCancelOnBehalfOfUser() {
        withWebView { webView ->
            val result = newJsPromptResult()

            assertFalse(
                JuntaWebChromeClient().onJsPrompt(
                    webView,
                    "https://example.invalid/",
                    "secret",
                    "default",
                    result,
                ),
            )
            assertFalse(Shadow.extract<ShadowJsResult>(result).wasCancelled())
        }
    }

    @Test
    fun retiredChromeDeclinesLateChooserWithoutCancellingAdmittedRequest() {
        withWebView { webView ->
            var progress = -1
            var launches = 0
            val replies = mutableListOf<Array<Uri>?>()
            val chooser = BrowserFileChooser({ 1L }, { it === webView }, { true }, { launches++ })
            val client = JuntaWebChromeClient { progress = it }
            client.fileChooser = chooser::open
            val callback = ValueCallback<Array<Uri>> { replies.add(it) }
            val params = retirementChooserParams()

            client.onProgressChanged(webView, 150)
            assertEquals(100, progress)
            assertTrue(client.onShowFileChooser(webView, callback, params))
            assertEquals(1, launches)

            client.retireCallbacks()
            client.retireCallbacks()
            assertNull(client.fileChooser)
            client.fileChooser = chooser::open
            client.progressListener = { progress = it }
            client.onProgressChanged(webView, 17)
            assertFalse(client.onShowFileChooser(webView, callback, params))
            assertEquals(100, progress)
            assertEquals(1, launches)
            assertTrue(replies.isEmpty())

            chooser.cancel()
            chooser.cancel()
            assertEquals(1, replies.size)
            assertNull(replies.single())
        }
    }

    @Test
    fun reentrantPopupRetirementDoesNotDispatchBlockFeedback() {
        val view = object : WebView(ApplicationProvider.getApplicationContext<Context>()) {
            override fun isShown() = true
            override fun hasWindowFocus() = true
            override fun getUrl() = "https://example.invalid/"
        }
        val message = Message.obtain()
        try {
            val client = JuntaWebChromeClient()
            var blocked = 0
            client.onPopupBlocked = { _, _ -> blocked++ }
            client.createWindow = { _, _, _, _ -> false }
            assertFalse(client.onCreateWindow(view, false, true, message))
            assertEquals(1, blocked)
            client.createWindow = { _, _, _, _ ->
                client.retireCallbacks()
                false
            }
            assertFalse(client.onCreateWindow(view, false, true, message))
            assertEquals(1, blocked)
            assertNull(client.createWindow)
        } finally {
            message.recycle()
            view.destroy()
        }
    }

    private fun withWebView(block: (WebView) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val webView = WebView(context)
        try {
            block(webView)
        } finally {
            webView.destroy()
        }
    }

    private fun newJsResult(): JsResult = newResult(JsResult::class.java)

    private fun newJsPromptResult(): JsPromptResult = newResult(JsPromptResult::class.java)

    private fun <T : JsResult> newResult(type: Class<T>): T {
        val receiverType = Class.forName("android.webkit.JsResult\$ResultReceiver")
        val receiver = Proxy.newProxyInstance(
            receiverType.classLoader,
            arrayOf(receiverType),
        ) { _, _, _ -> null }
        return type.getDeclaredConstructor(receiverType).apply { isAccessible = true }
            .newInstance(receiver)
    }
}

internal fun retirementChooserParams(): FileChooserParams = object : FileChooserParams() {
    override fun getMode(): Int = MODE_OPEN
    override fun getAcceptTypes() = arrayOf("application/pdf")
    override fun isCaptureEnabled() = false
    override fun getTitle(): CharSequence? = null
    override fun getFilenameHint(): String? = null
    override fun createIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT)
}
