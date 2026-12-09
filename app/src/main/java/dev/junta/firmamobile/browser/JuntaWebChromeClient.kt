package dev.junta.firmamobile.browser

import android.net.Uri
import android.os.Message
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import dev.junta.firmamobile.ui.showPopupBlockFeedback

internal sealed interface PopupWindowDecision {
    /** Chromium's handoff is already handled, including a completed null handoff. */
    data object Handled : PopupWindowDecision
    data class Blocked(val reason: PopupBlockReason?) : PopupWindowDecision
}

/** Pass through the existing Boolean listener, preserving a single authoritative create call. */
internal fun interface PopupWindowRequest : (WebView, Boolean, Boolean, Message) -> Boolean {
    fun request(view: WebView, dialog: Boolean, gesture: Boolean, message: Message): PopupWindowDecision

    override fun invoke(view: WebView, dialog: Boolean, gesture: Boolean, message: Message): Boolean =
        request(view, dialog, gesture, message) == PopupWindowDecision.Handled
}

private fun WebView.mayAnnouncePopupBlock(userGesture: Boolean): Boolean =
    userGesture && isShown && hasWindowFocus()

class JuntaWebChromeClient(
    progressListener: (Int) -> Unit = {},
) : WebChromeClient() {
    private var callbacksRetired = false
    var progressListener: (Int) -> Unit = progressListener
        set(value) { if (!callbacksRetired) field = value }
    var fileChooser: ((WebView, ValueCallback<Array<Uri>>, FileChooserParams) -> Boolean)? = null
        set(value) { if (!callbacksRetired) field = value }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean {
        if (!acceptsOwnerCallbacks(webView)) return false
        // Once admitted, the owner is responsible for settling the chooser even if it retires reentrantly.
        return fileChooser?.invoke(webView, filePathCallback, fileChooserParams) ?: false
    }

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        if (acceptsOwnerCallbacks(view)) progressListener(newProgress.coerceIn(0, 100))
    }

    var createWindow: ((WebView, Boolean, Boolean, android.os.Message) -> Boolean)? = null
        set(value) { if (!callbacksRetired) field = value }
    var closeWindow: ((WebView) -> Unit)? = null
        set(value) { if (!callbacksRetired) field = value }
    internal var onPopupBlocked: (WebView, PopupBlockReason?) -> Unit = ::showPopupBlockFeedback
        set(value) { if (!callbacksRetired) field = value }

    /** Main-thread terminal reset: no owner closure can be reinstalled after retirement. */
    internal fun retireCallbacks() {
        if (callbacksRetired) return
        progressListener = {}
        fileChooser = null
        createWindow = null
        closeWindow = null
        onPopupBlocked = { _, _ -> }
        callbacksRetired = true
    }

    internal fun acceptsOwnerCallbacks(view: WebView): Boolean {
        if ((view as? CookieNetworkWebView)?.isCookieRetired == true) retireCallbacks()
        return !callbacksRetired
    }

    override fun onCloseWindow(window: WebView) {
        if (acceptsOwnerCallbacks(window)) closeWindow?.invoke(window)
    }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message,
    ): Boolean {
        if (!acceptsOwnerCallbacks(view)) return false
        val decision = when (val handler = createWindow) {
            null -> return false
            is PopupWindowRequest -> handler.request(view, isDialog, isUserGesture, resultMsg)
            else -> if (handler(view, isDialog, isUserGesture, resultMsg)) {
                PopupWindowDecision.Handled
            } else {
                PopupWindowDecision.Blocked(null)
            }
        }
        // Background pages and unprompted scripts must not interrupt another action.
        if (decision is PopupWindowDecision.Blocked && acceptsOwnerCallbacks(view) &&
            view.mayAnnouncePopupBlock(isUserGesture)
        ) {
            val reason = decision.reason ?: PopupBlockReason.MISSING_VALID_OWNER_URL.takeIf {
                PublicBrowserAddress.parseNavigation(view.url.orEmpty()) == null
            }
            onPopupBlocked(view, reason)
        }
        return decision == PopupWindowDecision.Handled
    }

    override fun onJsAlert(
        view: WebView,
        url: String,
        message: String,
        result: JsResult,
    ): Boolean = false

    override fun onJsBeforeUnload(
        view: WebView,
        url: String,
        message: String,
        result: JsResult,
    ): Boolean = false

    override fun onJsConfirm(
        view: WebView,
        url: String,
        message: String,
        result: JsResult,
    ): Boolean = false

    override fun onJsPrompt(
        view: WebView,
        url: String,
        message: String,
        defaultValue: String,
        result: JsPromptResult,
    ): Boolean = false

    override fun onPermissionRequest(request: PermissionRequest) {
        request.deny()
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String,
        callback: GeolocationPermissions.Callback,
    ) {
        callback.invoke(origin, false, false)
    }
}
