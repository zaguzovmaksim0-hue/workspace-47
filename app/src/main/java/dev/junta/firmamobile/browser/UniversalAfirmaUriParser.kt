package dev.junta.firmamobile.browser

import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaParameter
import dev.junta.firmamobile.afirma.AfirmaParseErrorCode
import dev.junta.firmamobile.afirma.AfirmaParseResult
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.AfirmaUriSyntax
import dev.junta.firmamobile.afirma.servlet.AfirmaEndpointPolicy
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.network.TrustedOrigin
import java.net.URI

// A portal page may use a separate public HTTPS AutoFirma storage/retrieval
// service. Syntax-level admission is deliberately generic, but remains
// fail-closed: AfirmaEndpointPolicy rejects non-HTTPS, malformed, local and
// non-public-shaped endpoints. The transport independently validates resolved
// DNS addresses, disables redirects/retries, and explicit consent displays the
// destination before any upload.
class UniversalAfirmaUriParser {
    fun parse(rawUri: String, origin: TrustedOrigin): AfirmaParseResult {
        if (rawUri.length > MAX_URI_CHARS) {
            return AfirmaParseResult.Failure(AfirmaParseErrorCode.URI_TOO_LARGE)
        }
        return when (val parsed = AfirmaUriSyntax.parse(rawUri, SUPPORTED_OPERATIONS)) {
            is AfirmaUriSyntax.Result.Failure -> AfirmaParseResult.Failure(parsed.code)
            is AfirmaUriSyntax.Result.Success -> validateCallbacks(parsed.parameters, origin)?.let {
                AfirmaParseResult.Failure(it)
            } ?: AfirmaParseResult.Success(
                AfirmaRequest(rawUri, origin, parsed.operation, parsed.parameters),
            )
        }
    }

    private fun validateCallbacks(
        parameters: Map<String, List<AfirmaParameter>>,
        origin: TrustedOrigin,
    ): AfirmaParseErrorCode? {
        val unsafeCallback = AfirmaUriSyntax.CALLBACK_PARAMETERS.any { name ->
            parameters[name].orEmpty().any { parameter ->
                val endpoint = runCatching { URI(parameter.decodedValue) }.getOrNull()
                when {
                    endpoint == null -> true
                    name == RETRIEVAL_CALLBACK_PARAMETER ->
                        !UniversalAfirmaRetrievalPolicy.accepts(endpoint, origin)
                    else -> !AfirmaEndpointPolicy.accepts(endpoint)
                }
            }
        }
        return if (unsafeCallback) AfirmaParseErrorCode.UNSAFE_CALLBACK_URL else null
    }

    private companion object {
        const val MAX_URI_CHARS = NativeAfirmaLimits.URI_CHARS
        const val RETRIEVAL_CALLBACK_PARAMETER = "rtservlet"
        val SUPPORTED_OPERATIONS = setOf(
            AfirmaOperation.SIGN,
            AfirmaOperation.SELECT_CERTIFICATE,
        )
    }
}
