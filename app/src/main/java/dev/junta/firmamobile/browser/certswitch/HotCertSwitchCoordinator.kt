package dev.junta.firmamobile.browser.certswitch

import dev.junta.firmamobile.browser.AndroidClientCertPreferenceClearer
import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import java.net.URI
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates a 1-tap hot certificate reset & switch on the active HTTPS domain
 * without restarting the application:
 *
 * 1. Requires explicit user confirmation (`allowGlobalClientCertReset = true`) before invoking
 *    [certPreferenceClearer], because Android's `WebView.clearClientCertPreferences` resets
 *    client certificate selections globally across all origins and WebView instances.
 * 2. Clears scoped site data for the active host via [hostSiteDataCleaner].
 * 3. Fails closed with [HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION] whenever
 *    [SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE] is returned, never emitting
 *    [HotCertSwitchResult.READY_FOR_RELOAD] unless full session isolation is confirmed.
 *
 * Enforces single-flight execution with generation/owner-token guards and a bounded completion
 * timeout so dropped or late platform callbacks cannot leave the coordinator wedged or corrupt
 * a subsequent switch. Lock release and terminal state publication are linearized under a single
 * monitor.
 */
class HotCertSwitchCoordinator(
    private val certPreferenceClearer: ClientCertPreferenceClearer = AndroidClientCertPreferenceClearer,
    private val hostSiteDataCleaner: HostSiteDataCleaner,
    private val timeoutScheduler: HotCertSwitchTimeoutScheduler = DaemonHotCertSwitchTimeoutScheduler,
    private val timeoutMs: Long = DEFAULT_COMPLETION_TIMEOUT_MS,
) {
    constructor(
        siteDataCleaner: SiteDataCleaner,
        capabilitiesProvider: () -> WebViewProfileCapabilities,
        certPreferenceClearer: ClientCertPreferenceClearer = AndroidClientCertPreferenceClearer,
        timeoutScheduler: HotCertSwitchTimeoutScheduler = DaemonHotCertSwitchTimeoutScheduler,
        timeoutMs: Long = DEFAULT_COMPLETION_TIMEOUT_MS,
    ) : this(
        certPreferenceClearer = certPreferenceClearer,
        hostSiteDataCleaner = SiteDataCleanerHostAdapter(siteDataCleaner, capabilitiesProvider),
        timeoutScheduler = timeoutScheduler,
        timeoutMs = timeoutMs,
    )

    init {
        require(timeoutMs > 0L) { "timeoutMs must be positive" }
    }

    private val stateLock = Any()
    private var activeGeneration: Long = IDLE_GENERATION
    private var nextGeneration: Long = IDLE_GENERATION
    private var activeTimeoutCancel: (() -> Unit)? = null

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
     * Because Android's `WebView.clearClientCertPreferences` clears cached client certificate
     * selections globally across all origins and tabs, callers must explicitly confirm that global
     * reset by passing [allowGlobalClientCertReset] = `true`. When `false` (default), no clearers
     * are invoked and [HotCertSwitchResult.GLOBAL_RESET_CONFIRMATION_REQUIRED] is emitted.
     *
     * Synchronous rejections ([HotCertSwitchResult.BUSY],
     * [HotCertSwitchResult.GLOBAL_RESET_CONFIRMATION_REQUIRED], [HotCertSwitchResult.INVALID_URL])
     * invoke [onResult] immediately. Asynchronous completions or timeouts invoke [onResult] once
     * the single-flight lock is released and terminal state is published.
     */
    fun switchCertificate(
        currentUrl: String?,
        allowGlobalClientCertReset: Boolean = false,
        onResult: (HotCertSwitchEvent) -> Unit = {},
    ) {
        val normalizedUri = HotCertSwitchOrigin.parseValidHttpsUri(currentUrl)
        val origin = normalizedUri?.let(HotCertSwitchOrigin::formatOrigin)
        val attempt = tryAcquireFlight(normalizedUri, origin, allowGlobalClientCertReset)
        if (attempt.rejectedEvent != null) {
            onResult(attempt.rejectedEvent)
            return
        }
        if (normalizedUri != null && origin != null) {
            beginCertClear(attempt.generation, normalizedUri, origin, onResult)
        }
    }

    private fun tryAcquireFlight(
        normalizedUri: URI?,
        origin: String?,
        allowGlobalClientCertReset: Boolean,
    ): FlightAttempt = synchronized(stateLock) {
        val rejected = when {
            activeGeneration != IDLE_GENERATION -> HotCertSwitchEvent(
                result = HotCertSwitchResult.BUSY,
                host = normalizedUri?.host,
                origin = origin,
            )
            !allowGlobalClientCertReset -> HotCertSwitchEvent(
                result = HotCertSwitchResult.GLOBAL_RESET_CONFIRMATION_REQUIRED,
                host = normalizedUri?.host,
                origin = origin,
            )
            normalizedUri == null || origin == null -> HotCertSwitchEvent(
                result = HotCertSwitchResult.INVALID_URL,
            )
            else -> null
        }
        if (rejected != null) {
            publishEventLocked(rejected)
            FlightAttempt(generation = IDLE_GENERATION, rejectedEvent = rejected)
        } else {
            nextGeneration += 1L
            val generation = nextGeneration
            activeGeneration = generation
            mutableBusy.value = true
            FlightAttempt(generation = generation, rejectedEvent = null)
        }
    }

    private fun beginCertClear(
        generation: Long,
        normalizedUri: URI,
        origin: String,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        if (!armTimeout(generation, normalizedUri, origin, onResult)) return
        runCatching {
            certPreferenceClearer.clear {
                completeAfterCertClear(generation, normalizedUri, origin, onResult)
            }
        }.onFailure {
            completeIfOwner(
                generation = generation,
                event = HotCertSwitchEvent(
                    result = HotCertSwitchResult.FAILED,
                    host = normalizedUri.host,
                    origin = origin,
                    failureReason = HotCertSwitchFailureReason.CERT_PREFERENCE_CLEAR_ERROR,
                ),
                onResult = onResult,
            )
        }
    }

    private fun armTimeout(
        generation: Long,
        normalizedUri: URI,
        origin: String,
        onResult: (HotCertSwitchEvent) -> Unit,
    ): Boolean {
        val cancelHandle = runCatching {
            timeoutScheduler.schedule(timeoutMs) {
                completeIfOwner(
                    generation = generation,
                    event = HotCertSwitchEvent(
                        result = HotCertSwitchResult.TIMED_OUT,
                        host = normalizedUri.host,
                        origin = origin,
                    ),
                    onResult = onResult,
                )
            }
        }.getOrElse {
            completeIfOwner(
                generation = generation,
                event = HotCertSwitchEvent(
                    result = HotCertSwitchResult.FAILED,
                    host = normalizedUri.host,
                    origin = origin,
                    failureReason = HotCertSwitchFailureReason.TIMEOUT_SCHEDULER_ERROR,
                ),
                onResult = onResult,
            )
            return false
        }

        val retained = synchronized(stateLock) {
            if (activeGeneration == generation) {
                activeTimeoutCancel = cancelHandle
                true
            } else {
                false
            }
        }
        if (!retained) runCatching { cancelHandle() }
        return retained
    }

    private fun completeAfterCertClear(
        generation: Long,
        normalizedUri: URI,
        origin: String,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        if (!isActiveOwner(generation)) return
        val event = runCatching {
            mapSiteClearEvent(normalizedUri, origin, hostSiteDataCleaner.clearHostData(normalizedUri))
        }.getOrElse {
            HotCertSwitchEvent(
                result = HotCertSwitchResult.FAILED,
                host = normalizedUri.host,
                origin = origin,
                failureReason = HotCertSwitchFailureReason.SITE_DATA_CLEAR_ERROR,
            )
        }
        completeIfOwner(generation = generation, event = event, onResult = onResult)
    }

    private fun mapSiteClearEvent(
        normalizedUri: URI,
        origin: String,
        clearResult: SiteClearResult,
    ): HotCertSwitchEvent = when (clearResult) {
        SiteClearResult.FAILED -> HotCertSwitchEvent(
            result = HotCertSwitchResult.FAILED,
            host = normalizedUri.host,
            origin = origin,
            siteClearResult = clearResult,
            failureReason = HotCertSwitchFailureReason.SITE_DATA_CLEAR_FAILED,
        )
        SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE -> HotCertSwitchEvent(
            result = HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION,
            host = normalizedUri.host,
            origin = origin,
            siteClearResult = clearResult,
        )
    }

    private fun completeIfOwner(
        generation: Long,
        event: HotCertSwitchEvent,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        var cancelHandle: (() -> Unit)? = null
        val completed = synchronized(stateLock) {
            if (activeGeneration != generation) {
                false
            } else {
                cancelHandle = activeTimeoutCancel
                activeTimeoutCancel = null
                activeGeneration = IDLE_GENERATION
                mutableBusy.value = false
                publishEventLocked(event)
                true
            }
        }
        if (completed) {
            runCatching { cancelHandle?.invoke() }
            onResult(event)
        }
    }

    private fun isActiveOwner(generation: Long): Boolean = synchronized(stateLock) {
        activeGeneration == generation
    }

    private fun publishEventLocked(event: HotCertSwitchEvent) {
        mutableLastEvent.value = event
        mutableEvents.tryEmit(event)
    }

    private data class FlightAttempt(
        val generation: Long,
        val rejectedEvent: HotCertSwitchEvent?,
    )

    internal companion object {
        private const val EVENT_BUFFER_CAPACITY = 16
        private const val IDLE_GENERATION = 0L
        internal const val DEFAULT_COMPLETION_TIMEOUT_MS = 5_000L
    }
}
