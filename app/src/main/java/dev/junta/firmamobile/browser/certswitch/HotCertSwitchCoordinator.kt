package dev.junta.firmamobile.browser.certswitch

import dev.junta.firmamobile.browser.AndroidClientCertPreferenceClearer
import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Outcome of a 1-tap hot certificate switch request on the active domain.
 */
enum class HotCertSwitchResult {
    /** Cached client cert preference and scoped host data cleared; caller may reload the page. */
    READY_FOR_RELOAD,

    /** Active URL is missing, malformed, or not a valid HTTPS URL. */
    INVALID_URL,

    /** Another hot certificate switch is already in flight (single-flight guard). */
    BUSY,

    /** Either client cert clearing or scoped host data clearing failed; coordinator is ready to retry. */
    FAILED,
}

/**
 * Structured event emitted for every hot certificate switch attempt.
 */
data class HotCertSwitchEvent(
    val result: HotCertSwitchResult,
    val host: String? = null,
    val targetUrl: String? = null,
    val siteClearResult: SiteClearResult? = null,
    val cause: Throwable? = null,
)

/**
 * Narrow abstraction for clearing scoped cookies and site data for a single HTTPS origin/host.
 */
fun interface HostSiteDataCleaner {
    fun clearHostData(url: URI): SiteClearResult
}

/**
 * Default adapter delegating scoped host cleanup to the existing [SiteDataCleaner].
 */
class SiteDataCleanerHostAdapter(
    private val siteDataCleaner: SiteDataCleaner,
    private val capabilitiesProvider: () -> WebViewProfileCapabilities,
) : HostSiteDataCleaner {
    override fun clearHostData(url: URI): SiteClearResult =
        siteDataCleaner.clearSessionOrigin(url, capabilitiesProvider())
}

/**
 * Coordinates a 1-tap hot certificate reset & switch on the active HTTPS domain
 * without restarting the application:
 *
 * 1. Clears cached WebView client certificate preferences via [certPreferenceClearer].
 * 2. Clears scoped cookies and site data for the active host via [hostSiteDataCleaner].
 * 3. Emits a structured [HotCertSwitchEvent] with [HotCertSwitchResult.READY_FOR_RELOAD].
 *
 * Enforces single-flight execution so rapid double-taps immediately emit [HotCertSwitchResult.BUSY]
 * without racing or duplicating cleanup calls.
 */
