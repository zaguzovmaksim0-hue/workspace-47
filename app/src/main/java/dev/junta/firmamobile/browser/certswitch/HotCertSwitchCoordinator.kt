package dev.junta.firmamobile.browser.certswitch

import dev.junta.firmamobile.browser.AndroidClientCertPreferenceClearer
import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates a 1-tap hot certificate reset & switch on the active HTTPS domain:
 *
 * 1. Requires explicit user confirmation (`allowGlobalClientCertReset = true`) before invoking
 *    [certPreferenceClearer], because Android's `WebView.clearClientCertPreferences` resets
 *    in-memory client certificate selections globally across all origins and WebView instances.
 * 2. Performs best-effort origin storage and session-state clearing via [hostSiteDataCleaner].
 * 3. Fails closed with [HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION] whenever
 *    [SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE] is returned, never emitting
 *    [HotCertSwitchResult.READY_FOR_RELOAD] unless full session isolation is confirmed.
 *    Persistent cookies are not guaranteed to vanish on app restart; partial reset notices
 *    honestly state that only in-memory client-cert cache and session state were cleared.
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
    private var activeTimeoutCancel: (() -> Unit)? = null
    private var activePhase: FlightPhase = FlightPhase.IDLE
    private var activeTimedOut: Boolean = false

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
    ): FlightAttempt = synchronized(processFlightLock) {
        synchronized(stateLock) {
            val rejected = when {
                processFlightBusy || activeGeneration != IDLE_GENERATION -> HotCertSwitchEvent(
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
                processNextGeneration += 1L
                val generation = processNextGeneration
                processFlightBusy = true
                processActiveGeneration = generation
                activeGeneration = generation
                activePhase = FlightPhase.CLEARING_CERTS
                activeTimedOut = false
                mutableBusy.value = true
                FlightAttempt(generation = generation, rejectedEvent = null)
            }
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
                handleTimeout(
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

        val retained = synchronized(processFlightLock) {
            synchronized(stateLock) {
                if (activeGeneration == generation && !activeTimedOut) {
                    activeTimeoutCancel = cancelHandle
                    true
                } else {
                    false
                }
            }
        }
        if (!retained) runCatching { cancelHandle() }
        return retained
    }

    private fun handleTimeout(
        generation: Long,
        event: HotCertSwitchEvent,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        var cancelHandle: (() -> Unit)? = null
        val shouldNotify = synchronized(processFlightLock) {
            synchronized(stateLock) {
                if (activeGeneration != generation || activeTimedOut) {
                    false
                } else {
                    activeTimedOut = true
                    cancelHandle = activeTimeoutCancel
                    activeTimeoutCancel = null
                    if (activePhase == FlightPhase.CLEARING_CERTS) {
                        releaseFlightLocked(generation)
                    }
                    publishEventLocked(event)
                    true
                }
            }
        }
        if (shouldNotify) {
            runCatching { cancelHandle?.invoke() }
            onResult(event)
        }
    }

    private fun completeAfterCertClear(
        generation: Long,
        normalizedUri: URI,
        origin: String,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        if (!tryEnterHostClearPhase(generation)) return
        val event = try {
            runCatching {
                mapHotCertSiteClearEvent(normalizedUri, origin, hostSiteDataCleaner.clearHostData(normalizedUri))
            }.getOrElse {
                HotCertSwitchEvent(
                    result = HotCertSwitchResult.FAILED,
                    host = normalizedUri.host,
                    origin = origin,
                    failureReason = HotCertSwitchFailureReason.SITE_DATA_CLEAR_ERROR,
                )
            }
        } finally {
            synchronized(processFlightLock) {
                synchronized(stateLock) {
                    if (activeGeneration == generation && activeTimedOut) {
                        releaseFlightLocked(generation)
                    }
                }
            }
        }
        completeIfOwner(generation = generation, event = event, onResult = onResult)
    }

    private fun tryEnterHostClearPhase(generation: Long): Boolean = synchronized(processFlightLock) {
        synchronized(stateLock) {
            if (activeGeneration == generation && activePhase == FlightPhase.CLEARING_CERTS && !activeTimedOut) {
                activePhase = FlightPhase.CLEARING_HOST_DATA
                true
            } else {
                false
            }
        }
    }

    private fun completeIfOwner(
        generation: Long,
        event: HotCertSwitchEvent,
        onResult: (HotCertSwitchEvent) -> Unit,
    ) {
        var cancelHandle: (() -> Unit)? = null
        val completed = synchronized(processFlightLock) {
            synchronized(stateLock) {
                if (activeGeneration != generation || activeTimedOut) {
                    false
                } else {
                    cancelHandle = activeTimeoutCancel
                    activeTimeoutCancel = null
                    releaseFlightLocked(generation)
                    publishEventLocked(event)
                    true
                }
            }
        }
        if (completed) {
            runCatching { cancelHandle?.invoke() }
            onResult(event)
        }
    }

    private fun releaseFlightLocked(generation: Long) {
        activeGeneration = IDLE_GENERATION
        activePhase = FlightPhase.IDLE
        activeTimedOut = false
        mutableBusy.value = false
        if (processActiveGeneration == generation) {
            processActiveGeneration = IDLE_GENERATION
            processFlightBusy = false
        }
    }

    private fun publishEventLocked(event: HotCertSwitchEvent) {
        mutableLastEvent.value = event
        mutableEvents.tryEmit(event)
    }

    private enum class FlightPhase {
        IDLE,
        CLEARING_CERTS,
        CLEARING_HOST_DATA,
    }

    private data class FlightAttempt(
        val generation: Long,
        val rejectedEvent: HotCertSwitchEvent?,
    )

    companion object {
        private const val EVENT_BUFFER_CAPACITY = 16
        private const val IDLE_GENERATION = 0L
        internal const val DEFAULT_COMPLETION_TIMEOUT_MS = 5_000L

        private val processFlightLock = Any()
        private var processFlightBusy: Boolean = false
        private var processActiveGeneration: Long = IDLE_GENERATION
        private var processNextGeneration: Long = IDLE_GENERATION

        internal fun resetProcessFlightForTest() {
            synchronized(processFlightLock) {
                processFlightBusy = false
                processActiveGeneration = IDLE_GENERATION
            }
        }

        private val partialClearNotices = mapOf(
            "es" to "Solo se borró la caché en memoria de certificados y el estado de sesión. " +
                "Las cookies persistentes pueden permanecer, por lo que no se garantiza un aislamiento completo.",
            "ca" to "Només s'ha esborrat la memòria cau en memòria de certificats i l'estat de sessió. " +
                "Les galetes persistents poden romandre, així que no es garanteix un aïllament complet.",
            "eu" to "Memoriako ziurtagirien cachea eta saioaren egoera bakarrik garbitu dira. " +
                "Cookie iraunkorrak gera daitezke; beraz, ez da erabateko isolamendua bermatzen.",
            "gl" to "Só se borrou a caché en memoria de certificados e o estado da sesión. " +
                "As cookies persistentes poden permanecer, polo que non se garante un illamento completo.",
            "ru" to "Очищены только кэш сертификатов в памяти и состояние сессии. " +
                "Постоянные cookie могут сохраниться, поэтому полная изоляция не гарантируется.",
            "en" to "Only in-memory client certificate cache and session state were cleared. " +
                "Persistent cookies may remain, so full session isolation is not guaranteed.",
        )

        private val readyForReloadNotices = mapOf(
            "es" to "Caché de certificados y sesión del sitio borradas. Recargando página…",
            "ca" to "Memòria cau de certificats i sessió del lloc esborrades. Recarregant la pàgina…",
            "eu" to "Ziurtagirien cachea eta guneko saioa garbitu dira. Orria birkargatzen…",
            "gl" to "Caché de certificados e sesión do sitio borradas. Recargando a páxina…",
            "ru" to "Кэш сертификатов и сессия сайта очищены. Перезагрузка страницы…",
            "en" to "Client certificate cache and site session cleared. Reloading page…",
        )

        private val failedNotices = mapOf(
            "es" to "No se pudo restablecer el certificado cliente en esta página.",
            "ca" to "No s'ha pogut restablir el certificat client en aquesta pàgina.",
            "eu" to "Ezin izan da bezero-ziurtagiria berrezarri orri honetan.",
            "gl" to "Non se puido restablecer o certificado cliente nesta páxina.",
            "ru" to "Не удалось сбросить клиентский сертификат на этой странице.",
            "en" to "Could not reset the client certificate on this page.",
        )

        private val timedOutNotices = mapOf(
            "es" to "El restablecimiento del certificado agotó el tiempo de espera; " +
                "es posible que solo se haya borrado parte del estado de sesión.",
            "ca" to "El restabliment del certificat ha esgotat el temps d'espera; " +
                "pot ser que només s'hagi esborrat part de l'estat de sessió.",
            "eu" to "Ziurtagiria berrezartzeko denbora agortu da; " +
                "baliteke saioaren egoeraren zati bat bakarrik garbitu izana.",
            "gl" to "O restablecemento do certificado esgotou o tempo de espera; " +
                "é posible que só se borrara parte do estado da sesión.",
            "ru" to "Истекло время ожидания сброса сертификата; " +
                "возможно, очищена только часть состояния сессии.",
            "en" to "Certificate reset timed out; only partial session state may have been cleared.",
        )

        private val confirmationRequiredNotices = mapOf(
            "es" to "Se requiere confirmación antes de borrar la caché de certificados cliente.",
            "ca" to "Cal confirmació abans d'esborrar la memòria cau de certificats client.",
            "eu" to "Berrespena behar da bezero-ziurtagirien cachea garbitu aurretik.",
            "gl" to "Requírese confirmación antes de borrar a caché de certificados cliente.",
            "ru" to "Перед очисткой кэша клиентских сертификатов требуется подтверждение.",
            "en" to "Confirmation is required before clearing cached client certificates.",
        )

        private val busyNotices = mapOf(
            "es" to "Ya hay un restablecimiento de certificado en curso.",
            "ca" to "Ja hi ha un restabliment de certificat en curs.",
            "eu" to "Ziurtagiria berrezartzeko prozesu bat abian da jada.",
            "gl" to "Xa hai un restablecemento de certificado en curso.",
            "ru" to "Сброс сертификата уже выполняется.",
            "en" to "A certificate reset is already in progress.",
        )

        private val invalidUrlNotices = mapOf(
            "es" to "El cambio de certificado solo está disponible en páginas HTTPS válidas.",
            "ca" to "El canvi de certificat només està disponible en pàgines HTTPS vàlides.",
            "eu" to "Ziurtagiria aldatzea HTTPS orri baliozkoetan bakarrik dago erabilgarri.",
            "gl" to "O cambio de certificado só está dispoñible en páxinas HTTPS válidas.",
            "ru" to "Смена сертификата доступна только на корректных HTTPS-страницах.",
            "en" to "Certificate switching is only available on valid HTTPS pages.",
        )

        /**
         * Resolves an honest, localized user-facing status notice for [result].
         *
         * Partial-clear notices explicitly state that only in-memory client-certificate cache
         * and session state were cleared and never claim that restarting the app guarantees
         * an isolated certificate switch.
         */
        fun resolveNoticeMessage(
            result: HotCertSwitchResult,
            locale: Locale = Locale.ENGLISH,
        ): String {
            val lang = locale.language.lowercase(Locale.ROOT)
            val table = when (result) {
                HotCertSwitchResult.READY_FOR_RELOAD -> readyForReloadNotices
                HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION -> partialClearNotices
                HotCertSwitchResult.GLOBAL_RESET_CONFIRMATION_REQUIRED -> confirmationRequiredNotices
                HotCertSwitchResult.INVALID_URL -> invalidUrlNotices
                HotCertSwitchResult.BUSY -> busyNotices
                HotCertSwitchResult.TIMED_OUT -> timedOutNotices
                HotCertSwitchResult.FAILED -> failedNotices
            }
            return table[lang] ?: table.getValue("en")
        }

        fun resolveNoticeMessage(
            event: HotCertSwitchEvent,
            locale: Locale = Locale.ENGLISH,
        ): String = resolveNoticeMessage(event.result, locale)
    }
}

private fun mapHotCertSiteClearEvent(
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
