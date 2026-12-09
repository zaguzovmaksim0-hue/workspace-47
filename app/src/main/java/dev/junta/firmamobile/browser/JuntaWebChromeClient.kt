package dev.junta.firmamobile.browser

import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

class JuntaWebChromeClient(
    progressListener: (Int) -> Unit = {},
) : WebChromeClient() {
    internal val callbackSlots = ChromeCallbackSlots(progressListener)

    var progressListener: (Int) -> Unit
        get() = callbackSlots.progressListener
        set(value) { callbackSlots.progressListener = value }
    var fileChooser: ((WebView, ValueCallback<Array<Uri>>, FileChooserParams) -> Boolean)?
        get() = callbackSlots.fileChooser
        set(value) { callbackSlots.fileChooser = value }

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

    var createWindow: ((WebView, Boolean, Boolean, android.os.Message) -> Boolean)?
        get() = callbackSlots.createWindow
        set(value) { callbackSlots.createWindow = value }
    var closeWindow: ((WebView) -> Unit)?
        get() = callbackSlots.closeWindow
        set(value) { callbackSlots.closeWindow = value }
    internal var onPopupBlocked: (WebView, PopupBlockReason?) -> Unit
        get() = callbackSlots.onPopupBlocked
        set(value) { callbackSlots.onPopupBlocked = value }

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
            null -> null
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
