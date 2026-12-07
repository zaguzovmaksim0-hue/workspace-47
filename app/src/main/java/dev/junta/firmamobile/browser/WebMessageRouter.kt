package dev.junta.firmamobile.browser

import android.net.Uri
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.profile.ProfileId

sealed interface WebMessageRouteResult {
    data class Accepted(
        val requestId: String,
        val request: AfirmaRequest,
    ) : WebMessageRouteResult

    data class NativeAccepted(val message: WebBridgeMessage) : WebMessageRouteResult

    data class Rejected(
        val requestId: String?,
        val errorCode: String,
    ) : WebMessageRouteResult
}

class WebMessageRouter(
    private val profileId: ProfileId,
    private val navigationPolicy: JuntaNavigationPolicy = JuntaNavigationPolicy(profileId),
) {
    fun route(
        rawMessage: String,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        nativeUriOnly: Boolean = false,
    ): WebMessageRouteResult {
        return when (
            val result = WebMessageProtocol.parse(
                rawMessage = rawMessage,
                sourceOrigin = sourceOrigin,
                expectedProfileId = profileId,
            )
        ) {
            is WebMessageParseResult.Success -> routeParsed(result.message, isMainFrame, nativeUriOnly)
            is WebMessageParseResult.Failure -> WebMessageRouteResult.Rejected(null, result.code.name)
        }
    }

    private fun routeParsed(
        parsed: WebBridgeMessage,
        isMainFrame: Boolean,
        nativeUriOnly: Boolean,
    ): WebMessageRouteResult = when {
        !isMainFrame -> WebMessageRouteResult.Rejected(parsed.requestId, ERROR_NOT_MAIN_FRAME)
        nativeUriOnly && parsed.documentId == null ->
            WebMessageRouteResult.Rejected(parsed.requestId, WebMessageErrorCode.INVALID_DOCUMENT_ID.name)
        nativeUriOnly -> {
            val canonical = NativeAfirmaNavigation.extract(parsed.uri)
            if (canonical == null) {
                WebMessageRouteResult.Rejected(parsed.requestId, WebMessageErrorCode.INVALID_URI.name)
            } else {
                WebMessageRouteResult.NativeAccepted(parsed.copy(uri = canonical))
            }
        }
        else -> routeLegacy(parsed)
    }

    private fun routeLegacy(parsed: WebBridgeMessage): WebMessageRouteResult {
        return when (
            val decision = navigationPolicy.decide(
                targetUrl = parsed.uri,
                currentPageUrl = parsed.sourceOrigin.serialized,
            )
        ) {
            is NavigationDecision.HandleAfirma -> WebMessageRouteResult.Accepted(
                requestId = parsed.requestId,
                request = decision.request,
            )
            is NavigationDecision.Block -> WebMessageRouteResult.Rejected(
                requestId = parsed.requestId,
                errorCode = decision.reason.name,
            )
            NavigationDecision.AllowInWebView,
            is NavigationDecision.OpenExternal,
            is NavigationDecision.OpenOfficialAutoFirma,
            is NavigationDecision.UpgradeToHttps,
            -> WebMessageRouteResult.Rejected(
                requestId = parsed.requestId,
                errorCode = ERROR_UNEXPECTED_NAVIGATION,
            )
        }
    }

    private companion object {
        const val ERROR_NOT_MAIN_FRAME = "NOT_MAIN_FRAME"
        const val ERROR_UNEXPECTED_NAVIGATION = "UNEXPECTED_NAVIGATION"
    }
}
