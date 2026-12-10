package dev.junta.firmamobile.afirma

import java.net.URI
import java.util.Locale

internal object AfirmaUriSyntax {
    private const val AFIRMA_SCHEME = "afirma"
    private const val MAX_PARAMETERS = 64
    private const val PERCENT_SEQUENCE_LENGTH = 3
    private const val HEX_RADIX = 16
    private const val HEX_LETTER_OFFSET = 10
    private const val ASCII_LIMIT = 128

    private val PARAMETER_NAME = Regex("[a-z][a-z0-9_-]{0,63}")
    private val FOLDABLE_FIELDS = setOf("dat", "properties")
    private val REQUIRED_SIGN_PARAMETERS = setOf("algorithm", "format")
    private val CRITICAL_PARAMETERS = setOf(
        "dat", "algorithm", "format", "properties", "serverurl", "rtservlet",
        "stservlet", "id", "key", "fileid", "cop", "deskey", "cipherkey",
    )

    val CALLBACK_PARAMETERS = setOf("serverurl", "rtservlet", "stservlet")

    sealed interface Result {
        data class Success(
            val operation: AfirmaOperation,
            val parameters: Map<String, List<AfirmaParameter>>,
        ) : Result

        data class Failure(val code: AfirmaParseErrorCode) : Result
    }

    fun parse(rawUri: String, supportedOperations: Set<AfirmaOperation>): Result {
        val fullUri = runCatching { URI(rawUri) }.getOrNull()
        val uri = fullUri ?: parseWithEscapedPercent(rawUri)
        val host = uri?.takeIf(::hasSupportedShape)?.host?.lowercase(Locale.ROOT)
        val operation = host?.let { wire ->
            supportedOperations.firstOrNull { it.wireName == wire }
        }
        return when {
            host == null -> Result.Failure(AfirmaParseErrorCode.INVALID_URI)
            operation == null -> Result.Failure(AfirmaParseErrorCode.UNSUPPORTED_OPERATION)
            fullUri == null -> Result.Failure(AfirmaParseErrorCode.MALFORMED_ENCODING)
            else -> parseOperationParameters(operation, fullUri.rawQuery)
        }
    }

    private fun parseWithEscapedPercent(rawUri: String): URI? {
        val queryIndex = rawUri.indexOf('?')
        val hasQueryPercent = queryIndex >= 0 && '%' in rawUri.substring(queryIndex + 1)
        return if (!hasQueryPercent) {
            null
        } else {
            val sanitized = rawUri.substring(0, queryIndex + 1) +
                rawUri.substring(queryIndex + 1).replace('%', 'x')
            runCatching { URI(sanitized) }.getOrNull()
        }
    }

    private fun hasSupportedShape(uri: URI): Boolean {
        val host = uri.host
        val validAuthority = !uri.isOpaque && !host.isNullOrEmpty() && uri.rawAuthority == host
        val validSchemeAndPath = uri.scheme.equals(AFIRMA_SCHEME, ignoreCase = true) &&
            (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") &&
            uri.rawFragment == null
        return validAuthority && validSchemeAndPath
    }

    private fun parseOperationParameters(operation: AfirmaOperation, encodedQuery: String?): Result = when {
        encodedQuery.isNullOrEmpty() ->
            validateParameters(operation, emptyMap())?.let(Result::Failure)
                ?: Result.Success(operation, emptyMap())
        encodedQuery.count { it == '&' } >= MAX_PARAMETERS ->
            Result.Failure(AfirmaParseErrorCode.TOO_MANY_PARAMETERS)
        else -> {
            val parameters = linkedMapOf<String, MutableList<AfirmaParameter>>()
            val parseError = encodedQuery.split('&').firstNotNullOfOrNull { parseSegment(it, parameters) }
            val error = parseError ?: validateParameters(operation, parameters)
            error?.let(Result::Failure) ?: Result.Success(operation, parameters)
        }
    }

    private fun parseSegment(
        segment: String,
        target: MutableMap<String, MutableList<AfirmaParameter>>,
    ): AfirmaParseErrorCode? {
        if (segment.isEmpty()) return AfirmaParseErrorCode.INVALID_PARAMETER
        val split = segment.indexOf('=')
        val rawName = if (split < 0) segment else segment.substring(0, split)
        val rawValue = if (split < 0) "" else segment.substring(split + 1)
        val decodedName = decodeComponent(rawName)
        val decodedValue = if (decodedName != null) decodeComponent(rawValue) else null
        val name = decodedName?.lowercase(Locale.ROOT)
        val error = validateSegment(name, decodedValue)
        if (error == null && name != null && decodedValue != null) {
            target.getOrPut(name) { mutableListOf() } += AfirmaParameter(rawValue, decodedValue)
        }
        return error
    }

    private fun validateSegment(name: String?, decodedValue: String?): AfirmaParseErrorCode? = when {
        name == null || decodedValue == null -> AfirmaParseErrorCode.MALFORMED_ENCODING
        !PARAMETER_NAME.matches(name) -> AfirmaParseErrorCode.INVALID_PARAMETER
        decodedValue.any { isDisallowedControlChar(name, it) } -> AfirmaParseErrorCode.INVALID_PARAMETER
        else -> null
    }

    private fun isDisallowedControlChar(name: String, ch: Char): Boolean =
        ch.isISOControl() && !(name in FOLDABLE_FIELDS && ch in "\r\n")

    /** URI data, not form data: a literal '+' remains '+'. Decode UTF-8 once, without replacement. */
    private fun decodeComponent(value: String): String? {
        if ('%' !in value && value.all { it.code < ASCII_LIMIT }) return value
        return runCatching {
            val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
            try {
                val decodedLength = unescapePercentBytes(bytes)
                if (decodedLength < 0) null else bytes.decodeToString(0, decodedLength, throwOnInvalidSequence = true)
            } finally {
                bytes.fill(0)
            }
        }.getOrNull()
    }

    private fun unescapePercentBytes(bytes: ByteArray): Int {
        var read = 0
        var write = 0
        while (read < bytes.size) {
            if (bytes[read] == '%'.code.toByte()) {
                val hasTwoHexBytes = read + PERCENT_SEQUENCE_LENGTH - 1 < bytes.size
                val high = if (hasTwoHexBytes) hexDigit(bytes[read + 1]) else -1
                val low = if (high >= 0) hexDigit(bytes[read + 2]) else -1
                if (low < 0) return -1
                bytes[write++] = (high * HEX_RADIX + low).toByte()
                read += PERCENT_SEQUENCE_LENGTH
            } else {
                bytes[write++] = bytes[read++]
            }
        }
        return write
    }

    private fun hexDigit(byte: Byte): Int = when (val code = byte.toInt()) {
        in '0'.code..'9'.code -> code - '0'.code
        in 'A'.code..'F'.code -> code - 'A'.code + HEX_LETTER_OFFSET
        in 'a'.code..'f'.code -> code - 'a'.code + HEX_LETTER_OFFSET
        else -> -1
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
}
