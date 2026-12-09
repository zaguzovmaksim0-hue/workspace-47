package dev.junta.firmamobile.browser

import android.os.Message
import android.webkit.WebView
import dev.junta.firmamobile.browser.download.PopupDownloadProvenance

/** Completes exactly one Chromium window handoff, never by replaying a URL. */
class BrowserPopupTransport private constructor(
    private var parent: WebView?,
    private var message: Message?,
    private var transport: WebView.WebViewTransport?,
    private var canAttach: (() -> Boolean)?,
    val initialDesktopSite: Boolean = false,
) {
    private var downloadProvenance: PopupDownloadProvenance<WebView>? = null
    private var downloadEpoch: (() -> Long?)? = null

    internal fun prepareDownloads(epoch: Long, currentEpoch: () -> Long?) {
        val opener = parent?.takeIf { message != null && downloadProvenance == null } ?: return
        val openerPage = opener.url.orEmpty()
        val origin = PopupDownloadProvenance.exactOrigin(openerPage) ?: return
        downloadProvenance = PopupDownloadProvenance(origin, epoch)
        downloadEpoch = {
            currentEpoch().takeIf { opener.url == openerPage }
        }
    }

    internal fun invalidateDownloads() {
        downloadProvenance?.invalidate()
        downloadProvenance = null
        downloadEpoch = null
    }

    private fun bindDownloads(child: WebView) {
        val provenance = downloadProvenance ?: return
        val currentEpoch = downloadEpoch ?: return
        if (child is TrustedJuntaWebView && provenance.bind(child)) {
            child.bindPopupDownloadProvenance(provenance, currentEpoch)
            downloadEpoch = null
        } else {
            invalidateDownloads()
        }
    }
    internal val parentCookies: SessionThirdPartyCookies?
        get() = (parent as? TrustedJuntaWebView)?.thirdPartyCookies

    var attached: Boolean = false
        private set

    fun attach(child: WebView): Boolean {
        val pending = message ?: return false
        val native = transport ?: return false
        if (child === parent || !child.isAttachedToWindow ||
            (child.url != null && child.url != "about:blank") || pending.obj !== native
        ) return false
        if (!runCatching { canAttach?.invoke() == true }.getOrDefault(false) || message !== pending) return false
        val cookies = parentCookies
        if (cookies != null && (child as? TrustedJuntaWebView)?.thirdPartyCookies
                ?.admitPopupAttachment(cookies) != true
        ) return false
        releaseReferences()
        return try {
            bindDownloads(child)
            native.webView = child
            pending.sendToTarget()
            attached = true
            true
        } catch (_: Exception) {
            invalidateDownloads()
            // Sending may have crossed the platform boundary: no second send.
            false
        }
    }

    fun cancel() {
        invalidateDownloads()
        val pending = message ?: return
        val native = transport
        releaseReferences()
        if (native == null || pending.obj !== native) return
        runCatching { native.webView = null; pending.sendToTarget() }
    }

    private fun releaseReferences() {
        parent = null; message = null; transport = null; canAttach = null
    }

    companion object {
        fun create(
            parent: WebView,
            message: Message,
            initialDesktopSite: Boolean = false,
            canAttach: () -> Boolean,
        ): BrowserPopupTransport? {
            val native = message.obj as? WebView.WebViewTransport
            return if (native != null && message.target != null) {
                BrowserPopupTransport(parent, message, native, canAttach, initialDesktopSite)
            } else {
                null
            }
        }
    }
}
