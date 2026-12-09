package dev.junta.firmamobile.browser

import android.os.Handler
import android.os.Looper
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.SiteProfile
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class SiteClearResult {
    /** Historical name for a partial result. Neither all storage nor all cookies are confirmed. */
    WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
    FAILED,
}

internal enum class GlobalSiteClearResult { CONFIRMED, PARTIAL, FAILED, TIMED_OUT }

interface SiteWebStorage {
    /** True means a completion callback is pending or already ran. False means unsupported. */
    fun deleteBrowsingDataIfSupported(onComplete: () -> Unit): Boolean

    fun deleteOrigin(origin: String)

    fun deleteAllData()
}

class AndroidSiteWebStorage(
    private val webStorage: WebStorage = WebStorage.getInstance(),
) : SiteWebStorage {
    override fun deleteBrowsingDataIfSupported(onComplete: () -> Unit): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) return false
        WebStorageCompat.deleteBrowsingData(webStorage, Runnable { onComplete() })
        return true
    }

    override fun deleteOrigin(origin: String) {
        webStorage.deleteOrigin(origin)
    }

    override fun deleteAllData() {
        webStorage.deleteAllData()
    }
}

/** Schedule on the main thread; return a cancellation action. Callbacks are asynchronous. */
fun interface SiteClearTimeoutScheduler {
    fun schedule(onTimeout: () -> Unit): () -> Unit
}

private const val SITE_CLEAR_TIMEOUT_MS = 5_000L

private object MainSiteClearTimeoutScheduler : SiteClearTimeoutScheduler {
    override fun schedule(onTimeout: () -> Unit): () -> Unit {
        val handler = Handler(Looper.getMainLooper())
        val task = Runnable(onTimeout)
        check(handler.postDelayed(task, SITE_CLEAR_TIMEOUT_MS))
        return { handler.removeCallbacks(task) }
    }
}

/** Each operation has its own terminal gate; duplicates cannot repeat side effects or report success. */
private class SiteClearCompletion<T>(
    scheduler: SiteClearTimeoutScheduler,
    timeout: T,
    private val callback: (T) -> Unit,
) {
    private val completed = AtomicBoolean()
    private val cancelTimeout = scheduler.schedule { finish { timeout } }

    fun finish(outcome: () -> T) {
        if (completed.compareAndSet(false, true)) {
            cancelTimeout()
            callback(outcome())
        }
    }
}

