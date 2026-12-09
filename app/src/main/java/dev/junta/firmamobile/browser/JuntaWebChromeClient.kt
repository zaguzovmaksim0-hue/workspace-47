package dev.junta.firmamobile.browser

import android.os.Message
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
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
    var progressListener: (Int) -> Unit = {},
) : WebChromeClient() {
    var fileChooser: ((WebView, android.webkit.ValueCallback<Array<android.net.Uri>>, FileChooserParams) -> Boolean)? = null

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: android.webkit.ValueCallback<Array<android.net.Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean = fileChooser?.invoke(webView, filePathCallback, fileChooserParams) ?: false

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        progressListener(newProgress.coerceIn(0, 100))
    }

    var createWindow: ((WebView, Boolean, Boolean, android.os.Message) -> Boolean)? = null
    var closeWindow: ((WebView) -> Unit)? = null
    internal var onPopupBlocked: (WebView, PopupBlockReason?) -> Unit = ::showPopupBlockFeedback

    override fun onCloseWindow(window: WebView) { closeWindow?.invoke(window) }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message,
    ): Boolean {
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
        if (decision is PopupWindowDecision.Blocked && view.mayAnnouncePopupBlock(isUserGesture)) {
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
