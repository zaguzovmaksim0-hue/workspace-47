package dev.junta.firmamobile.browser

import android.content.Context
import android.webkit.WebView

/** Network entry points share the same admission gate, including native popup attachment. */
abstract class CookieNetworkWebView(context: Context) : WebView(context) {
    internal var hasStartedNetwork: Boolean = false
        private set
    private var retiredForCleanup = false

    override fun loadUrl(url: String) {
        if (admitNetwork()) super.loadUrl(url)
    }

    override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
        if (admitNetwork()) super.loadUrl(url, additionalHttpHeaders)
    }

    override fun postUrl(url: String, postData: ByteArray) {
        if (admitNetwork()) super.postUrl(url, postData)
    }

    override fun reload() {
        if (admitNetwork()) super.reload()
    }

    override fun goBack() {
        if (admitNetwork()) super.goBack()
    }

    internal fun admitNetwork(): Boolean {
        val allowed = !retiredForCleanup && SessionThirdPartyCookies.admitsNetwork()
        if (allowed) hasStartedNetwork = true
        return allowed
    }

    internal fun blockForCookieRetirement(): Boolean {
        retiredForCleanup = true
        val stopped = runCatching { stopLoading() }.isSuccess
        val blocked = runCatching { settings.blockNetworkLoads = true }.isSuccess
        return stopped && blocked
    }

    override fun destroy() {
        retiredForCleanup = true
        super.destroy()
    }
}
