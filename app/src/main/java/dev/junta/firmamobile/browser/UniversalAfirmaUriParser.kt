package dev.junta.firmamobile.browser

import java.net.URI
import java.util.Locale
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaParameter
import dev.junta.firmamobile.afirma.AfirmaParseErrorCode
import dev.junta.firmamobile.afirma.AfirmaParseResult
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.servlet.AfirmaEndpointPolicy
import dev.junta.firmamobile.network.TrustedOrigin

private const val PERCENT_SEQUENCE_LENGTH = 3
private const val HEX_RADIX = 16
private val PARAMETER_NAME = Regex("[a-z][a-z0-9_-]{0,63}")

// A portal page may use a separate public HTTPS AutoFirma storage/retrieval
// service. Syntax-level admission is deliberately generic, but remains
// fail-closed: AfirmaEndpointPolicy rejects non-HTTPS, malformed, local and
// non-public-shaped endpoints. The transport independently validates resolved
// DNS addresses, disables redirects/retries, and explicit consent displays the
// destination before any upload.
private fun parseParameter(segment: String): Pair<String, AfirmaParameter>? {
    val split = segment.indexOf('=')
    val rawName = if (split < 0) segment else segment.substring(0, split)
    val rawValue = if (split < 0) "" else segment.substring(split + 1)
    val name = decodeComponent(rawName)?.lowercase(Locale.ROOT)?.takeIf(PARAMETER_NAME::matches) ?: return null
    return decodeComponent(rawValue)?.takeUnless { value ->
        value.any { it.isISOControl() && !(name in FOLDABLE_FIELDS && it in "\r\n") }
    }?.let { name to AfirmaParameter(rawValue, it) }
}

private val FOLDABLE_FIELDS = setOf("dat", "properties")

/** URI data, not form data: a literal '+' remains '+'. Decode UTF-8 once, without replacement. */
private fun decodeComponent(value: String): String? {
    if ('%' !in value && value.all { it.code < ASCII_LIMIT }) return value
    return runCatching {
        val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
        try {
            var read = 0
            var write = 0
            while (read < bytes.size) {
                if (bytes[read] == '%'.code.toByte()) {
                    // URI has already verified that every escape is two ASCII hex digits.
                    val high = bytes[read + 1].toInt().toChar().digitToInt(HEX_RADIX)
                    val low = bytes[read + 2].toInt().toChar().digitToInt(HEX_RADIX)
                    bytes[write++] = (high * HEX_RADIX + low).toByte()
                    read += PERCENT_SEQUENCE_LENGTH
                } else {
                    bytes[write++] = bytes[read++]
                }
            }
            bytes.decodeToString(0, write, throwOnInvalidSequence = true)
        } finally {
            bytes.fill(0)
        }
    }.getOrNull()
}

private const val ASCII_LIMIT = 128

class UniversalAfirmaUriParser {
    fun parse(rawUri: String, origin: TrustedOrigin): AfirmaParseResult {
        if (rawUri.length > MAX_URI_CHARS) return AfirmaParseResult.Failure(AfirmaParseErrorCode.URI_TOO_LARGE)
        return parseUri(rawUri, origin)
    }

    private fun parseUri(rawUri: String, origin: TrustedOrigin): AfirmaParseResult {
        val uri = runCatching { URI(rawUri) }.getOrNull()
        val isInvalidUri = uri == null || hasUnsupportedUriShape(uri)
        return if (isInvalidUri) {
            AfirmaParseResult.Failure(AfirmaParseErrorCode.INVALID_URI)
        } else {
            parseOperation(checkNotNull(uri), rawUri, origin)
        }
    }

