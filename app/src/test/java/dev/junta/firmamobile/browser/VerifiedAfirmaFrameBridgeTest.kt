package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import java.time.Duration
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class VerifiedAfirmaFrameBridgeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val trackedHarnesses = mutableListOf<AttachmentHarness>()
    private val trackedWebViews = mutableListOf<WebView>()

    @After
    fun tearDown() {
        trackedHarnesses.forEach { harness -> runCatching { harness.close() } }
        trackedHarnesses.clear()
        trackedWebViews.forEach { webView -> runCatching { webView.destroy() } }
        trackedWebViews.clear()
    }

    @Test
    fun attachReturnsNoopCloseableWhenWebViewFeaturesAreUnavailable() {
        val featuresAvailable = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        assertFalse(
            "Expected Robolectric host to lack WebView message/document-start features",
            featuresAvailable,
        )
        var invocations = 0
        var rejections = 0
        val webView = createWebView(PAGE_URL)
        val bridge = VerifiedAfirmaFrameBridge(
            currentEpoch = { 1L },
            isCurrent = { true },
            onInvocation = { _, _, _ ->
                invocations++
                true
            },
            onRejected = { rejections++ },
        )

        val closeable = bridge.attach(webView)
        assertNotEquals(ATTACHMENT_CLASS_NAME, closeable.javaClass.name)
        closeable.close()
        closeable.close()

        assertEquals(0, invocations)
        assertEquals(0, rejections)
        assertTrue(webView.evaluatedScripts.isEmpty())
    }

    @Test
    fun validMainFrameRequestProbesDocumentAndInvokesOnExactMatch() {
        val webView = createWebView(PAGE_URL)
        val invocations = mutableListOf<Triple<WebView, String, String>>()
        var rejections = 0
        val harness = createHarness(
            webView = webView,
            currentEpoch = { 7L },
            isCurrent = { true },
            onInvocation = { view, uri, pageUrl ->
                invocations += Triple(view, uri, pageUrl)
                true
            },
            onRejected = { rejections++ },
        )
        val reply = RecordingReplyProxy()

        harness.receive(
            owner = webView,
            message = WebMessageCompat("$DOC_ID_A\n00000001\n$VALID_URI"),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = reply,
        )

        assertEquals(listOf(DOCUMENT_ID_PROBE), webView.evaluatedScripts)
        assertTrue(reply.messages.isEmpty())
        assertTrue(invocations.isEmpty())

        webView.deliverNext("\"$DOC_ID_A\"")

        assertEquals(listOf("00000001:accepted"), reply.messages)
        assertEquals(listOf(Triple(webView, VALID_URI, PAGE_URL)), invocations)
        assertEquals(0, rejections)

        val untaggedReply = RecordingReplyProxy()
        harness.receive(
            owner = webView,
            message = WebMessageCompat("$DOC_ID_A\n$VALID_URI"),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = untaggedReply,
        )
        webView.deliverNext("\"$DOC_ID_A\"")
        assertTrue(untaggedReply.messages.isEmpty())
        assertEquals(2, invocations.size)

        val throwingReply = RecordingReplyProxy(throwOnPost = true)
        harness.receive(
            owner = webView,
            message = WebMessageCompat("$DOC_ID_A\n00000002\n$VALID_URI"),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = throwingReply,
        )
        webView.deliverNext("\"$DOC_ID_A\"")
        assertEquals(3, invocations.size)
        assertEquals(0, rejections)
    }

    @Test
    fun rejectsSubframeNonHttpsForeignOriginInvalidEpochAndNonOwnerMessages() {
        var epoch = 5L
        var active = true
        val webView = createWebView(PAGE_URL)
        val foreignWebView = createWebView(PAGE_URL)
        var invocations = 0
        var rejections = 0
        val harness = createHarness(
            webView = webView,
            currentEpoch = { epoch },
            isCurrent = { active },
            onInvocation = { _, _, _ ->
                invocations++
                true
            },
            onRejected = { rejections++ },
        )

        val rejectedOriginCases = listOf(
            PAGE_ORIGIN to false,
            "http://portal.example" to true,
            "file:///tmp/index.html" to true,
            "null" to true,
            "https://evil.example" to true,
            "https://portal.example:8443" to true,
            "https://portal.example/path" to true,
        )
        rejectedOriginCases.forEachIndexed { index, (origin, mainFrame) ->
            val tag = "%08x".format(index + 1)
            val reply = RecordingReplyProxy()
            harness.receive(
                owner = webView,
                message = WebMessageCompat("$DOC_ID_A\n$tag\n$VALID_URI"),
                origin = origin,
                isMainFrame = mainFrame,
                reply = reply,
            )
            assertEquals("$origin:$mainFrame", listOf("$tag:rejected"), reply.messages)
        }

        for (badEpoch in listOf(-1L, Long.MAX_VALUE)) {
            epoch = badEpoch
            val reply = RecordingReplyProxy()
            harness.receive(
                owner = webView,
                message = WebMessageCompat("$DOC_ID_A\n000000aa\n$VALID_URI"),
                origin = PAGE_ORIGIN,
                isMainFrame = true,
                reply = reply,
            )
            assertEquals("epoch=$badEpoch", listOf("000000aa:rejected"), reply.messages)
        }
        epoch = 5L

        val silentReply = RecordingReplyProxy()
        harness.receive(
            owner = foreignWebView,
            message = WebMessageCompat("$DOC_ID_A\n000000b1\n$VALID_URI"),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = silentReply,
        )
        active = false
        harness.receive(
            owner = webView,
            message = WebMessageCompat("$DOC_ID_A\n000000b2\n$VALID_URI"),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = silentReply,
        )
        active = true
        harness.receive(
            owner = webView,
            message = WebMessageCompat(byteArrayOf(1, 2, 3)),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = silentReply,
        )
        harness.receive(
            owner = webView,
            message = WebMessageCompat("malformed-envelope"),
            origin = PAGE_ORIGIN,
            isMainFrame = true,
            reply = silentReply,
        )

        assertTrue(silentReply.messages.isEmpty())
        assertTrue(webView.evaluatedScripts.isEmpty())
        assertEquals(0, invocations)
        assertEquals(0, rejections)
    }

    @Test
    fun unextractableRecognizedUriRejectsImmediatelyAndNotifiesOnRejected() {
        val webView = createWebView(PAGE_URL)
        var invocations = 0
        var rejections = 0
        val harness = createHarness(
            webView = webView,
            currentEpoch = { 3L },
            isCurrent = { true },
            onInvocation = { _, _, _ ->
                invocations++
                true
            },
            onRejected = { rejections++ },
        )

        val unextractableUris = listOf(
            "afirma://load?id=1",
            "intent://sign?op=sign&dat=YWJj#Intent;scheme=afirma;package=com.evil;end",
            "intent://sign?op=sign&dat=YWJj#Intent;scheme=afirma;package=es.gob.afirma;" +
                "S.browser_fallback_url=https%3A%2F%2Fevil.example;end",
        )
        unextractableUris.forEachIndexed { index, rawUri ->
            val tag = "%08x".format(index + 10)
            val reply = RecordingReplyProxy()
            harness.receive(
                owner = webView,
                message = WebMessageCompat("$DOC_ID_A\n$tag\n$rawUri"),
                origin = PAGE_ORIGIN,
                isMainFrame = true,
                reply = reply,
            )
            assertEquals(rawUri, listOf("$tag:rejected"), reply.messages)
        }

        assertEquals(unextractableUris.size, rejections)
        assertEquals(0, invocations)
        assertTrue(webView.evaluatedScripts.isEmpty())
    }

    @Test
    fun duplicatePendingRequestAcknowledgesTrueWhileDifferentSameEpochRequestRejects() {
        val webView = createWebView(PAGE_URL)
        val invokedUris = mutableListOf<String>()
        var rejections = 0
        val harness = createHarness(
            webView = webView,
            currentEpoch = { 11L },
            isCurrent = { true },
            onInvocation = { _, uri, _ ->
                invokedUris += uri
                true
            },
            onRejected = { rejections++ },
        )

        val firstReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000001\n$VALID_URI"), PAGE_ORIGIN, true, firstReply)
        assertEquals(1, webView.evaluatedScripts.size)

        val dupReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000002\n$VALID_URI"), PAGE_ORIGIN, true, dupReply)
        assertEquals(listOf("00000002:accepted"), dupReply.messages)
        assertEquals(1, webView.evaluatedScripts.size)
        assertEquals(0, rejections)

        val diffUriReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000003\n$OTHER_URI"), PAGE_ORIGIN, true, diffUriReply)
        assertEquals(listOf("00000003:rejected"), diffUriReply.messages)
        assertEquals(1, rejections)

        val diffDocReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_B\n00000004\n$VALID_URI"), PAGE_ORIGIN, true, diffDocReply)
        assertEquals(listOf("00000004:rejected"), diffDocReply.messages)
        assertEquals(2, rejections)
        assertEquals(1, webView.evaluatedScripts.size)

        webView.deliverNext("\"$DOC_ID_A\"")
        assertEquals(listOf("00000001:accepted"), firstReply.messages)
        assertEquals(listOf(VALID_URI), invokedUris)
        assertEquals(2, rejections)
    }

    @Test
    fun probeMismatchUrlOrEpochDriftAndInvocationFailureAreHandledSafely() {
        var epoch = 20L
        val webView = createWebView(PAGE_URL)
        var invocationBehavior: () -> Boolean = { true }
        var invocations = 0
        var rejections = 0
        val harness = createHarness(
            webView = webView,
            currentEpoch = { epoch },
            isCurrent = { true },
            onInvocation = { _, _, _ ->
                invocations++
                invocationBehavior()
            },
            onRejected = { rejections++ },
        )

        for (badProbe in listOf("\"$DOC_ID_B\"", "null", null, "\"not-hex\"")) {
            val reply = RecordingReplyProxy()
            harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000001\n$VALID_URI"), PAGE_ORIGIN, true, reply)
            webView.deliverNext(badProbe)
            assertEquals("probe=$badProbe", listOf("00000001:rejected"), reply.messages)
        }
        assertEquals(0, invocations)
        assertEquals(0, rejections)

        val urlDriftReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000002\n$VALID_URI"), PAGE_ORIGIN, true, urlDriftReply)
        webView.displayedUrl = "https://portal.example/other"
        webView.deliverNext("\"$DOC_ID_A\"")
        assertEquals(listOf("00000002:rejected"), urlDriftReply.messages)
        assertEquals(0, invocations)
        assertEquals(0, rejections)
        webView.displayedUrl = PAGE_URL

        val epochDriftReply = RecordingReplyProxy()
        harness.receive(
            webView,
            WebMessageCompat("$DOC_ID_A\n00000003\n$VALID_URI"),
            PAGE_ORIGIN,
            true,
            epochDriftReply,
        )
        epoch++
        webView.deliverNext("\"$DOC_ID_A\"")
        assertEquals(listOf("00000003:rejected"), epochDriftReply.messages)
        assertEquals(0, invocations)
        assertEquals(0, rejections)

        invocationBehavior = { false }
        val refusedReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000004\n$VALID_URI"), PAGE_ORIGIN, true, refusedReply)
        webView.deliverNext("\"$DOC_ID_A\"")
        assertEquals(listOf("00000004:rejected"), refusedReply.messages)
        assertEquals(1, invocations)
        assertEquals(1, rejections)

        invocationBehavior = { error("handler boom") }
        val thrownReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000005\n$VALID_URI"), PAGE_ORIGIN, true, thrownReply)
        webView.deliverNext("\"$DOC_ID_A\"")
        assertEquals(listOf("00000005:rejected"), thrownReply.messages)
        assertEquals(2, invocations)
        assertEquals(2, rejections)
    }

    @Test
    fun verificationTimeoutEvaluateExceptionNewerEpochAndCloseLifecycle() {
        var epoch = 30L
        val webView = createWebView(PAGE_URL)
        val invokedUris = mutableListOf<String>()
        var rejections = 0
        val harness = createHarness(
            webView = webView,
            currentEpoch = { epoch },
            isCurrent = { true },
            onInvocation = { _, uri, _ ->
                invokedUris += uri
                true
            },
            onRejected = { rejections++ },
        )

        val timeoutReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000001\n$VALID_URI"), PAGE_ORIGIN, true, timeoutReply)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000L))
        assertEquals(listOf("00000001:rejected"), timeoutReply.messages)
        assertEquals(1, rejections)
        webView.deliverNext("\"$DOC_ID_A\"")
        assertTrue(invokedUris.isEmpty())
        assertEquals(1, timeoutReply.messages.size)

        val driftedTimeoutReply = RecordingReplyProxy()
        harness.receive(
            webView,
            WebMessageCompat("$DOC_ID_A\n00000002\n$VALID_URI"),
            PAGE_ORIGIN,
            true,
            driftedTimeoutReply,
        )
        epoch++
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000L))
        assertEquals(listOf("00000002:rejected"), driftedTimeoutReply.messages)
        assertEquals(1, rejections)
        webView.deliverNext("\"$DOC_ID_A\"")

        webView.throwOnEvaluate = true
        val evalFailReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_A\n00000003\n$VALID_URI"), PAGE_ORIGIN, true, evalFailReply)
        assertEquals(listOf("00000003:rejected"), evalFailReply.messages)
        assertEquals(2, rejections)
        webView.throwOnEvaluate = false

        val staleEpochReply = RecordingReplyProxy()
        harness.receive(
            webView,
            WebMessageCompat("$DOC_ID_A\n00000004\n$VALID_URI"),
            PAGE_ORIGIN,
            true,
            staleEpochReply,
        )
        epoch++
        val newerEpochReply = RecordingReplyProxy()
        harness.receive(
            webView,
            WebMessageCompat("$DOC_ID_B\n00000005\n$OTHER_URI"),
            PAGE_ORIGIN,
            true,
            newerEpochReply,
        )
        webView.deliverNext("\"$DOC_ID_A\"")
        assertTrue(staleEpochReply.messages.isEmpty())
        assertTrue(invokedUris.isEmpty())
        webView.deliverNext("\"$DOC_ID_B\"")
        assertEquals(listOf("00000005:accepted"), newerEpochReply.messages)
        assertEquals(listOf(OTHER_URI), invokedUris)

        val closedReply = RecordingReplyProxy()
        harness.receive(webView, WebMessageCompat("$DOC_ID_B\n00000006\n$VALID_URI"), PAGE_ORIGIN, true, closedReply)
        harness.close()
        harness.close()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000L))
        webView.deliverNext("\"$DOC_ID_B\"")
        harness.receive(webView, WebMessageCompat("$DOC_ID_B\n00000007\n$VALID_URI"), PAGE_ORIGIN, true, closedReply)
        assertTrue(closedReply.messages.isEmpty())
        assertEquals(2, rejections)
        assertEquals(1, invokedUris.size)
    }

    @Test
    fun seededPropertyRandom13023EnforcesNonceEpochAndOriginInvariants() {
        val random = Random(13023)
        repeat(64) { step ->
            val docId = randomHex(random, 32)
            val wrongDocId = mutateHex(docId)
            val reqId = randomHex(random, 8)
            var epoch = random.nextLong(0L, 100_000L)
            val host = "portal$step.example"
            val portSuffix = when (random.nextInt(3)) {
                0 -> ""
                1 -> ":8443"
                else -> ":4443"
            }
            val origin = "https://$host$portSuffix"
            val pageUrl = "$origin/sign?step=$step"
            val uri = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj$step"
            val webView = ProbeWebView(context, pageUrl)
            var invocations = 0
            var rejections = 0
            val acceptInvocation = random.nextBoolean()
            val harness = AttachmentHarness(
                webView = webView,
                currentEpoch = { epoch },
                isCurrent = { true },
                onInvocation = { _, _, _ ->
                    invocations++
                    acceptInvocation
                },
                onRejected = { rejections++ },
            )
            try {
                val badOrigin = when (random.nextInt(4)) {
                    0 -> "http://$host$portSuffix"
                    1 -> "https://evil-$host$portSuffix"
                    2 -> if (portSuffix.isEmpty()) "https://$host:8443" else "https://$host"
                    else -> origin
                }
                val badMainFrame = badOrigin != origin
                val badReply = RecordingReplyProxy()
                harness.receive(webView, WebMessageCompat("$docId\n$reqId\n$uri"), badOrigin, badMainFrame, badReply)
                assertEquals("step=$step", listOf("$reqId:rejected"), badReply.messages)
                assertEquals(0, invocations)
                assertEquals(0, rejections)
                assertTrue(webView.evaluatedScripts.isEmpty())

                val probeMismatchReply = RecordingReplyProxy()
                harness.receive(webView, WebMessageCompat("$docId\n$reqId\n$uri"), origin, true, probeMismatchReply)
                webView.deliverNext("\"$wrongDocId\"")
                assertEquals("step=$step mismatch", listOf("$reqId:rejected"), probeMismatchReply.messages)
                assertEquals(0, invocations)
                assertEquals(0, rejections)

                val validReply = RecordingReplyProxy()
                harness.receive(webView, WebMessageCompat("$docId\n$reqId\n$uri"), origin, true, validReply)
                val driftEpoch = random.nextBoolean()
                if (driftEpoch) epoch++
                webView.deliverNext("\"$docId\"")
                if (driftEpoch) {
                    assertEquals("step=$step drift", listOf("$reqId:rejected"), validReply.messages)
                    assertEquals(0, invocations)
                    assertEquals(0, rejections)
                } else {
                    val expectedReply = if (acceptInvocation) "$reqId:accepted" else "$reqId:rejected"
                    assertEquals("step=$step valid", listOf(expectedReply), validReply.messages)
                    assertEquals(1, invocations)
                    assertEquals(if (acceptInvocation) 0 else 1, rejections)
                }
            } finally {
                harness.close()
                webView.destroy()
            }
        }
    }

    private fun createWebView(displayedUrl: String?): ProbeWebView =
        ProbeWebView(context, displayedUrl).also { trackedWebViews += it }

    private fun createHarness(
        webView: WebView,
        currentEpoch: () -> Long,
        isCurrent: (WebView) -> Boolean,
        onInvocation: (WebView, String, String) -> Boolean,
        onRejected: () -> Unit,
    ): AttachmentHarness = AttachmentHarness(
        webView = webView,
        currentEpoch = currentEpoch,
        isCurrent = isCurrent,
        onInvocation = onInvocation,
        onRejected = onRejected,
    ).also { trackedHarnesses += it }

    private fun randomHex(random: Random, length: Int): String {
        val chars = "0123456789abcdef"
        return buildString(length) {
            repeat(length) { append(chars[random.nextInt(chars.length)]) }
        }
    }

    private fun mutateHex(hex: String): String {
        val replacement = if (hex.first() == '0') '1' else '0'
        return replacement + hex.substring(1)
    }

    private class ProbeWebView(
        context: Context,
        var displayedUrl: String?,
    ) : WebView(context) {
        val evaluatedScripts = mutableListOf<String>()
        var throwOnEvaluate: Boolean = false
        private val callbacks = ArrayDeque<ValueCallback<String>?>()

        override fun getUrl(): String? = displayedUrl

        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            evaluatedScripts += script
            if (throwOnEvaluate) throw IllegalStateException("probe failed")
            callbacks.addLast(resultCallback)
        }

        fun deliverNext(value: String?) {
            callbacks.removeFirstOrNull()?.onReceiveValue(value)
        }
    }

    private class RecordingReplyProxy(
        private val throwOnPost: Boolean = false,
    ) : JavaScriptReplyProxy() {
        val messages = mutableListOf<String>()

        override fun postMessage(message: String) {
            if (throwOnPost) error("reply proxy closed")
            messages += message
        }

        override fun postMessage(message: ByteArray) = Unit

        override fun executeJavaScript(
            script: String,
            resultCallback: WebViewOutcomeReceiver<String, JavaScriptExecutionException>?,
        ) = Unit
    }

    private class AttachmentHarness(
        webView: WebView,
        currentEpoch: () -> Long,
        isCurrent: (WebView) -> Boolean,
        onInvocation: (WebView, String, String) -> Boolean,
        onRejected: () -> Unit,
    ) : AutoCloseable {
        private val attachmentClass = Class.forName(ATTACHMENT_CLASS_NAME)
        private val instance: Any = attachmentClass.getDeclaredConstructor(
            WebView::class.java,
            Function0::class.java,
            Function1::class.java,
            Function3::class.java,
            Function0::class.java,
        ).apply { isAccessible = true }.newInstance(webView, currentEpoch, isCurrent, onInvocation, onRejected)
        private val receiveMethod = attachmentClass.getDeclaredMethod(
            "receive",
            WebView::class.java,
            WebMessageCompat::class.java,
            Uri::class.java,
            Boolean::class.javaPrimitiveType,
            JavaScriptReplyProxy::class.java,
        ).apply { isAccessible = true }

        fun receive(
            owner: WebView,
            message: WebMessageCompat,
            origin: String,
            isMainFrame: Boolean,
            reply: JavaScriptReplyProxy,
        ) {
            receiveMethod.invoke(instance, owner, message, Uri.parse(origin), isMainFrame, reply)
        }

        override fun close() {
            (instance as AutoCloseable).close()
        }
    }

    private companion object {
        const val ATTACHMENT_CLASS_NAME = "dev.junta.firmamobile.browser.AfirmaFrameAttachment"
        const val PAGE_ORIGIN = "https://portal.example"
        const val PAGE_URL = "https://portal.example/tramite?id=1"
        const val DOC_ID_A = "0123456789abcdef0123456789abcdef"
        const val DOC_ID_B = "fedcba9876543210fedcba9876543210"
        const val VALID_URI = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj"
        const val OTHER_URI = "afirma://sign?algorithm=SHA256withRSA&format=PAdES&dat=ZGVm"
        const val DOCUMENT_ID_PROBE = "window.FirmaMobileFrameDocumentId || null"
    }
}
