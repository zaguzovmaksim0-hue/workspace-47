package dev.junta.firmamobile.errordecoder

internal val webViewDecoder = PortalDecoder(::webViewIssue)
internal val siteTlsDecoder = PortalDecoder(::siteTlsIssue)

/**
 * WebViewClient.onReceivedError also fires for resources in an otherwise working page.
 * Pass WebResourceRequest.isForMainFrame; never pass HTTP codes or Chromium net error values.
 */
internal fun decodeWebViewFailure(errorCode: Int, isForMainFrame: Boolean): Issue? =
    if (isForMainFrame) decodePortalError(ErrorSource.WEBVIEW, errorCode.toString()) else null

/** SslError.primaryError only. The caller must still cancel the connection, even for unknown errors. */
internal fun decodeSiteTlsFailure(errorCode: Int): Issue = decodePortalError(ErrorSource.SITE_TLS, errorCode.toString())

private fun webViewIssue(text: String): Issue? = webView[text]

private fun siteTlsIssue(text: String): Issue? = siteTls[text]

private fun MutableMap<String, Issue>.code(number: String, constant: String, issue: Issue) {
    put(number, issue)
    put(constant, issue)
}

// developer.android.com/reference/android/webkit/WebViewClient
private val webView = buildMap {
    code("-2", "ERROR_HOST_LOOKUP", Issue.HOST_LOOKUP)
    code("-3", "ERROR_UNSUPPORTED_AUTH_SCHEME", Issue.LOGIN_METHOD)
    code("-4", "ERROR_AUTHENTICATION", Issue.LOGIN_FAILED)
    code("-5", "ERROR_PROXY_AUTHENTICATION", Issue.PROXY_LOGIN)
    code("-6", "ERROR_CONNECT", Issue.CONNECTION_FAILED)
    code("-7", "ERROR_IO", Issue.NETWORK_IO)
    code("-8", "ERROR_TIMEOUT", Issue.TIMEOUT)
    code("-9", "ERROR_REDIRECT_LOOP", Issue.REDIRECT_LOOP)
    code("-10", "ERROR_UNSUPPORTED_SCHEME", Issue.UNSUPPORTED_SCHEME)
    code("-11", "ERROR_FAILED_SSL_HANDSHAKE", Issue.TLS_HANDSHAKE)
    code("-12", "ERROR_BAD_URL", Issue.BAD_ADDRESS)
    code("-13", "ERROR_FILE", Issue.FILE_UNREADABLE)
    code("-14", "ERROR_FILE_NOT_FOUND", Issue.FILE_MISSING)
    code("-15", "ERROR_TOO_MANY_REQUESTS", Issue.TOO_MANY_REQUESTS)
    code("-16", "ERROR_UNSAFE_RESOURCE", Issue.UNSAFE_RESOURCE)
}

// developer.android.com/reference/android/net/http/SslError; SSL_MAX_ERROR is a sentinel, not a failure.
private val siteTls = buildMap {
    code("0", "SSL_NOTYETVALID", Issue.SITE_FUTURE)
    code("1", "SSL_EXPIRED", Issue.SITE_EXPIRED)
    code("2", "SSL_IDMISMATCH", Issue.SITE_MISMATCH)
    code("3", "SSL_UNTRUSTED", Issue.SITE_UNTRUSTED)
    code("4", "SSL_DATE_INVALID", Issue.SITE_DATE)
    code("5", "SSL_INVALID", Issue.SITE_INVALID)
}