class HotCertSwitchCoordinator(
    private val certPreferenceClearer: ClientCertPreferenceClearer = AndroidClientCertPreferenceClearer,
    private val hostSiteDataCleaner: HostSiteDataCleaner,
) {
    constructor(
        siteDataCleaner: SiteDataCleaner,
        capabilitiesProvider: () -> WebViewProfileCapabilities,
        certPreferenceClearer: ClientCertPreferenceClearer = AndroidClientCertPreferenceClearer,
    ) : this(
        certPreferenceClearer = certPreferenceClearer,
        hostSiteDataCleaner = SiteDataCleanerHostAdapter(siteDataCleaner, capabilitiesProvider),
    )

    private val inFlight = AtomicBoolean(false)

    private val mutableBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = mutableBusy.asStateFlow()

    private val mutableLastEvent = MutableStateFlow<HotCertSwitchEvent?>(null)
    val lastEvent: StateFlow<HotCertSwitchEvent?> = mutableLastEvent.asStateFlow()

    private val mutableEvents = MutableSharedFlow<HotCertSwitchEvent>(
        extraBufferCapacity = EVENT_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<HotCertSwitchEvent> = mutableEvents.asSharedFlow()

    /**
     * Starts a hot certificate switch for [currentUrl].
     *
     * Synchronous rejections ([HotCertSwitchResult.BUSY], [HotCertSwitchResult.INVALID_URL])
     * invoke [onResult] immediately. Successful or failed asynchronous completions invoke
     * [onResult] once the injected clearer finishes and the single-flight lock is released.
     */
    fun switchCertificate(
        currentUrl: String?,
        onResult: (HotCertSwitchEvent) -> Unit = {},
    ) {
        if (!inFlight.compareAndSet(false, true)) {
            emitEvent(
                event = HotCertSwitchEvent(
                    result = HotCertSwitchResult.BUSY,
                    targetUrl = currentUrl,
                ),
                onResult = onResult,
            )
            return
        }

        val normalizedUri = parseValidHttpsUri(currentUrl)
        if (normalizedUri == null) {
            inFlight.set(false)
            emitEvent(
                event = HotCertSwitchEvent(
                    result = HotCertSwitchResult.INVALID_URL,
                    targetUrl = currentUrl,
                ),
                onResult = onResult,
            )
            return
        }

        mutableBusy.value = true
        val callbackHandled = AtomicBoolean(false)

        try {
            certPreferenceClearer.clear {
                if (!callbackHandled.compareAndSet(false, true)) return@clear
                completeAfterCertClear(normalizedUri, onResult)
            }
        } catch (error: Exception) {
            if (!callbackHandled.compareAndSet(false, true)) return
            releaseSingleFlight()
            emitEvent(
                event = HotCertSwitchEvent(
                    result = HotCertSwitchResult.FAILED,
                    host = normalizedUri.host,
                    targetUrl = normalizedUri.toASCIIString(),
                    cause = error,
                ),
                onResult = onResult,
            )
        }
    }

    private fun completeAfterCertClear(
        normalizedUri: URI,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        val event = try {
            val clearResult = hostSiteDataCleaner.clearHostData(normalizedUri)
            if (clearResult == SiteClearResult.FAILED) {
                HotCertSwitchEvent(
                    result = HotCertSwitchResult.FAILED,
                    host = normalizedUri.host,
                    targetUrl = normalizedUri.toASCIIString(),
                    siteClearResult = clearResult,
                )
            } else {
                HotCertSwitchEvent(
                    result = HotCertSwitchResult.READY_FOR_RELOAD,
                    host = normalizedUri.host,
                    targetUrl = normalizedUri.toASCIIString(),
                    siteClearResult = clearResult,
                )
            }
        } catch (error: Exception) {
            HotCertSwitchEvent(
                result = HotCertSwitchResult.FAILED,
                host = normalizedUri.host,
                targetUrl = normalizedUri.toASCIIString(),
                cause = error,
            )
        } finally {
            releaseSingleFlight()
        }

        emitEvent(event = event, onResult = onResult)
    }

    private fun releaseSingleFlight() {
        mutableBusy.value = false
        inFlight.set(false)
    }

    private fun emitEvent(
        event: HotCertSwitchEvent,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        mutableLastEvent.value = event
        mutableEvents.tryEmit(event)
        onResult(event)
    }

    internal companion object {
        private const val EVENT_BUFFER_CAPACITY = 16
        private const val HTTPS_SCHEME = "https"
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535

        internal fun parseValidHttpsUri(rawUrl: String?): URI? {
            val trimmed = rawUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
            if (trimmed.any(Char::isISOControl)) return null
            return runCatching {
                val parsed = URI(trimmed)
                if (parsed.isOpaque || parsed.userInfo != null) return null
                val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return null
                if (scheme != HTTPS_SCHEME) return null
                val rawHost = parsed.host?.takeIf(String::isNotBlank) ?: return null
                val normalizedHost = rawHost.lowercase(Locale.ROOT)
                val port = parsed.port
                if (port != -1 && port !in MIN_PORT..MAX_PORT) return null
                val expectedAuthority = if (port == -1) rawHost else "$rawHost:$port"
                if (parsed.rawAuthority != expectedAuthority) return null
                val rawPath = parsed.rawPath?.takeIf(String::isNotEmpty) ?: "/"
                if (!rawPath.startsWith('/')) return null

                val authority = if (port == -1) normalizedHost else "$normalizedHost:$port"
                val normalized = buildString {
                    append(HTTPS_SCHEME)
                    append("://")
                    append(authority)
                    append(rawPath)
                    parsed.rawQuery?.let {
                        append('?')
                        append(it)
                    }
                }
                URI(normalized)
            }.getOrNull()
        }
    }
}
