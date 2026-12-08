package dev.junta.firmamobile.browser

import android.content.Intent
import android.net.Uri
import dev.junta.firmamobile.afirma.AfirmaParseResult
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.AfirmaUriParser
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.util.Locale

enum class NavigationBlockReason {
    INVALID_URL,
    UNTRUSTED_AFIRMA_ORIGIN,
    UNSUPPORTED_AFIRMA_FRAME,
    UNTRUSTED_EXTERNAL_NAVIGATION,
    INVALID_AFIRMA_URI,
    PLAY_STORE_FALLBACK,
    UNSUPPORTED_SCHEME,
    UNSUPPORTED_EXTERNAL_INTENT,
    CROSS_PROFILE_NAVIGATION,
    INSECURE_HTTP,
}

sealed interface NavigationDecision {
    data object AllowInWebView : NavigationDecision

    data class OpenExternal(val uri: Uri) : NavigationDecision

    data class OpenOfficialAutoFirma(val uri: Uri) : NavigationDecision

    data class UpgradeToHttps(val uri: Uri) : NavigationDecision

    data class HandleAfirma(val request: AfirmaRequest) : NavigationDecision

    data class Block(val reason: NavigationBlockReason) : NavigationDecision
}

class JuntaNavigationPolicy(
    private val selectedProfileId: ProfileId?,
    private val registry: SiteProfileRegistry = BuiltInSiteProfiles.runtimeRegistry,
    private val afirmaUriParser: AfirmaUriParser = AfirmaUriParser(),
    private val universalAfirmaUriParser: UniversalAfirmaUriParser = UniversalAfirmaUriParser(),
) {
    init {
        require(selectedProfileId == null || registry.profile(selectedProfileId) != null) {
            "Selected navigation profile is not active: ${selectedProfileId?.value}"
        }
    }

    /** Only the modern main-frame user-gesture path may request external consent. */
    internal fun externalAppForConsent(targetUrl: String, currentPageUrl: String): ExternalAppLink? =
        if (PublicBrowserAddress.parse(currentPageUrl) != null) ExternalAppLink.parse(targetUrl) else null

    fun decide(targetUrl: String, currentPageUrl: String?): NavigationDecision {
        if (targetUrl.length > AfirmaUriParser.MAX_URI_CHARS) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_URL)
        }
        val target = try {
            Uri.parse(targetUrl)
        } catch (_: Exception) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_URL)
        }
        return when (target.scheme?.lowercase(Locale.ROOT)) {
            "https" -> decideHttpsUrl(target, targetUrl)
            "http" -> decideHttpUrl(target, targetUrl, currentPageUrl)
            "afirma" -> if (selectedProfileId == SEGURIDAD_SOCIAL_AUTOFIRMA_PROFILE_ID) {
                decideOfficialAutoFirmaUri(targetUrl, currentPageUrl)
            } else {
                decideAfirma(targetUrl, currentPageUrl)
            }
            "intent" -> if (selectedProfileId == SEGURIDAD_SOCIAL_AUTOFIRMA_PROFILE_ID) {
                decideOfficialAutoFirmaIntent(targetUrl, currentPageUrl)
            } else {
                decideIntent(targetUrl, currentPageUrl)
            }
            "market" -> if (isAutoFirmaPlayStoreUrl(target)) {
                NavigationDecision.Block(NavigationBlockReason.PLAY_STORE_FALLBACK)
            } else {
                NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_SCHEME)
            }
            else -> NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_SCHEME)
        }
    }

    private fun decideHttpUrl(target: Uri, rawUrl: String, currentPageUrl: String?): NavigationDecision =
        if (selectedProfileId == null) {
            PublicBrowserAddress.upgradeHttp(rawUrl)?.let { upgraded ->
                NavigationDecision.UpgradeToHttps(Uri.parse(upgraded.toString()))
            } ?: NavigationDecision.Block(NavigationBlockReason.INSECURE_HTTP)
        } else {
            decideLegacyHttpUpgrade(target, currentPageUrl)
        }

    private fun decideHttpsUrl(target: Uri, rawUrl: String): NavigationDecision {
        if (isAutoFirmaPlayStoreUrl(target)) {
            return NavigationDecision.Block(NavigationBlockReason.PLAY_STORE_FALLBACK)
        }
        // Browser permissions and key permissions are independent. All admitted
        // public HTTPS pages can load, including IdP redirects and POST targets;
        // BrowserUrlPolicy and the native bridge still withhold signing trust.
        val resolution = BrowserUrlPolicy(registry, selectedProfileId).resolve(rawUrl)
        return if (resolution.uri != null) {
            NavigationDecision.AllowInWebView
        } else {
            NavigationDecision.Block(NavigationBlockReason.INVALID_URL)
        }
    }

    private fun decideLegacyHttpUpgrade(
        target: Uri,
        currentPageUrl: String?,
    ): NavigationDecision {
        val blocked = NavigationDecision.Block(NavigationBlockReason.INSECURE_HTTP)
        val selectedProfileId = selectedProfileId ?: return blocked
        if (selectedProfileId != OFVIRTUAL_PROFILE_ID || target.isOpaque ||
            target.encodedUserInfo != null || target.port !in setOf(-1, 80) ||
            !target.host.equals(OFVIRTUAL_HOST, ignoreCase = true) ||
            !isExactOfvirtualPath(target)
        ) {
            return blocked
        }
        val current = currentPageUrl?.let { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()
        } ?: return blocked
        if (current.isOpaque || !current.scheme.equals("https", ignoreCase = true) ||
            current.encodedUserInfo != null || current.port !in setOf(-1, 443) ||
            !current.host.equals(OFVIRTUAL_HOST, ignoreCase = true) ||
            !isExactOfvirtualPath(current)
        ) {
            return blocked
        }
        val upgraded = target.buildUpon()
            .scheme("https")
            .encodedAuthority(OFVIRTUAL_HOST)
            .build()
        return if (JuntaOriginPolicy.isAllowed(upgraded, selectedProfileId)) {
            NavigationDecision.UpgradeToHttps(upgraded)
        } else {
            blocked
        }
    }

    private fun isExactOfvirtualPath(uri: Uri): Boolean {
        val encodedPath = uri.encodedPath ?: return false
        val decodedPath = uri.path ?: return false
        if (!encodedPath.startsWith(OFVIRTUAL_PATH_PREFIX) ||
            !decodedPath.startsWith(OFVIRTUAL_PATH_PREFIX) ||
            encodedPath.contains('\\') || decodedPath.contains('\\') ||
            encodedPath.contains("%2f", ignoreCase = true) ||
            encodedPath.contains("%5c", ignoreCase = true)
        ) {
            return false
        }
        return decodedPath.split('/').none { segment -> segment == "." || segment == ".." }
    }

    private fun decideAfirma(rawUrl: String, currentPageUrl: String?): NavigationDecision {
        if (selectedProfileId == null) {
            return decideUniversalAfirma(rawUrl, currentPageUrl)
        }
        val origin = currentPageUrl?.let { current ->
            try {
                JuntaOriginPolicy.signingOriginFor(Uri.parse(current), selectedProfileId)
            } catch (_: Exception) {
                null
            }
        } ?: return NavigationDecision.Block(
            NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN,
        )
        return when (val result = afirmaUriParser.parse(rawUrl, origin)) {
            is AfirmaParseResult.Success -> NavigationDecision.HandleAfirma(result.request)
            is AfirmaParseResult.Failure -> NavigationDecision.Block(
                NavigationBlockReason.INVALID_AFIRMA_URI,
            )
        }
    }

    private fun decideOfficialAutoFirmaIntent(
        rawUrl: String,
        currentPageUrl: String?,
    ): NavigationDecision {
        if (!isSeguridadSocialAutoFirmaSource(currentPageUrl)) {
            return NavigationDecision.Block(NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN)
        }
        val intent = try {
            Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_URL)
        }
        if (!intent.`package`.equals(AUTOFIRMA_PACKAGE, ignoreCase = false) ||
            intent.component != null || intent.selector != null ||
            intent.getStringExtra(BROWSER_FALLBACK_URL) != null
        ) {
            return NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_EXTERNAL_INTENT)
        }
        val data = intent.dataString
            ?: return NavigationDecision.Block(NavigationBlockReason.INVALID_AFIRMA_URI)
        return decideOfficialAutoFirmaUri(data, currentPageUrl)
    }

    private fun decideOfficialAutoFirmaUri(
        rawUrl: String,
        currentPageUrl: String?,
    ): NavigationDecision {
        if (!isSeguridadSocialAutoFirmaSource(currentPageUrl)) {
            return NavigationDecision.Block(NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN)
        }
        if (rawUrl.length > AfirmaUriParser.MAX_URI_CHARS) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_AFIRMA_URI)
        }
        val uri = try {
            Uri.parse(rawUrl)
        } catch (_: Exception) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_AFIRMA_URI)
        }
        if (!uri.scheme.equals("afirma", ignoreCase = true) ||
            !uri.host.equals("sign", ignoreCase = true) ||
            uri.isOpaque || uri.encodedUserInfo != null || uri.port != -1 || uri.fragment != null ||
            uri.encodedQuery.isNullOrBlank() ||
            !hasSafeOfficialAutoFirmaQuery(uri.encodedQuery.orEmpty())
        ) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_AFIRMA_URI)
        }
        return NavigationDecision.OpenOfficialAutoFirma(uri)
    }

    private fun hasSafeOfficialAutoFirmaQuery(encodedQuery: String): Boolean {
        val segments = encodedQuery.split('&')
        if (segments.isEmpty() || segments.size > 64) return false
        val values = linkedMapOf<String, MutableList<String>>()
        for (segment in segments) {
            if (segment.isEmpty()) return false
            val separator = segment.indexOf('=')
            val encodedName = if (separator == -1) segment else segment.substring(0, separator)
            val encodedValue = if (separator == -1) "" else segment.substring(separator + 1)
            if (!hasValidPercentEncoding(encodedName) || !hasValidPercentEncoding(encodedValue)) return false
            val name = runCatching { Uri.decode(encodedName).lowercase(Locale.ROOT) }.getOrNull() ?: return false
            if (!AFIRMA_PARAMETER_NAME.matches(name) || name !in AFIRMA_ALLOWED_PARAMETERS) return false
            val value = runCatching { Uri.decode(encodedValue) }.getOrNull() ?: return false
            values.getOrPut(name) { mutableListOf() } += value
        }
        AFIRMA_SINGLE_VALUE_PARAMETERS.forEach { name ->
            if (values[name].orEmpty().size > 1) return false
        }
        val algorithm = values["algorithm"]?.singleOrNull()
        val format = values["format"]?.singleOrNull()
        if (algorithm.isNullOrBlank() || format.isNullOrBlank()) return false
        val hasInlineData = !values["dat"]?.singleOrNull().isNullOrBlank()
        val hasServerData = !values["fileid"]?.singleOrNull().isNullOrBlank()
        if (hasInlineData == hasServerData) return false
        AFIRMA_HTTPS_URL_PARAMETERS.forEach { name ->
            values[name]?.singleOrNull()?.let { value ->
                if (!isStrictExternalHttpsUrl(value)) return false
            }
        }
        return true
    }

    private fun isStrictExternalHttpsUrl(rawUrl: String): Boolean {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return false
        return !uri.isOpaque &&
            uri.scheme.equals("https", ignoreCase = true) &&
            uri.encodedUserInfo == null &&
            !uri.host.isNullOrBlank() &&
            uri.port in setOf(-1, 443) &&
            uri.fragment == null
    }

    private fun hasValidPercentEncoding(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            if (value[index] == '%') {
                if (index + 2 >= value.length ||
                    value[index + 1].digitToIntOrNull(16) == null ||
                    value[index + 2].digitToIntOrNull(16) == null
                ) return false
                index += 3
            } else {
                index++
            }
        }
        return true
    }

    private fun isSeguridadSocialAutoFirmaSource(rawUrl: String?): Boolean {
        val uri = rawUrl?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return false
        val encodedPath = uri.encodedPath.orEmpty()
        if (uri.isOpaque || !uri.scheme.equals("https", ignoreCase = true) ||
            uri.encodedUserInfo != null || uri.port !in setOf(-1, 443) ||
            !uri.host.equals(SEGURIDAD_SOCIAL_HOST, ignoreCase = true) ||
            !encodedPath.startsWith(SEGURIDAD_SOCIAL_MYPORTAL_PATH) ||
            encodedPath.contains('\\') ||
            encodedPath.contains("%2f", ignoreCase = true) ||
            encodedPath.contains("%5c", ignoreCase = true) ||
            uri.queryParameterNames != SEGURIDAD_SOCIAL_QUERY_NAMES
        ) return false
        return exactSingleQueryValue(uri, "A") == "" &&
            exactSingleQueryValue(uri, "N3") == "" &&
            exactSingleQueryValue(uri, "idApp") == SEGURIDAD_SOCIAL_ID_APP &&
            exactSingleQueryValue(uri, "idContenido") == SEGURIDAD_SOCIAL_ID_CONTENIDO &&
            exactSingleQueryValue(uri, "idPagina") == SEGURIDAD_SOCIAL_ID_PAGINA
    }

    private fun exactSingleQueryValue(uri: Uri, name: String): String? = try {
        uri.getQueryParameters(name).singleOrNull()
    } catch (_: Exception) {
        null
    }

    private fun decideIntent(rawUrl: String, currentPageUrl: String?): NavigationDecision {
        if (selectedProfileId == null) {
            val extracted = NativeAfirmaNavigation.extract(rawUrl) ?: return NavigationDecision.Block(
                NavigationBlockReason.UNSUPPORTED_EXTERNAL_INTENT,
            )
            return decideUniversalAfirma(extracted, currentPageUrl)
        }
        val trustedOrigin = currentPageUrl?.let { current ->
            try {
                JuntaOriginPolicy.signingOriginFor(Uri.parse(current), selectedProfileId)
            } catch (_: Exception) {
                null
            }
        } ?: return NavigationDecision.Block(
            NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN,
        )
        val intent = try {
            Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) {
            return NavigationDecision.Block(NavigationBlockReason.INVALID_URL)
        }
        val fallback = intent.getStringExtra(BROWSER_FALLBACK_URL)
        val candidates = listOfNotNull(intent.dataString, fallback)
        candidates.firstOrNull { candidate ->
            candidate.startsWith("afirma:", ignoreCase = true)
        }?.let { afirmaUrl ->
            return when (val result = afirmaUriParser.parse(afirmaUrl, trustedOrigin)) {
                is AfirmaParseResult.Success -> NavigationDecision.HandleAfirma(result.request)
                is AfirmaParseResult.Failure -> NavigationDecision.Block(
                    NavigationBlockReason.INVALID_AFIRMA_URI,
                )
            }
        }

        if (intent.`package`.equals(AUTOFIRMA_PACKAGE, ignoreCase = true) ||
            candidates.any { candidate ->
                val candidateUri = try {
                    Uri.parse(candidate)
                } catch (_: Exception) {
                    null
                }
                candidateUri != null && isAutoFirmaPlayStoreUrl(candidateUri)
            }
        ) {
            return NavigationDecision.Block(NavigationBlockReason.PLAY_STORE_FALLBACK)
        }

        fallback?.let { fallbackUrl ->
            val fallbackUri = try {
                Uri.parse(fallbackUrl)
            } catch (_: Exception) {
                null
            }
            if (fallbackUri != null && isSafeExternalHttpsUrl(fallbackUri)) {
                return NavigationDecision.Block(NavigationBlockReason.UNTRUSTED_EXTERNAL_NAVIGATION)
            }
        }
        return NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_EXTERNAL_INTENT)
    }

    private fun decideUniversalAfirma(rawUrl: String, currentPageUrl: String?): NavigationDecision {
        val origin = publicHttpsOrigin(currentPageUrl) ?: return NavigationDecision.Block(
            NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN,
        )
        // Universal signing is accepted only by the main-frame GET native
        // bridge. Never fall back to the profile-based signing authority.
        return when (universalAfirmaUriParser.parse(rawUrl, origin)) {
            is dev.junta.firmamobile.afirma.AfirmaParseResult.Success ->
                NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_SCHEME)
            is dev.junta.firmamobile.afirma.AfirmaParseResult.Failure ->
                NavigationDecision.Block(NavigationBlockReason.INVALID_AFIRMA_URI)
        }
    }

    private fun publicHttpsOrigin(rawUrl: String?): TrustedOrigin? {
        // The source page must be a publicly resolvable HTTPS origin. This is
        // separate from destination endpoint validation: a public page cannot
        // authorize a private signer endpoint, and a public endpoint cannot
        // make a loopback/intranet source page trusted.
        val uri = rawUrl?.let(PublicBrowserAddress::parseNavigation)
        return uri?.let {
            val port = if (it.port == -1) DEFAULT_HTTPS_PORT else it.port
            TrustedOrigin("https", it.host.lowercase(Locale.ROOT), port)
        }
    }

    private fun isSafeExternalHttpsUrl(uri: Uri): Boolean =
        !uri.isOpaque &&
            uri.encodedUserInfo == null &&
            !uri.host.isNullOrBlank() &&
            uri.scheme.equals("https", ignoreCase = true) &&
            uri.port in setOf(-1, 443)

    companion object {
        // Match structured store destinations, never arbitrary mentions of AutoFirma.
        internal fun isAutoFirmaPlayStoreUrl(uri: Uri, explicitStorePackage: Boolean = false): Boolean {
            val query = storeQueryPairs(uri.encodedQuery)
            val store = explicitStorePackage || isStoreLocation(uri)
            return query.any { (name, value) ->
                (store && (isStoreTarget(name, value) || isNestedStoreQuery(value))) || isNestedStoreUrl(value)
            }
        }

        private fun isNestedStoreQuery(value: String): Boolean {
            // A full URL is not a bare query: its package belongs to its own host.
            if (value.substringBefore('=').any { it in ":/?#" }) return false
            return storeQueryPairs(value).any { (name, target) -> isStoreTarget(name, target) }
        }

        private fun isNestedStoreUrl(value: String): Boolean {
            val nested = Uri.parse(value)
            return isStoreLocation(nested) &&
                storeQueryPairs(nested.encodedQuery).any { (name, target) -> isStoreTarget(name, target) }
        }

        private fun isStoreLocation(uri: Uri): Boolean {
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            return scheme == "market" || (scheme in setOf("https", "http") &&
                host in setOf("play.google.com", "market.android.com"))
        }

        private fun isStoreTarget(name: String, value: String): Boolean =
            when (name.lowercase(Locale.ROOT)) {
                "id", "package" -> value.equals(AUTOFIRMA_PACKAGE, ignoreCase = true)
                "q" -> value.equals("autofirma", ignoreCase = true) ||
                    value.equals(AUTOFIRMA_PACKAGE, ignoreCase = true)
                else -> false
            }

        // Decode each parameter once at its own query boundary; no recursive unescaping.
        private fun storeQueryPairs(query: String?): List<Pair<String, String>> =
            query.orEmpty().split('&').mapNotNull { parameter ->
                val separator = parameter.indexOf('=')
                if (separator <= 0) null else
                    Uri.decode(parameter.substring(0, separator)) to Uri.decode(parameter.substring(separator + 1))
            }

        private const val DEFAULT_HTTPS_PORT = 443
        internal const val AUTOFIRMA_PACKAGE = "es.gob.afirma"
        private val SEGURIDAD_SOCIAL_AUTOFIRMA_PROFILE_ID = ProfileId("seguridad-social-sede-autofirma")
        private const val SEGURIDAD_SOCIAL_HOST = "sede.seg-social.gob.es"
        private const val SEGURIDAD_SOCIAL_MYPORTAL_PATH = "/wps/myportal/sede/"
        private const val SEGURIDAD_SOCIAL_ID_APP = "826"
        private const val SEGURIDAD_SOCIAL_ID_CONTENIDO = "a061f401-c3ed-426e-9428-82bd9198c223"
        private const val SEGURIDAD_SOCIAL_ID_PAGINA = "com.ss.sede.RegistroElectronicoDeApoderamiento"
        private val SEGURIDAD_SOCIAL_QUERY_NAMES = setOf("A", "N3", "idApp", "idContenido", "idPagina")
        private val AFIRMA_PARAMETER_NAME = Regex("[a-z][a-z0-9_-]{0,63}")
        private val AFIRMA_ALLOWED_PARAMETERS = setOf(
            "op", "algorithm", "format", "dat", "fileid", "id", "key", "properties",
            "stservlet", "rtservlet", "serverurl", "ver", "sticky", "resetsticky", "filename",
            "cop", "deskey", "cipherkey",
        )
        private val AFIRMA_SINGLE_VALUE_PARAMETERS = AFIRMA_ALLOWED_PARAMETERS
        private val AFIRMA_HTTPS_URL_PARAMETERS = setOf("stservlet", "rtservlet", "serverurl")
        private const val BROWSER_FALLBACK_URL = "browser_fallback_url"
        private const val OFVIRTUAL_HOST = "ws072.juntadeandalucia.es"
        private const val OFVIRTUAL_PATH_PREFIX = "/ofvirtual/"
        private val OFVIRTUAL_PROFILE_ID = ProfileId("junta-ofvirtual")
    }
}
