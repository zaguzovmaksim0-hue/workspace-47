package dev.junta.firmamobile.browser

import android.net.Uri
import android.os.Message
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import dev.junta.firmamobile.ui.showPopupBlockFeedback

/** Owns the five owner callback slots and their terminal main-thread retirement state. */
internal class ChromeCallbackSlots(progress: (Int) -> Unit) {
    private var callbacksRetired = false
    var progressListener: (Int) -> Unit = progress
        set(value) { if (!callbacksRetired) field = value }
    var fileChooser: ((WebView, ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean)? = null
        set(value) { if (!callbacksRetired) field = value }
    var createWindow: ((WebView, Boolean, Boolean, Message) -> Boolean)? = null
        set(value) { if (!callbacksRetired) field = value }
    var closeWindow: ((WebView) -> Unit)? = null
        set(value) { if (!callbacksRetired) field = value }
    var onPopupBlocked: (WebView, PopupBlockReason?) -> Unit = ::showPopupBlockFeedback
        set(value) { if (!callbacksRetired) field = value }

    /** No owner closure can be reinstalled after retirement. */
    fun retire() {
        if (callbacksRetired) return
        progressListener = {}
        fileChooser = null
        createWindow = null
        closeWindow = null
        onPopupBlocked = { _, _ -> }
        callbacksRetired = true
    }

    fun accepts(view: WebView): Boolean {
        if ((view as? CookieNetworkWebView)?.isCookieRetired == true) retire()
        return !callbacksRetired
    }
}

internal fun JuntaWebChromeClient.retireCallbacks() = callbackSlots.retire()

internal fun JuntaWebChromeClient.acceptsOwnerCallbacks(view: WebView): Boolean = callbackSlots.accepts(view)