    private fun parseOperation(uri: URI, rawUri: String, origin: TrustedOrigin): AfirmaParseResult {
        val operation = resolveSupportedOperation(uri)
            ?: return AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSUPPORTED_OPERATION)
        return when (val parsed = parseParameters(uri.rawQuery)) {
            is ParameterParseResult.Success ->
                parseValidatedOperation(operation, rawUri, parsed.parameters, origin)
            is ParameterParseResult.Failure -> AfirmaParseResult.Failure(parsed.code)
        }
    }

    private fun parseValidatedOperation(
        operation: AfirmaOperation,
        rawUri: String,
        parameters: Map<String, List<AfirmaParameter>>,
        origin: TrustedOrigin,
    ): AfirmaParseResult {
        val error = validateParameters(operation, parameters) ?:
            validateCallbacks(parameters, origin)
        return error?.let { AfirmaParseResult.Failure(it) }
            ?: AfirmaParseResult.Success(AfirmaRequest(rawUri, origin, operation, parameters))
    }

    private fun hasUnsupportedUriShape(uri: URI): Boolean {
        val unsupportedScheme = !uri.scheme.equals(AFIRMA_SCHEME, ignoreCase = true)
        return unsupportedScheme || uri.isOpaque || uri.rawAuthority != uri.host ||
            !uri.rawPath.isNullOrEmpty() && uri.rawPath != "/" || uri.rawFragment != null
    }

    private fun resolveSupportedOperation(uri: URI): AfirmaOperation? {
        val operation = AfirmaOperation.entries.firstOrNull {
            it.wireName.equals(uri.host, ignoreCase = true)
        }
        return operation?.takeUnless { it == AfirmaOperation.WEBSOCKET }
    }

    private fun validateParameters(
        operation: AfirmaOperation,
        parameters: Map<String, List<AfirmaParameter>>,
    ): AfirmaParseErrorCode? = when {
        CRITICAL_PARAMETERS.any { parameters[it].orEmpty().size > 1 } ->
            AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER
        operation != AfirmaOperation.SIGN -> null
        REQUIRED_SIGN_PARAMETERS.any { parameters[it]?.singleOrNull()?.decodedValue.isNullOrBlank() } ->
            AfirmaParseErrorCode.MISSING_REQUIRED_PARAMETER
        else -> null
    }

    private fun validateCallbacks(
        parameters: Map<String, List<AfirmaParameter>>,
        origin: TrustedOrigin,
    ): AfirmaParseErrorCode? {
        val unsafeCallback = CALLBACK_PARAMETERS.any { name ->
            parameters[name].orEmpty().any { parameter ->
                val endpoint = runCatching { java.net.URI(parameter.decodedValue) }.getOrNull()
                when {
                    endpoint == null -> true
                    name == RETRIEVAL_CALLBACK_PARAMETER -> !UniversalAfirmaRetrievalPolicy.accepts(endpoint, origin)
                    else -> !AfirmaEndpointPolicy.accepts(endpoint)
                }
            }
        }
        return if (unsafeCallback) AfirmaParseErrorCode.UNSAFE_CALLBACK_URL else null
    }

    private fun parseParameters(encodedQuery: String?): ParameterParseResult = when {
        encodedQuery.isNullOrEmpty() -> ParameterParseResult.Success(emptyMap())
        encodedQuery.count { it == '&' } >= MAX_PARAMETERS ->
            ParameterParseResult.Failure(AfirmaParseErrorCode.TOO_MANY_PARAMETERS)
        else -> {
            val parsedParameters = encodedQuery.split('&').map(::parseParameter)
            if (parsedParameters.all { it != null }) {
                val parameters = parsedParameters.filterNotNull()
                    .groupBy({ it.first }, { it.second })
                ParameterParseResult.Success(parameters)
            } else {
                ParameterParseResult.Failure(AfirmaParseErrorCode.INVALID_PARAMETER)
            }
        }
    }

    private sealed interface ParameterParseResult {
        data class Success(val parameters: Map<String, List<AfirmaParameter>>) : ParameterParseResult
        data class Failure(val code: AfirmaParseErrorCode) : ParameterParseResult
    }

    private companion object {
        const val MAX_URI_CHARS = NativeAfirmaLimits.URI_CHARS
        const val MAX_PARAMETERS = 64
        const val AFIRMA_SCHEME = "afirma"
        val REQUIRED_SIGN_PARAMETERS = setOf("algorithm", "format")
        val CALLBACK_PARAMETERS = setOf("serverurl", "rtservlet", "stservlet")
        const val RETRIEVAL_CALLBACK_PARAMETER = "rtservlet"
        val CRITICAL_PARAMETERS = setOf(
            "dat", "algorithm", "format", "properties", "serverurl", "rtservlet",
            "stservlet", "id", "key", "fileid", "cop", "deskey", "cipherkey",
        )
    }
}
