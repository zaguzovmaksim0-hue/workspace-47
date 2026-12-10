package dev.junta.firmamobile.afirma

import dev.junta.firmamobile.network.TrustedOrigin
import java.util.Collections
import java.util.Locale
import java.util.Objects

enum class AfirmaOperation(val wireName: String) {
    SIGN("sign"),
    SELECT_CERTIFICATE("selectcert"),
    WEBSOCKET("websocket"),
}

data class AfirmaParameter(
    val encodedValue: String,
    val decodedValue: String,
)

class AfirmaRequest(
    val rawUri: String,
    val origin: TrustedOrigin,
    val operation: AfirmaOperation,
    parameters: Map<String, List<AfirmaParameter>>,
) {
    val parameters: Map<String, List<AfirmaParameter>> = freezeParameters(parameters)

    fun singleValue(name: String): String? = parameters[
        name.lowercase(Locale.ROOT),
    ]?.singleOrNull()?.decodedValue

    override fun equals(other: Any?): Boolean = other is AfirmaRequest &&
        rawUri == other.rawUri &&
        origin == other.origin &&
        operation == other.operation &&
        parameters == other.parameters

    override fun hashCode(): Int = Objects.hash(rawUri, origin, operation, parameters)

    override fun toString(): String =
        "AfirmaRequest(rawUri=$rawUri, origin=$origin, operation=$operation, parameters=$parameters)"
}

private fun freezeParameters(
    parameters: Map<String, List<AfirmaParameter>>,
): Map<String, List<AfirmaParameter>> {
    if (parameters.isEmpty()) return emptyMap()
    val copy = LinkedHashMap<String, List<AfirmaParameter>>(parameters.size)
    parameters.forEach { (key, values) ->
        copy[key] = if (values.isEmpty()) {
            emptyList()
        } else {
            Collections.unmodifiableList(ArrayList(values))
        }
    }
    return Collections.unmodifiableMap(copy)
}

enum class AfirmaParseErrorCode {
    UNTRUSTED_ORIGIN,
    URI_TOO_LARGE,
    INVALID_URI,
    MALFORMED_ENCODING,
    TOO_MANY_PARAMETERS,
    INVALID_PARAMETER,
    UNSUPPORTED_OPERATION,
    DUPLICATE_CRITICAL_PARAMETER,
    MISSING_REQUIRED_PARAMETER,
    UNSAFE_CALLBACK_URL,
}

sealed interface AfirmaParseResult {
    data class Success(val request: AfirmaRequest) : AfirmaParseResult

    data class Failure(val code: AfirmaParseErrorCode) : AfirmaParseResult
}