class SiteDataCleaner(
    private val cookieStore: WebCookieStore = AndroidWebCookieStore(),
    private val webStorage: SiteWebStorage = AndroidSiteWebStorage(),
    private val timeoutScheduler: SiteClearTimeoutScheduler = MainSiteClearTimeoutScheduler,
) {
    internal val compatibility = CompatibilitySiteDataCleaner(cookieStore, webStorage) { profile, capabilities ->
        var result = SiteClearResult.FAILED
        clearProfileSession(profile, capabilities) { result = it }
        result
    }

    /** Exact-origin invariant: never widen consent to a registrable domain or port-independent cookies. */
    fun clearOrigin(
        currentUrl: URI,
        capabilities: WebViewProfileCapabilities,
    ): SiteClearResult = clearTarget(currentUrl, capabilities, expireSessionCookies = false)

    internal fun clearSessionOrigin(
        currentUrl: URI,
        capabilities: WebViewProfileCapabilities,
    ): SiteClearResult = clearTarget(currentUrl, capabilities, expireSessionCookies = true)

    private fun clearTarget(
        currentUrl: URI,
        capabilities: WebViewProfileCapabilities,
        expireSessionCookies: Boolean,
    ): SiteClearResult {
        val site = normalize(currentUrl, allowNonDefaultPort = !expireSessionCookies) ?: return SiteClearResult.FAILED
        return try {
            // deleteBrowsingDataForSite includes sibling origins. Legacy Web SQL is scoped but incomplete.
            webStorage.deleteOrigin(site.serializedOrigin)
            if (expireSessionCookies && capabilities.getCookieInfo) expireKnownSessionCookies(site)
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        } catch (_: Exception) {
            SiteClearResult.FAILED
        }
    }

    private fun expireKnownSessionCookies(site: NormalizedSite) {
        try {
            val url = site.url.toASCIIString()
            val cookies = cookieStore.getCookieInfo(url).orEmpty()
            val headers = cookies.mapNotNull { expirationHeader(it, site.origin.host) }
            if (headers.isNotEmpty()) {
                headers.forEach { cookieStore.setCookie(url, it) }
                cookieStore.flush()
            }
        } catch (_: Exception) {
            // Only best effort. Enumeration is for one URL; even a successful flush is still partial.
        }
    }

    fun clearProfileSession(
        profile: SiteProfile,
        capabilities: WebViewProfileCapabilities,
        clearAllSessionCookies: Boolean = false,
        callback: (SiteClearResult) -> Unit,
    ) {
        val targets = profileSessionTargets(profile)
        var result = SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        for (target in targets) {
            if (clearSessionOrigin(target, capabilities) == SiteClearResult.FAILED) {
                result = SiteClearResult.FAILED
            }
        }
        if (!clearAllSessionCookies) {
            callback(result)
            return
        }
        val completion = SiteClearCompletion(timeoutScheduler, SiteClearResult.FAILED, callback)
        try {
            cookieStore.removeSessionCookies { removed ->
                completion.finish {
                    if (flushRemovedCookies(cookieStore, removed)) result else SiteClearResult.FAILED
                }
            }
        } catch (_: Exception) {
            completion.finish { SiteClearResult.FAILED }
        }
    }

    /** Existing UI accepts a Boolean: only a provider-confirmed complete clear is true. */
    fun clearAllConfirmed(callback: (Boolean) -> Unit) {
        clearAllWithResult { callback(it == GlobalSiteClearResult.CONFIRMED) }
    }

    internal fun clearAllWithResult(callback: (GlobalSiteClearResult) -> Unit) {
        GlobalBrowsingDataCleaner(webStorage, cookieStore, timeoutScheduler).clear(callback)
    }

    internal fun profileSessionTargets(profile: SiteProfile): Set<URI> = buildSet {
        fun addOrigin(origin: ExactOrigin) {
            add(URI(origin.serialized + "/"))
        }
        fun addUri(uri: URI) {
            val host = uri.host ?: return
            runCatching { ExactOrigin.parse("https://$host") }.getOrNull()?.let(::addOrigin)
        }

        addUri(profile.startUrl)
        profile.initiatorOrigins.forEach(::addOrigin)
        profile.redirectOrigins.forEach(::addOrigin)
        profile.trustedBrowseOrigins.forEach(::addOrigin)
        profile.endpoints.values.forEach { addUri(it.url) }
        profile.clientAuthPolicy?.let { policy ->
            policy.requestOrigins.forEach(::addOrigin)
            policy.sourceUrls.forEach(::addUri)
            policy.sourceBase64UrlConstraints.values.forEach { addOrigin(it.origin) }
            policy.requestContinuationUrlConstraints.forEach { addOrigin(it.origin) }
            policy.returnUrlConstraints.forEach { addOrigin(it.origin) }
        }
    }

    private fun normalize(uri: URI, allowNonDefaultPort: Boolean): NormalizedSite? = runCatching {
        require(!uri.isOpaque && uri.scheme == HTTPS && uri.userInfo == null)
        val host = requireNotNull(uri.host)
        val effectivePort = if (uri.port == -1) HTTPS_PORT else uri.port
        require(effectivePort in MIN_PORT..MAX_PORT)
        require(allowNonDefaultPort || effectivePort == HTTPS_PORT)
        require(uri.rawAuthority == if (uri.port == -1) host else "$host:${uri.port}")
        require(uri.rawPath.isNullOrEmpty() || uri.rawPath.startsWith('/'))
        val origin = ExactOrigin.parse("https://$host")
        // ExactOrigin remains a default-port trust model; storage is keyed by the actual port.
        val serializedOrigin = if (effectivePort == HTTPS_PORT) {
            origin.serialized
        } else {
            "${origin.serialized}:$effectivePort"
        }
        val path = uri.rawPath?.takeIf(String::isNotEmpty) ?: "/"
        require(path.length <= MAX_PATH_CHARS && !path.any(Char::isISOControl))
        NormalizedSite(origin, serializedOrigin, URI(serializedOrigin + path))
    }.getOrNull()

    private fun expirationHeader(raw: String, requestHost: String): String? {
        if (raw.isEmpty() || raw.length > MAX_COOKIE_INFO_CHARS || raw.any(Char::isISOControl)) return null
        val parts = raw.split(';')
        val first = parts.first().trim()
        val separator = first.indexOf('=')
        if (separator <= 0) return null
        val name = first.substring(0, separator).trim()
        if (!COOKIE_NAME.matches(name)) return null

        var domain: String? = null
        var path = "/"
        var secure = false
        for (part in parts.drop(1)) {
            val attribute = part.trim()
            if (attribute.isEmpty()) continue
            val equals = attribute.indexOf('=')
            val key = (if (equals >= 0) attribute.substring(0, equals) else attribute)
                .trim()
                .lowercase(Locale.ROOT)
            val value = if (equals >= 0) attribute.substring(equals + 1).trim() else null
            when (key) {
                "domain" -> {
                    val candidate = value?.trimStart('.')?.lowercase(Locale.ROOT) ?: return null
                    if (candidate.isEmpty() || candidate.endsWith('.') || requestHost != candidate) {
                        return null
                    }
                    domain = candidate
                }
                "path" -> {
                    val candidate = value ?: return null
                    if (!candidate.startsWith('/') || candidate.length > MAX_PATH_CHARS ||
                        candidate.any(Char::isISOControl)
                    ) {
                        return null
                    }
                    path = candidate
                }
                "secure" -> if (value == null) secure = true else return null
            }
        }

        return buildString {
            append(name)
            append("=; Max-Age=0; Expires=")
            append(EXPIRED_AT)
            append("; Path=")
            append(path)
            domain?.let {
                append("; Domain=")
                append(it)
            }
            if (secure) append("; Secure")
        }
    }

    private data class NormalizedSite(
        val origin: ExactOrigin,
        val serializedOrigin: String,
        val url: URI,
    )

    private companion object {
        const val HTTPS = "https"
        const val HTTPS_PORT = 443
        const val MIN_PORT = 1
        const val MAX_PORT = 65535
        const val MAX_COOKIE_INFO_CHARS = 8192
        const val MAX_PATH_CHARS = 2048
        const val EXPIRED_AT = "Thu, 01 Jan 1970 00:00:00 GMT"
        val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,256}")
    }
}

