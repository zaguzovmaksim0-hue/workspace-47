package dev.junta.firmamobile.browser

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Offers parent-owned AutoScript iframe requests (setter or DOM insertion).
 * Every path uses the same top-frame, origin, document nonce and epoch checks. */
internal class VerifiedAfirmaFrameBridge(
    private val currentEpoch: () -> Long,
    private val isCurrent: (WebView) -> Boolean,
    private val onInvocation: (WebView, String, String) -> Boolean,
    private val onRejected: () -> Unit,
) {
    fun attach(webView: WebView): AutoCloseable {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return AutoCloseable {}
        val script = StaticBridgeJavascript.frame(webView.context.resources)
        return AfirmaFrameAttachment(webView, currentEpoch, isCurrent, onInvocation, onRejected).attach(script)
    }
}

private class AfirmaFrameAttachment(
    private val webView: WebView,
    private val currentEpoch: () -> Long,
    private val isCurrent: (WebView) -> Boolean,
    private val onInvocation: (WebView, String, String) -> Boolean,
    private val onRejected: () -> Unit,
) : AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var listenerAttached = false
    private var scriptHandler: ScriptHandler? = null
    private var pending: AfirmaFrameDocument? = null
    private var timeout: Runnable? = null
    private var pendingUri: String? = null

    fun attach(script: String): AutoCloseable {
        try {
            WebViewCompat.addWebMessageListener(webView, BRIDGE_NAME, ORIGIN_RULES) {
                    owner, message, sourceOrigin, isMainFrame, reply ->
                receive(owner, message, sourceOrigin, isMainFrame, reply)
            }
            listenerAttached = true
            scriptHandler = WebViewCompat.addDocumentStartJavaScript(webView, script, ORIGIN_RULES)
        } finally {
            if (scriptHandler == null) close()
        }
        return this
    }

    private fun receive(
        owner: WebView, message: WebMessageCompat, origin: Uri, isMainFrame: Boolean, reply: JavaScriptReplyProxy,
    ) {
        val raw = if (ownsWebView(owner) && message.type == WebMessageCompat.TYPE_STRING) {
            message.data
        } else {
            null
        } ?: return
        val request = VerifiedAfirmaFrameSource.parseMessage(raw)
        if (request == null) {
            VerifiedAfirmaFrameSource.extractRequestId(raw)?.let { requestId ->
                runCatching { reply.postMessage("$requestId:rejected") }
            }
            return
        }
        val document = AfirmaFrameDocument(owner.url.orEmpty(), currentEpoch(), request.documentId)
        val acknowledge: (Boolean) -> Unit = { accepted ->
            if (request.requestId.isNotEmpty()) {
                runCatching { reply.postMessage(request.requestId + if (accepted) ":accepted" else ":rejected") }
            }
        }
        if (VerifiedAfirmaFrameSource.permitsSource(origin.toString(), isMainFrame, document)) {
            val uri = NativeAfirmaNavigation.extract(request.uri)
            when {
                uri == null -> {
                    acknowledge(false)
                    onRejected()
                }
                pending == document && pendingUri == uri -> acknowledge(true)
                pending?.navigationEpoch == document.navigationEpoch -> {
                    acknowledge(false)
                    onRejected()
                }
                else -> verifyCurrentDocument(document, uri, acknowledge)
            }
        } else acknowledge(false)
    }

    private fun verifyCurrentDocument(document: AfirmaFrameDocument, uri: String, acknowledge: (Boolean) -> Unit) {
        abandonVerification()
        pending = document
        pendingUri = uri
        val expiry = Runnable {
            if (pending === document) {
                abandonVerification()
                acknowledge(false)
                if (owns(document)) onRejected()
            }
        }
        timeout = expiry
        handler.postDelayed(expiry, VERIFICATION_TIMEOUT_MILLIS)
        try {
            webView.evaluateJavascript(DOCUMENT_ID_PROBE) { result ->
                finishVerification(document, uri, result, acknowledge)
            }
        } catch (_: Exception) {
            if (pending === document) {
                abandonVerification()
                acknowledge(false)
                if (owns(document)) onRejected()
            }
        }
    }

    private fun finishVerification(
        document: AfirmaFrameDocument, uri: String, result: String?, acknowledge: (Boolean) -> Unit,
    ) {
        if (pending !== document) return
        abandonVerification()
        if (!owns(document)) { acknowledge(false); return }
        val id = VerifiedAfirmaFrameSource.documentIdFromJavascript(result)
        val actual = AfirmaFrameDocument(webView.url.orEmpty(), currentEpoch(), id.orEmpty())
        val verified = VerifiedAfirmaFrameSource.isCurrent(document, actual)
        val accepted = verified && runCatching { onInvocation(webView, uri, document.pageUrl) }.getOrDefault(false)
        acknowledge(accepted)
        if (verified && !accepted) onRejected()
    }

    private fun ownsWebView(owner: WebView): Boolean = !closed && owner === webView && isCurrent(owner)

    private fun owns(document: AfirmaFrameDocument): Boolean =
        !closed && isCurrent(webView) && currentEpoch() == document.navigationEpoch

    private fun abandonVerification() {
        timeout?.let(handler::removeCallbacks)
        timeout = null
        pending = null
        pendingUri = null
    }

    override fun close() {
        if (closed) return
        closed = true
        abandonVerification()
        try {
            scriptHandler?.remove()
        } finally {
            scriptHandler = null
            if (listenerAttached) WebViewCompat.removeWebMessageListener(webView, BRIDGE_NAME)
            listenerAttached = false
        }
    }

    private companion object {
        const val BRIDGE_NAME = "FirmaMobileFrameAfirma"
        const val DOCUMENT_ID_PROBE = "window.FirmaMobileFrameDocumentId || null"
        const val VERIFICATION_TIMEOUT_MILLIS = 5_000L
        val ORIGIN_RULES = setOf("*")
    }
}
