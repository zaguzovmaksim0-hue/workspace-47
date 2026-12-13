package dev.junta.firmamobile.browser

import android.content.Context
import android.webkit.WebView

/** Network entry points share the same admission gate, including native popup attachment. */
@Suppress("TooManyFunctions")
abstract class CookieNetworkWebView(context: Context) : WebView(context) {
    internal var hasStartedNetwork: Boolean = false
        private set
    private var retiredForCleanup = false
    internal val isCookieRetired: Boolean get() = retiredForCleanup
    internal var rendererGone = false
        private set

    internal fun markRendererGone() {
        rendererGone = true
        retiredForCleanup = true
    }

    internal abstract val thirdPartyCookies: SessionThirdPartyCookies
    internal abstract val chrome: JuntaWebChromeClient

    override fun loadUrl(url: String) {
        if (admitNetwork() && thirdPartyCookies.admitTopLevelNavigation(url, restartable = true)) super.loadUrl(url)
    }

    override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
        if (admitNetwork() && thirdPartyCookies.admitTopLevelNavigation(url, restartable = false)) {
            super.loadUrl(url, additionalHttpHeaders)
        }
    }

    override fun postUrl(url: String, postData: ByteArray) {
        if (admitNetwork() && thirdPartyCookies.admitTopLevelNavigation(url, restartable = false)) {
            super.postUrl(url, postData)
        }
    }

    override fun reload() {
        if (admitNetwork()) super.reload()
    }

    override fun goBack() {
        if (admitNetwork()) super.goBack()
    }

    override fun goForward() {
        if (admitNetwork()) super.goForward()
    }

    override fun goBackOrForward(steps: Int) {
        if (admitNetwork()) super.goBackOrForward(steps)
    }

    override fun loadData(data: String, mimeType: String?, encoding: String?) {
        if (admitNetwork()) super.loadData(data, mimeType, encoding)
    }

    override fun loadDataWithBaseURL(
        baseUrl: String?,
        data: String,
        mimeType: String?,
        encoding: String?,
        historyUrl: String?,
    ) {
        if (!admitNetwork()) return
        if (baseUrl != null) {
            val isHttp = baseUrl.startsWith("http://", ignoreCase = true) ||
                baseUrl.startsWith("https://", ignoreCase = true)
            if (isHttp && !thirdPartyCookies.admitTopLevelNavigation(baseUrl, restartable = false)) {
                return
            }
        }
        super.loadDataWithBaseURL(baseUrl, data, mimeType, encoding, historyUrl)
    }

    internal fun admitNetwork(): Boolean {
        val allowed = !retiredForCleanup && SessionThirdPartyCookies.admitsNetwork()
        if (allowed) hasStartedNetwork = true
        return allowed
    }

    internal fun blockForCookieRetirement(): Boolean {
        retiredForCleanup = true
        chrome.retireCallbacks()
        if (rendererGone) return true
        val stopped = runCatching { stopLoading() }.isSuccess
        val blocked = runCatching { settings.blockNetworkLoads = true }.isSuccess
        return stopped && blocked
    }

    override fun destroy() {
        retiredForCleanup = true
        chrome.retireCallbacks()
        super.destroy()
    }
}
