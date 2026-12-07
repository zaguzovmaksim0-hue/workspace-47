package dev.junta.firmamobile.network

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException

enum class NetworkUrlError {
    MALFORMED,
    TOO_LONG,
    ORIGIN_NOT_ALLOWED,
    PATH_NOT_ALLOWED,
    URL_METADATA_NOT_ALLOWED,
}

@JvmInline
value class ValidatedNetworkUrl internal constructor(val uri: URI)

sealed interface NetworkUrlValidation {
    data class Allowed(val url: ValidatedNetworkUrl) : NetworkUrlValidation

    data class Blocked(val error: NetworkUrlError) : NetworkUrlValidation
}

class SafeNetworkUrlPolicy internal constructor(
    allowedEndpoints: Set<URI> = setOf(URI(JUNTA_TRIPHASE_ENDPOINT)),
) {
    private val allowedEndpoints: Map<String, URI>

    init {
        require(allowedEndpoints.isNotEmpty() && allowedEndpoints.size <= MAX_ENDPOINTS)
        this.allowedEndpoints = allowedEndpoints.map { endpoint ->
            require(endpoint.toString().length <= MAX_ENDPOINT_CHARS && !endpoint.hasMetadata())
            requireNotNull(EndpointAddress.canonical(endpoint)).also {
                require(it.toASCIIString().length <= MAX_ENDPOINT_CHARS)
            }
        }.associateBy(URI::toASCIIString)
        require(this.allowedEndpoints.size == allowedEndpoints.size)
    }

    fun validateEndpoint(rawUrl: String): NetworkUrlValidation {
        if (rawUrl.length > MAX_ENDPOINT_CHARS) {
            return NetworkUrlValidation.Blocked(NetworkUrlError.TOO_LONG)
        }
        val parsed = try {
            URI(rawUrl)
        } catch (_: URISyntaxException) {
            return NetworkUrlValidation.Blocked(NetworkUrlError.MALFORMED)
        }
        return validateRequest(parsed)
    }

    fun validateRequest(uri: URI): NetworkUrlValidation = when {
        uri.toString().length > MAX_ENDPOINT_CHARS -> NetworkUrlValidation.Blocked(NetworkUrlError.TOO_LONG)
        uri.hasMetadata() -> NetworkUrlValidation.Blocked(NetworkUrlError.URL_METADATA_NOT_ALLOWED)
        else -> {
            val canonical = EndpointAddress.canonical(uri)
            val registered = canonical?.let { allowedEndpoints[it.toASCIIString()] }
            when {
                canonical == null -> NetworkUrlValidation.Blocked(NetworkUrlError.ORIGIN_NOT_ALLOWED)
                registered == null -> NetworkUrlValidation.Blocked(NetworkUrlError.PATH_NOT_ALLOWED)
                else -> NetworkUrlValidation.Allowed(ValidatedNetworkUrl(registered))
            }
        }
    }

    private fun URI.hasMetadata(): Boolean = rawUserInfo != null || rawQuery != null || rawFragment != null

    companion object {
        const val JUNTA_TRIPHASE_ENDPOINT =
            "https://ws024.juntadeandalucia.es/afirma-validator-miniapplet-1_4/sign/TriPhaseSignatureService"
        private const val MAX_ENDPOINT_CHARS = 2_048
        private const val MAX_ENDPOINTS = 16
    }
}

/** Only an exact registered HTTPS endpoint is usable; IDN labels may differ solely in their wire encoding. */
private object EndpointAddress {
    fun canonical(uri: URI): URI? {
        val authority = uri.rawAuthority ?: return null
        val host = authority.removeSuffix(":443")
        val ascii = dnsHost(host)
        return if (uri.scheme == "https" && ascii != null && isUnambiguousPath(uri)) {
            URI("https://" + ascii + authority.removePrefix(host) + uri.rawPath)
        } else {
            null
        }
    }

    // IDN.toASCII alone also accepts lossy mappings, e.g. a different Unicode label mapped to an existing ASCII name.
    private fun dnsHost(host: String): String? {
        val labels = host.split('.')
        if (labels.size < 2 || labels.any(String::isEmpty) || host != host.lowercase()) return null
        return encodeLabels(labels)?.let { ascii ->
            ascii.joinToString(".").takeIf { hostName ->
                hostName.length <= MAX_HOST_CHARS && isDnsSuffix(ascii) &&
                    labels.zip(ascii).all { (source, wire) -> isExactLabel(source, wire) }
            }
        }
    }

    private fun encodeLabels(labels: List<String>): List<String>? = try {
        labels.map { IDN.toASCII(it, IDN.USE_STD3_ASCII_RULES) }
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun isExactLabel(source: String, wire: String): Boolean {
        val decoded = IDN.toUnicode(wire, IDN.USE_STD3_ASCII_RULES)
        return when {
            '.' in wire -> false
            wire.startsWith("xn--") ->
                decoded != wire && (source == wire || source == decoded) && roundTrips(decoded, wire)
            else -> source == wire
        }
    }

    private fun roundTrips(decoded: String, wire: String): Boolean =
        runCatching { IDN.toASCII(decoded, IDN.USE_STD3_ASCII_RULES) == wire }.getOrDefault(false)

    private fun isDnsSuffix(labels: List<String>): Boolean =
        labels.last() !in LOCAL_SUFFIXES && !NUMERIC_LABEL.matches(labels.last()) &&
            labels.takeLast(2) != listOf("home", "arpa")

    private fun isUnambiguousPath(uri: URI): Boolean {
        val rawPath = uri.rawPath.orEmpty()
        val path = uri.path.orEmpty()
        return rawPath.startsWith('/') && !ENCODED_SEPARATOR.containsMatchIn(rawPath) &&
            path.none { it.isISOControl() || it == '\\' } && path.split('/').none { it == "." || it == ".." }
    }

    private val LOCAL_SUFFIXES = setOf("localhost", "local")
    private val NUMERIC_LABEL = Regex("(?:[0-9]+|0x[0-9a-f]+)")
    private val ENCODED_SEPARATOR = Regex("(?i)%2f|%5c")
    private const val MAX_HOST_CHARS = 253
}
