package dev.junta.firmamobile.browser

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import java.net.URI
import dev.junta.firmamobile.afirma.AfirmaUriParser
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.Capability
import dev.junta.firmamobile.profile.ProfileId
import org.json.JSONObject

data class WebBridgeMessage(
    val requestId: String,
    val uri: String,
    val sourceOrigin: TrustedOrigin,
    val documentId: String? = null,
)

enum class WebMessageErrorCode {
    MESSAGE_TOO_LARGE,
    UNTRUSTED_ORIGIN,
    MALFORMED_JSON,
    UNSUPPORTED_TYPE,
    INVALID_REQUEST_ID,
    INVALID_DOCUMENT_ID,
    INVALID_URI,
    UNSUPPORTED_URI_SCHEME,
}

sealed interface WebMessageParseResult {
    data class Success(val message: WebBridgeMessage) : WebMessageParseResult

    data class Failure(val code: WebMessageErrorCode) : WebMessageParseResult
}

enum class WebMessageReplyStatus(val wireValue: String) {
    ACCEPTED("accepted"),
    DUPLICATE("duplicate"),
    REJECTED("rejected"),
}

object WebMessageProtocol {
    const val MAX_MESSAGE_CHARS = AfirmaUriParser.MAX_URI_CHARS + 4096
    private const val MESSAGE_TYPE = "AFIRMA_URI"
    private const val REPLY_TYPE = "AFIRMA_ACK"

    fun parse(
        rawMessage: String,
        sourceOrigin: Uri,
        expectedProfileId: ProfileId,
    ): WebMessageParseResult {
        if (rawMessage.length > MAX_MESSAGE_CHARS) {
            return WebMessageParseResult.Failure(WebMessageErrorCode.MESSAGE_TOO_LARGE)
        }
        if (!isSerializedOrigin(sourceOrigin)) {
            return WebMessageParseResult.Failure(WebMessageErrorCode.UNTRUSTED_ORIGIN)
        }
        val trustedOrigin = JuntaOriginPolicy.signingOriginFor(
            sourceOrigin,
            expectedProfileId,
        ) ?: return WebMessageParseResult.Failure(WebMessageErrorCode.UNTRUSTED_ORIGIN)
        val profile = BuiltInSiteProfiles.runtimeRegistry.profile(expectedProfileId)
        if (profile == null || Capability.AFIRMA_URI !in profile.capabilities) {
            return WebMessageParseResult.Failure(WebMessageErrorCode.UNTRUSTED_ORIGIN)
        }
        return parseEnvelope(rawMessage, trustedOrigin)
    }

    private fun isSerializedOrigin(value: Uri): Boolean {
        val uri = runCatching { URI(value.toString()) }.getOrNull() ?: return false
        return uri.rawPath in setOf("", "/") && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawUserInfo == null && uri.host != null && !uri.rawAuthority.endsWith(':')
    }

    private fun parseEnvelope(rawMessage: String, trustedOrigin: TrustedOrigin): WebMessageParseResult {
        val envelope = FlatBridgeEnvelope.read(rawMessage)
        val json = envelope.fields
        val requestId = json.opt("requestId") as? String ?: ""
        val rawUri = json.opt("uri") as? String ?: ""
        val documentId = json.opt("documentId") as? String
        val error = when {
            !envelope.valid -> WebMessageErrorCode.MALFORMED_JSON
            json.opt("type") != MESSAGE_TYPE -> WebMessageErrorCode.UNSUPPORTED_TYPE
            !UUID_PATTERN.matches(requestId) -> WebMessageErrorCode.INVALID_REQUEST_ID
            documentId != null && !DOCUMENT_ID.matches(documentId) -> WebMessageErrorCode.INVALID_DOCUMENT_ID
            else -> uriError(rawUri)
        }
        return if (error == null) {
            WebMessageParseResult.Success(WebBridgeMessage(requestId, rawUri, trustedOrigin, documentId))
        } else {
            WebMessageParseResult.Failure(error)
        }
    }

    private fun uriError(rawUri: String): WebMessageErrorCode? {
        val scheme = rawUri.substringBefore(':', "")
        return when {
            rawUri.isBlank() || rawUri.length > AfirmaUriParser.MAX_URI_CHARS ||
                rawUri.any(Char::isISOControl) -> WebMessageErrorCode.INVALID_URI
            !scheme.equals("afirma", true) && !scheme.equals("intent", true) ->
                WebMessageErrorCode.UNSUPPORTED_URI_SCHEME
            else -> null
        }
    }

    fun replyJson(
        requestId: String,
        status: WebMessageReplyStatus,
        errorCode: String? = null,
    ): String {
        require(UUID_PATTERN.matches(requestId))
        require(errorCode == null || ERROR_CODE_PATTERN.matches(errorCode))
        return JSONObject()
            .put("type", REPLY_TYPE)
            .put("requestId", requestId)
            .put("status", status.wireValue)
            .apply { if (errorCode != null) put("errorCode", errorCode) }
            .toString()
    }

    private val DOCUMENT_ID = Regex("[0-9a-f]{32}")
    private val UUID_PATTERN = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    )
    private val ERROR_CODE_PATTERN = Regex("[A-Z][A-Z0-9_]{0,63}")
}

/** Both reviewed bridge envelopes contain only strings and explicit nulls. Never recurse
 * into a JSON tree or coerce values. On refusal only an already observed type may classify it.
 */
internal class FlatBridgeEnvelope private constructor(val fields: JSONObject, val valid: Boolean) {
    companion object {
        private const val MAX_FIELDS = 16
        private const val MAX_FIELD_NAME = 64

        fun read(raw: String): FlatBridgeEnvelope {
            val fields = JSONObject()
            val valid = runCatching {
                JsonReader(StringReader(raw)).use { reader ->
                    reader.isLenient = false
                    reader.beginObject()
                    while (reader.hasNext()) readField(reader, fields)
                    reader.endObject()
                    reader.peek() == JsonToken.END_DOCUMENT
                }
            }.getOrDefault(false)
            return FlatBridgeEnvelope(fields, valid)
        }

        private fun readField(reader: JsonReader, fields: JSONObject) {
            val name = reader.nextName()
            require(fields.length() < MAX_FIELDS && name.length <= MAX_FIELD_NAME && !fields.has(name))
            val field = when (reader.peek()) {
                JsonToken.STRING -> reader.nextString()
                JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
                else -> throw IllegalArgumentException("Expected a text field")
            }
            fields.put(name, field)
        }
    }
}
