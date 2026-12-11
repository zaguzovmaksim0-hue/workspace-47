package dev.junta.firmamobile.browser.certswitch

import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Outcome of a 1-tap hot certificate switch request on the active domain.
 */
enum class HotCertSwitchResult {
    /**
     * Full session isolation confirmed (client cert preferences, storage, and cookies
     * cleared); caller may safely reload the page in place.
     */
    READY_FOR_RELOAD,

    /**
     * Fail-closed partial outcome: only the in-memory client-certificate cache and best-effort
     * origin storage/session state were cleared; persistent cookies are not guaranteed to be
     * cleared (including across an app restart). Callers must NOT claim a fully isolated switch
     * completed or advise that restarting the app guarantees isolation.
     */
    PARTIAL_CLEAR_REQUIRES_FRESH_SESSION,

    /**
     * Rejected because [HotCertSwitchCoordinator.switchCertificate] was called without explicit
     * user confirmation (`allowGlobalClientCertReset = true`). Clearing Android WebView client
     * certificate preferences is process-wide across all origins and tabs.
     */
    GLOBAL_RESET_CONFIRMATION_REQUIRED,

    /** Active URL is missing, malformed, or not a valid HTTPS URL. */
    INVALID_URL,

    /** Another hot certificate switch is already in flight (single-flight guard). */
    BUSY,

    /**
     * The pending client certificate clear callback did not complete within the bounded timeout.
     * The single-flight lock was released and any late callback from that generation is ignored.
     */
    TIMED_OUT,

    /** Client cert clearing, timeout scheduling, or scoped host data clearing failed. */
    FAILED,
}

/**
 * Sanitized, non-PII failure classification for [HotCertSwitchEvent].
 */
enum class HotCertSwitchFailureReason {
    CERT_PREFERENCE_CLEAR_ERROR,
    SITE_DATA_CLEAR_ERROR,
    SITE_DATA_CLEAR_FAILED,
    TIMEOUT_SCHEDULER_ERROR,
}

/**
 * Structured event emitted for every hot certificate switch attempt.
 *
 * Stores only sanitized origin-level metadata (`scheme://host[:port]`) and enum failure codes,
 * never raw URLs with path/query/fragment PII or raw [Throwable] instances.
 */
data class HotCertSwitchEvent(
    val result: HotCertSwitchResult,
    val host: String? = null,
    val origin: String? = null,
    val siteClearResult: SiteClearResult? = null,
    val failureReason: HotCertSwitchFailureReason? = null,
) {
    /** True only when full session isolation was confirmed and an in-place reload is safe. */
    val isFullIsolationConfirmed: Boolean
        get() = result == HotCertSwitchResult.READY_FOR_RELOAD
}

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
 * Schedules a bounded completion timeout for an in-flight switch and returns a cancellation handle.
 */
fun interface HotCertSwitchTimeoutScheduler {
    fun schedule(timeoutMs: Long, onTimeout: () -> Unit): () -> Unit
}

internal object DaemonHotCertSwitchTimeoutScheduler : HotCertSwitchTimeoutScheduler {
    private val executor: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "hot-cert-switch-timeout").apply { isDaemon = true }
        }
    }

    override fun schedule(timeoutMs: Long, onTimeout: () -> Unit): () -> Unit {
        val future = executor.schedule(onTimeout, timeoutMs, TimeUnit.MILLISECONDS)
        return { future.cancel(false) }
    }
}
