package dev.junta.firmamobile.browser

import android.os.Message
import android.webkit.WebView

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

internal fun WebView.mayAnnouncePopupBlock(userGesture: Boolean): Boolean =
    userGesture && isShown && hasWindowFocus()
