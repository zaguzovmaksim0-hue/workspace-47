package dev.junta.firmamobile.browser

import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import java.net.URI
import java.util.Locale

internal data class AfirmaFrameDocument(
    val pageUrl: String,
    val navigationEpoch: Long,
    val documentId: String,
)

internal data class AfirmaFrameMessage(val documentId: String, val uri: String, val requestId: String = "")

/** Browser-supplied frame metadata is authority; a URI or an iframe's parent is not. */
@Suppress("TooManyFunctions")
internal object VerifiedAfirmaFrameSource {
    private val documentIdPattern = Regex("[0-9a-f]{32}")
    private const val DOCUMENT_ID_CHARS = 32
    private const val MESSAGE_PREFIX_CHARS = DOCUMENT_ID_CHARS + 1
    private const val REQUEST_ID_CHARS = 8
    private val requestIdPattern = Regex("[0-9a-f]{8}")
    private const val JSON_QUOTE_CHARS = 2
    private const val HTTPS_DEFAULT_PORT = 443

    fun parseMessage(raw: String): AfirmaFrameMessage? {
        if (!hasMessagePrefix(raw)) return null
        val documentId = raw.substring(0, DOCUMENT_ID_CHARS)
        return if (documentIdPattern.matches(documentId)) readEnvelope(raw, documentId) else null
    }

    fun extractRequestId(raw: String): String? {
        val separatorIndex = MESSAGE_PREFIX_CHARS + REQUEST_ID_CHARS
        if (raw.length <= separatorIndex || raw[DOCUMENT_ID_CHARS] != '\n' || raw[separatorIndex] != '\n') {
            return null
        }
        val requestId = raw.substring(MESSAGE_PREFIX_CHARS, separatorIndex)
        return requestId.takeIf(requestIdPattern::matches)
    }

    private fun readEnvelope(raw: String, documentId: String): AfirmaFrameMessage? {
        // Only the fixed-width prefix is an envelope. Do not copy or split a
        // potentially multi-megabyte URI to locate a request number.
        val tagged = raw.getOrNull(MESSAGE_PREFIX_CHARS + REQUEST_ID_CHARS) == '\n'
        val uriStart = if (tagged) MESSAGE_PREFIX_CHARS + REQUEST_ID_CHARS + 1 else MESSAGE_PREFIX_CHARS
        val requestId = if (tagged) raw.substring(MESSAGE_PREFIX_CHARS, uriStart - 1) else ""
        val validTag = !tagged || requestIdPattern.matches(requestId)
        val candidateUri = if (validTag && raw.length - uriStart <= NativeAfirmaLimits.URI_CHARS) {
            raw.substring(uriStart)
        } else null
        val validUri = candidateUri != null &&
            NativeAfirmaNavigation.recognizes(candidateUri) &&
            hasNoControls(raw, uriStart)
        return if (validTag && validUri) AfirmaFrameMessage(documentId, checkNotNull(candidateUri), requestId) else null
    }

    private fun hasNoControls(raw: String, start: Int): Boolean {
        for (index in start until raw.length) if (raw[index].isISOControl()) return false
        return true
    }

    private fun hasMessagePrefix(raw: String): Boolean =
        raw.length > MESSAGE_PREFIX_CHARS &&
            raw.length <= NativeAfirmaLimits.URI_CHARS + MESSAGE_PREFIX_CHARS + REQUEST_ID_CHARS + 1 &&
            raw[DOCUMENT_ID_CHARS] == '\n'

    fun permitsSource(sourceOrigin: String, isMainFrame: Boolean, document: AfirmaFrameDocument): Boolean {
        if (!isMainFrame || document.navigationEpoch !in 0L until Long.MAX_VALUE ||
            !documentIdPattern.matches(document.documentId)
        ) return false
        val page = PublicBrowserAddress.parseNavigation(document.pageUrl)
        val source = PublicBrowserAddress.parseNavigation(sourceOrigin)?.takeIf(::isBareOrigin)
        return page != null && source != null && origin(page) == origin(source)
    }

    private fun isBareOrigin(source: URI): Boolean {
        val originPath = source.rawPath.isNullOrEmpty() || source.rawPath == "/"
        return source.rawQuery == null && source.rawFragment == null && originPath
    }

    fun isCurrent(expected: AfirmaFrameDocument, actual: AfirmaFrameDocument): Boolean =
        actual.navigationEpoch in 0L until Long.MAX_VALUE &&
            expected == actual && documentIdPattern.matches(actual.documentId)

    fun documentIdFromJavascript(result: String?): String? =
        result?.takeIf(::isQuotedDocumentId)?.let { it.substring(1, it.lastIndex) }
            ?.takeIf(documentIdPattern::matches)

    private fun isQuotedDocumentId(result: String): Boolean =
        result.length == DOCUMENT_ID_CHARS + JSON_QUOTE_CHARS && result.first() == '"' && result.last() == '"'

    private fun origin(uri: URI): String {
        val port = if (uri.port == -1) HTTPS_DEFAULT_PORT else uri.port
        return "https://${uri.host.lowercase(Locale.ROOT)}:$port"
    }
}