/** A dispatched legacy request is never proof of erasure. Finish once, from the initiating operation. */
private class GlobalBrowsingDataCleaner(
    private val storage: SiteWebStorage,
    private val cookies: WebCookieStore,
    private val scheduler: SiteClearTimeoutScheduler,
) {
    fun clear(callback: (GlobalSiteClearResult) -> Unit) {
        val completion = SiteClearCompletion(scheduler, GlobalSiteClearResult.TIMED_OUT, callback)
        try {
            val started = storage.deleteBrowsingDataIfSupported {
                completion.finish { GlobalSiteClearResult.CONFIRMED }
            }
            if (!started) clearLegacy(completion)
        } catch (_: Exception) {
            completion.finish { GlobalSiteClearResult.FAILED }
        }
    }

    private fun clearLegacy(completion: SiteClearCompletion<GlobalSiteClearResult>) {
        val requested = try {
            storage.deleteAllData()
            true
        } catch (_: Exception) {
            false
        }
        cookies.removeAllCookies { removed ->
            completion.finish {
                val cookiesFinished = flushRemovedCookies(cookies, removed)
                if (requested && cookiesFinished) GlobalSiteClearResult.PARTIAL else GlobalSiteClearResult.FAILED
            }
        }
    }
}

private fun flushRemovedCookies(cookies: WebCookieStore, removed: Boolean): Boolean = try {
    if (removed) cookies.flush()
    true
} catch (_: Exception) {
    false
}


/** Cookie-compatibility cleanup runs under the session generation's exclusion lease. */
internal class CompatibilitySiteDataCleaner(
    private val cookieStore: WebCookieStore,
    private val webStorage: SiteWebStorage,
    private val clearProfile: (SiteProfile, WebViewProfileCapabilities) -> SiteClearResult,
) {
    /** The transaction watchdog can report failure without releasing its exclusion lease. */
    internal fun clearProfileSessionInTransaction(
        profile: SiteProfile,
        capabilities: WebViewProfileCapabilities,
        callback: (SiteClearResult) -> Unit,
    ) {
        val result = clearProfile(profile, capabilities)
        val completed = AtomicBoolean()
        try {
            cookieStore.removeSessionCookies {
                if (completed.compareAndSet(false, true)) {
                    val durable = runCatching { cookieStore.flush() }.isSuccess
                    callback(if (durable) result else SiteClearResult.FAILED)
                }
            }
        } catch (_: Exception) {
            if (completed.compareAndSet(false, true)) callback(SiteClearResult.FAILED)
        }
    }

    /** Explicit compatibility consent covers the whole shared cookie jar, not WebStorage. */
    internal fun clearCompatibilityCookies(callback: (Boolean) -> Unit) {
        // The owning cookie transaction reports its watchdog timeout without
        // releasing the generation: the platform may still mutate the jar.
        val completed = AtomicBoolean()
        try {
            cookieStore.removeAllCookies {
                if (completed.compareAndSet(false, true)) callback(verifyEmptyCookieJar(cookieStore))
            }
        } catch (_: Exception) {
            if (completed.compareAndSet(false, true)) callback(false)
        }
    }

    /** Called under the compatibility generation after its verified cookie purge.
     * Its watchdog reports a timeout while retaining network exclusion until the real callback.
     */
    internal fun clearAfterCompatibilityPurge(callback: (Boolean) -> Unit) {
        val completed = AtomicBoolean()
        val finish: (Boolean) -> Unit = { success ->
            if (completed.compareAndSet(false, true)) callback(success)
        }
        try {
            if (!webStorage.deleteBrowsingDataIfSupported { finish(true) }) {
                webStorage.deleteAllData()
                // Legacy storage deletion cannot confirm the whole browsing-data scope.
                finish(false)
            }
        } catch (_: Exception) {
            finish(false)
        }
    }
}

private fun verifyEmptyCookieJar(cookieStore: WebCookieStore): Boolean = runCatching {
    cookieStore.flush()
    cookieStore.hasCookies() == false
}.getOrDefault(false)
