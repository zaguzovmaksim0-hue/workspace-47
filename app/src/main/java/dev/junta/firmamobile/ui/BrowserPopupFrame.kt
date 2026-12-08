package dev.junta.firmamobile.ui

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.junta.firmamobile.browser.BrowserPopupStack
import dev.junta.firmamobile.browser.PopupClearGeneration
import java.util.UUID

/** Carries the shared chain and the direct native view, never a descendant's view. */
internal class BrowserPopupFrame(
    val stack: BrowserPopupStack,
    val token: UUID,
    val clearLease: PopupTreeClearLease,
    val resetSession: () -> Unit,
    val deleteAllBrowserData: () -> Unit,
) {
    var hasVisibleChild by mutableStateOf(false)
    private var retired = false
    private var view: WebView? = null
    private var releaseView: (() -> Unit)? = null
    private var replacementOwner: WebView? = null

    fun bind(owner: WebView, release: () -> Unit): Boolean {
        if (retired) {
            release()
            return false
        }
        view = owner
        releaseView = release
        return true
    }

    val hasBoundView: Boolean get() = view != null

    fun owns(owner: WebView): Boolean = view === owner

    // Only an explicit, independently authorized TLS handoff may replace a native view in this frame.
    fun allowReplacement(owner: WebView): Boolean {
        if (retired || !owns(owner) || !stack.isTop(token)) return false
        replacementOwner = owner
        return true
    }

    fun consumeReplacement(owner: WebView): Boolean {
        val validOwner = replacementOwner === owner && owns(owner)
        if (retired || !validOwner || !stack.isTop(token)) return false
        replacementOwner = null
        return true
    }

    fun forget(owner: WebView) {
        if (view === owner) {
            view = null
            releaseView = null
        }
    }

    fun release() {
        retired = true
        replacementOwner = null
        val action = releaseView
        view = null
        releaseView = null
        action?.invoke()
    }
}

internal val LocalBrowserPopupFrame = staticCompositionLocalOf<BrowserPopupFrame?> { null }


/** Root-owned Compose state: no dependency on a retiring child's identity. */
internal class PopupTreeClearLease {
    private val lease = PopupClearGeneration()
    var preserving by mutableStateOf(false)
        private set

    fun begin(): Long = lease.begin().also { preserving = true }

    fun complete(generation: Long) {
        if (lease.complete(generation)) preserving = false
    }

    fun completeCurrent() {
        if (lease.completeCurrent()) preserving = false
    }
}
