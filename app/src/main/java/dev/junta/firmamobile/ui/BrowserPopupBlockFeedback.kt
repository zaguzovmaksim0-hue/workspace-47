package dev.junta.firmamobile.ui

import android.webkit.WebView
import android.widget.Toast
import androidx.annotation.StringRes
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PopupBlockReason

@StringRes
internal fun popupBlockNextStep(reason: PopupBlockReason?): Int = when (reason) {
    PopupBlockReason.DEPTH_LIMIT_REACHED -> R.string.wave33_popup_depth
    PopupBlockReason.OPERATION_IN_PROGRESS -> R.string.wave33_popup_busy
    PopupBlockReason.OWNER_NOT_ACTIVE -> R.string.wave33_popup_owner
    PopupBlockReason.MISSING_VALID_OWNER_URL -> R.string.wave33_popup_page
    PopupBlockReason.LEASE_UNAVAILABLE -> R.string.wave33_popup_lease
    null -> R.string.wave33_popup_unknown
}

/** A short, non-modal notice. No URL, portal content or request identifier ever enters the text. */
internal fun showPopupBlockFeedback(view: WebView, reason: PopupBlockReason?) {
    val context = view.context
    val step = context.getString(popupBlockNextStep(reason))
    Toast.makeText(context, step, Toast.LENGTH_LONG).show()
}
