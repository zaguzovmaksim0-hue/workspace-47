package dev.junta.firmamobile.browser

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.junta.firmamobile.BuildConfig
import dev.junta.firmamobile.browser.download.PopupDownloadProvenance

@SuppressLint("SetJavaScriptEnabled")
class TrustedJuntaWebView internal constructor(
    context: Context,
    parentCookies: SessionThirdPartyCookies?,
    rootCookieHandoff: CookieRootHandoff? = null,
    private val cookieAcceptance: (WebView, Boolean) -> Unit = { view, accept ->
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, accept)
    },
) : CookieNetworkWebView(context) {
    constructor(context: Context) : this(context, null)
    private val defaultUserAgent = settings.userAgentString.orEmpty()
    private val mobileUserAgent = BrowserUserAgentPolicy.mobile(defaultUserAgent)
    internal override val chrome = JuntaWebChromeClient()
    internal var uploadChooserOutcomeListener: (UploadChooserOutcome) -> Unit = {}
    private val downloads = dev.junta.firmamobile.browser.download.BrowserDownloadCapture(this)
    private var httpAuthClient: HttpAuthWebViewClient? = null
    internal var webAuthnEngineState: WebAuthnEngineState = WebAuthnEngineState.UNSUPPORTED
        private set
    internal var isNativeReleased: Boolean = false
        private set
    internal var nativeDestroyed = false
        private set
    internal var onCookieCleanupRetired: (() -> Unit)? = null

    override fun setWebViewClient(client: WebViewClient) {
        httpAuthClient?.close()
        downloads.clear()
        val wrapped = HttpAuthWebViewClient(
            client,
            downloads::observe,
            downloads::observePopup,
            {
                // HttpAuthWebViewClient marks the renderer gone before calling this invalidation.
                if (isCookieRetired) chrome.retireCallbacks()
                downloads.invalidatePopup()
            },
            downloads::popupPageStarted,
        )
        httpAuthClient = wrapped
        super.setWebViewClient(wrapped)
    }

    private var nativeReleaseScheduled = false

    internal fun beginNativeRelease(): Boolean {
        if (nativeReleaseScheduled || isNativeReleased) return false
        nativeReleaseScheduled = true
        chrome.retireCallbacks()
        thirdPartyCookies.retirementActions.revokeNativeCookieLease()
        downloads.invalidatePopup()
        return true
    }

    override fun destroy() {
        if (isNativeReleased) return
        chrome.retireCallbacks()
        thirdPartyCookies.release()
        onCookieCleanupRetired = null
        isNativeReleased = true
        val auth = httpAuthClient
        httpAuthClient = null
        uploadChooserOutcomeListener = {}
        try {
            runPopupCleanup({ downloads.close(rendererGone) }, { auth?.close() })
        } finally {
            super.destroy()
            nativeDestroyed = true
        }
    }

    internal override val thirdPartyCookies: SessionThirdPartyCookies

    init {
        settings.configureTrustedBrowserSettings()
        if (settings.userAgentString != mobileUserAgent) settings.userAgentString = mobileUserAgent
        webAuthnEngineState = NativeWebAuthnSupport.configure(settings)
        webChromeClient = chrome
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
        }
        cookieAcceptance(this, false)
        thirdPartyCookies = SessionThirdPartyCookies(this, parentCookies, rootCookieHandoff, cookieAcceptance)
        setWebContentsDebuggingEnabled(BuildConfig.ENABLE_WEBVIEW_CONTENTS_DEBUGGING)
    }

    /** Apply before the first navigation or through the owning browser's secure reload action. */
    fun setDesktopSite(enabled: Boolean) {
        val userAgent = if (enabled) BrowserUserAgentPolicy.desktop(defaultUserAgent) else mobileUserAgent
        if (settings.userAgentString != userAgent) settings.userAgentString = userAgent
    }

    /** Window requests are handled only when an owning browser host opts in. */
    fun setPopupListeners(
        create: ((WebView, Boolean, Boolean, android.os.Message) -> Boolean)?,
        close: ((WebView) -> Unit)?,
        allowScriptedWindows: Boolean = false,
    ) {
        if (!chrome.acceptsOwnerCallbacks(this)) return
        chrome.createWindow = create
        chrome.closeWindow = close
        settings.setSupportMultipleWindows(create != null)
        // The caller must supply a native confirmation gate for non-gesture requests.
        settings.javaScriptCanOpenWindowsAutomatically = create != null && allowScriptedWindows
    }

    internal var popupBlockListener: (WebView, PopupBlockReason?) -> Unit
        get() = chrome.onPopupBlocked
        set(value) { if (chrome.acceptsOwnerCallbacks(this)) chrome.onPopupBlocked = value }

    fun setDocumentDownloadLauncher(
        canRespond: () -> Boolean,
        launch: ((WebView, android.content.Intent) -> Boolean)?,
    ) {
        downloads.configure(canRespond, launch)
    }

    internal fun bindPopupDownloadProvenance(provenance: PopupDownloadProvenance<WebView>, currentEpoch: () -> Long?) {
        downloads.bindPopup(provenance, currentEpoch)
    }

    /** [identity] returns the certificate session for a download endpoint, or null. */
    internal fun setDocumentDownloadClientIdentity(
        identity: (java.net.URI, String) -> dev.junta.firmamobile.browser.download.ClientTlsIdentity?,
    ) {
        downloads.setClientIdentity(identity)
    }

    fun setPageProgressListener(listener: (Int) -> Unit) {
        if (chrome.acceptsOwnerCallbacks(this)) chrome.progressListener = listener
    }

    fun setFileChooserListener(
        listener: (WebView, ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    ) {
        if (chrome.acceptsOwnerCallbacks(this)) chrome.fileChooser = listener
    }
}
