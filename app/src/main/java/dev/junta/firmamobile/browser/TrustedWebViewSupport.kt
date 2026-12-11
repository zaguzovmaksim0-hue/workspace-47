package dev.junta.firmamobile.browser

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebSettings
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

@SuppressLint("SetJavaScriptEnabled", "RestrictedApi")
@Suppress("DEPRECATION")
internal fun WebSettings.configureTrustedBrowserSettings() {
    javaScriptEnabled = true
    domStorageEnabled = true
    useWideViewPort = true
    loadWithOverviewMode = true
    safeBrowsingEnabled = true
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    allowFileAccess = false
    allowContentAccess = false
    allowFileAccessFromFileURLs = false
    allowUniversalAccessFromFileURLs = false
    javaScriptCanOpenWindowsAutomatically = false
    setSupportMultipleWindows(false)
    setGeolocationEnabled(false)
    mediaPlaybackRequiresUserGesture = true
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
        }
    }
}

internal fun TrustedJuntaWebView.destroyForCookieCleanup(): Boolean {
    if (nativeDestroyed) return true
    chrome.retireCallbacks()
    val listener = onCookieCleanupRetired
    onCookieCleanupRetired = null
    val released = runCatching { listener?.invoke() }.isSuccess
    val destroyed = runCatching {
        (parent as? ViewGroup)?.removeView(this)
        destroy()
        nativeDestroyed
    }.getOrDefault(false)
    return released && destroyed
}
