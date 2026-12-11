package dev.junta.firmamobile.browser.certswitch

import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.SiteWebStorage
import dev.junta.firmamobile.browser.WebCookieStore
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import java.net.URI
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HotCertSwitchCoordinatorTest {

    @Test
    fun switchExecutesInStrictOrderCertClearThenCookieClearThenReloadSignal() {
        val timeline = mutableListOf<String>()
        val clearer = ManualCertClearer { timeline += "cert_clear_started" }
        val cleaner = HostSiteDataCleaner { uri ->
            timeline += "site_data_cleared:${uri.host}"
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        }
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = cleaner,
        )
        val emitted = mutableListOf<HotCertSwitchEvent>()

        coordinator.switchCertificate("https://sede.agenciatributaria.gob.es/wlpl/start") { event ->
            timeline += "result:${event.result}"
            emitted += event
        }

        // Before cert clear completes, site data cleaner must not have run yet.
        assertTrue(coordinator.isBusy.value)
        assertEquals(listOf("cert_clear_started"), timeline)
        assertTrue(emitted.isEmpty())

        clearer.completeNext()

        assertFalse(coordinator.isBusy.value)
        assertEquals(
            listOf(
                "cert_clear_started",
                "site_data_cleared:sede.agenciatributaria.gob.es",
                "result:READY_FOR_RELOAD",
            ),
            timeline,
        )
        assertEquals(1, emitted.size)
        val event = emitted.single()
        assertEquals(HotCertSwitchResult.READY_FOR_RELOAD, event.result)
        assertEquals("sede.agenciatributaria.gob.es", event.host)
        assertEquals("https://sede.agenciatributaria.gob.es/wlpl/start", event.targetUrl)
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, event.siteClearResult)
        assertEquals(event, coordinator.lastEvent.value)
    }

    @Test
    fun singleFlightGuardRejectsRapidDoubleTapsWithBusyWithoutRacing() {
        val clearer = ManualCertClearer()
        var cleanerCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = {
                cleanerCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
        )
        val firstEvents = mutableListOf<HotCertSwitchEvent>()
        val secondEvents = mutableListOf<HotCertSwitchEvent>()
        val thirdEvents = mutableListOf<HotCertSwitchEvent>()

        coordinator.switchCertificate("https://sede.seg-social.gob.es/wps/portal") { firstEvents += it }
        assertTrue(coordinator.isBusy.value)

        // Rapid double-tap and triple-tap while first switch is still clearing cert prefs.
        coordinator.switchCertificate("https://sede.seg-social.gob.es/wps/portal") { secondEvents += it }
        coordinator.switchCertificate("https://other.gob.es/") { thirdEvents += it }

        assertEquals(1, clearer.pendingCount())
        assertEquals(0, cleanerCalls)
        assertEquals(listOf(HotCertSwitchResult.BUSY), secondEvents.map { it.result })
        assertEquals(listOf(HotCertSwitchResult.BUSY), thirdEvents.map { it.result })
        assertTrue(firstEvents.isEmpty())
        assertTrue(coordinator.isBusy.value)

        clearer.completeNext()

        assertFalse(coordinator.isBusy.value)
        assertEquals(1, cleanerCalls)
        assertEquals(listOf(HotCertSwitchResult.READY_FOR_RELOAD), firstEvents.map { it.result })

        // Subsequent tap after completion is accepted normally.
        val fourthEvents = mutableListOf<HotCertSwitchEvent>()
        coordinator.switchCertificate("https://sede.seg-social.gob.es/wps/portal") { fourthEvents += it }
        assertTrue(coordinator.isBusy.value)
        clearer.completeNext()
        assertFalse(coordinator.isBusy.value)
        assertEquals(2, cleanerCalls)
        assertEquals(listOf(HotCertSwitchResult.READY_FOR_RELOAD), fourthEvents.map { it.result })
    }

    @Test
    fun duplicatePlatformClearCallbackIsIgnored() {
        var capturedCallback: (() -> Unit)? = null
        val clearer = ClientCertPreferenceClearer { onCleared ->
            capturedCallback = onCleared
        }
        var cleanerCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = {
                cleanerCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
        )
        val results = mutableListOf<HotCertSwitchResult>()

        coordinator.switchCertificate("https://sede.gob.es/tramite") { results += it.result }
        assertNotNull(capturedCallback)

        // Platform fires callback twice for the same clear.
        capturedCallback!!.invoke()
        capturedCallback!!.invoke()

        assertEquals(1, cleanerCalls)
        assertEquals(listOf(HotCertSwitchResult.READY_FOR_RELOAD), results)
        assertFalse(coordinator.isBusy.value)
    }

    @Test
    fun nonHttpsAndMalformedUrlsAreRejectedWithoutInvokingClearers() {
        var certClearCalls = 0
        var siteClearCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = {
                certClearCalls += 1
                it()
            },
            hostSiteDataCleaner = {
                siteClearCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
        )

        val invalidUrls = listOf(
            null,
            "",
            "   ",
            "http://sede.agenciatributaria.gob.es/",
            "http://localhost:8080/login",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "about:blank",
            "data:text/html,<h1>test</h1>",
            "https://",
            "https://user:pass@sede.gob.es/portal",
            "https://sede.gob.es/path\nnewline",
            "not a url at all",
        )

        for (candidate in invalidUrls) {
            val received = mutableListOf<HotCertSwitchEvent>()
            coordinator.switchCertificate(candidate) { received += it }
            assertEquals("Expected INVALID_URL for <$candidate>", 1, received.size)
            assertEquals("Expected INVALID_URL for <$candidate>", HotCertSwitchResult.INVALID_URL, received.single().result)
            assertNull(received.single().host)
            assertFalse("Coordinator must stay idle after INVALID_URL", coordinator.isBusy.value)
        }

        assertEquals(0, certClearCalls)
        assertEquals(0, siteClearCalls)
    }

    @Test
    fun uppercaseHttpsSchemeAndHostAreNormalizedBeforeCleaning() {
        val seenUris = mutableListOf<URI>()
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = { it() },
            hostSiteDataCleaner = { uri ->
                seenUris += uri
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
        )
        var event: HotCertSwitchEvent? = null

        coordinator.switchCertificate("  HTTPS://Sede.Gob.ES/Carpeta?tab=1  ") { event = it }

        assertNotNull(event)
        assertEquals(HotCertSwitchResult.READY_FOR_RELOAD, event!!.result)
        assertEquals("sede.gob.es", event!!.host)
        assertEquals(URI("https://sede.gob.es/Carpeta?tab=1"), seenUris.single())
    }

    @Test
    fun recoversCleanlyWhenCertPreferenceClearerThrows() {
        var shouldThrow = true
        val boom = IllegalStateException("WebView clear failed")
        var siteClearCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = { onCleared ->
                if (shouldThrow) throw boom else onCleared()
            },
            hostSiteDataCleaner = {
                siteClearCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
        )

        var firstEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal") { firstEvent = it }

        assertNotNull(firstEvent)
        assertEquals(HotCertSwitchResult.FAILED, firstEvent!!.result)
        assertSame(boom, firstEvent!!.cause)
        assertEquals(0, siteClearCalls)
        assertFalse("Coordinator must release single-flight lock after cert clearer exception", coordinator.isBusy.value)

        // Retry after recovery succeeds.
        shouldThrow = false
        var retryEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal") { retryEvent = it }

        assertNotNull(retryEvent)
        assertEquals(HotCertSwitchResult.READY_FOR_RELOAD, retryEvent!!.result)
        assertEquals(1, siteClearCalls)
        assertFalse(coordinator.isBusy.value)
    }

    @Test
    fun recoversCleanlyWhenSiteDataCleanerThrowsOrReturnsFailed() {
        val boom = RuntimeException("Cookie store unavailable")
        var mode = 0 // 0 = throw, 1 = SiteClearResult.FAILED, 2 = success
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = { it() },
            hostSiteDataCleaner = {
                when (mode) {
                    0 -> throw boom
                    1 -> SiteClearResult.FAILED
                    else -> SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
                }
            },
        )

        var throwEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal") { throwEvent = it }
        assertEquals(HotCertSwitchResult.FAILED, throwEvent!!.result)
        assertSame(boom, throwEvent!!.cause)
        assertFalse(coordinator.isBusy.value)

        mode = 1
        var failedResultEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal") { failedResultEvent = it }
        assertEquals(HotCertSwitchResult.FAILED, failedResultEvent!!.result)
        assertEquals(SiteClearResult.FAILED, failedResultEvent!!.siteClearResult)
        assertFalse(coordinator.isBusy.value)

        mode = 2
        var recoveredEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal") { recoveredEvent = it }
        assertEquals(HotCertSwitchResult.READY_FOR_RELOAD, recoveredEvent!!.result)
        assertFalse(coordinator.isBusy.value)
    }

    @Test
    fun integratesWithExistingSiteDataCleanerClearingOriginAndScopedSessionCookies() {
        val timeline = mutableListOf<String>()
        val clearer = ManualCertClearer { timeline += "cert_clear" }
        val fakeStorage = RecordingSiteWebStorage(timeline)
        val fakeCookies = RecordingCookieStore(
            timeline = timeline,
            cookiesByUrl = mapOf(
                "https://sede.gob.es/tramite" to listOf(
                    "JSESSIONID=abc123; Path=/; Secure",
                    "OTHER=xyz; Domain=other.gob.es; Path=/; Secure",
                ),
            ),
        )
        val siteDataCleaner = SiteDataCleaner(
            cookieStore = fakeCookies,
            webStorage = fakeStorage,
        )
        val capabilities = WebViewProfileCapabilities(
            providerPackage = "com.google.android.webview",
            providerVersion = "131.0",
            multiProfile = true,
            getCookieInfo = true,
            webMessageListener = true,
            documentStartScript = true,
        )
        val coordinator = HotCertSwitchCoordinator(
            siteDataCleaner = siteDataCleaner,
            capabilitiesProvider = { capabilities },
            certPreferenceClearer = clearer,
        )

        var emitted: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/tramite") {
            timeline += "reload_ready"
            emitted = it
        }

        assertEquals(listOf("cert_clear"), timeline)
        clearer.completeNext()

        assertNotNull(emitted)
        assertEquals(HotCertSwitchResult.READY_FOR_RELOAD, emitted!!.result)
        assertEquals(
            listOf(
                "cert_clear",
                "deleteOrigin:https://sede.gob.es",
                "setCookie:https://sede.gob.es/tramite:JSESSIONID=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure",
                "flush",
                "reload_ready",
            ),
            timeline,
        )
    }

    @Test
    fun resolvesLocalizedLabelsForSpanishEnglishAndRussian() {
        assertEquals("Cambiar certificado", resolveHotCertSwitchLabels(Locale.forLanguageTag("es-ES")).actionLabel)
        assertEquals("Switch certificate", resolveHotCertSwitchLabels(Locale.forLanguageTag("en-US")).actionLabel)
        assertEquals("Сменить сертификат", resolveHotCertSwitchLabels(Locale.forLanguageTag("ru-RU")).actionLabel)
        // Unknown locale falls back to English.
        assertEquals("Switch certificate", resolveHotCertSwitchLabels(Locale.forLanguageTag("fr-FR")).actionLabel)
    }

    private class ManualCertClearer(
        private val onStart: () -> Unit = {},
    ) : ClientCertPreferenceClearer {
        private val pending = ArrayDeque<() -> Unit>()

        override fun clear(onCleared: () -> Unit) {
            onStart()
            pending.addLast(onCleared)
        }

        fun pendingCount(): Int = pending.size

        fun completeNext() {
            pending.removeFirst().invoke()
        }
    }

    private class RecordingSiteWebStorage(
        private val timeline: MutableList<String>,
    ) : SiteWebStorage {
        override fun deleteBrowsingDataIfSupported(onComplete: () -> Unit): Boolean = false

        override fun deleteOrigin(origin: String) {
            timeline += "deleteOrigin:$origin"
        }

        override fun deleteAllData() {
            timeline += "deleteAllData"
        }
    }

    private class RecordingCookieStore(
        private val timeline: MutableList<String>,
        private val cookiesByUrl: Map<String, List<String>>,
    ) : WebCookieStore {
        override fun getCookie(url: String): String? = null

        override fun setCookie(url: String, value: String) {
            timeline += "setCookie:$url:$value"
        }

        override fun getCookieInfo(url: String): List<String>? = cookiesByUrl[url]

        override fun flush() {
            timeline += "flush"
        }

        override fun removeSessionCookies(callback: (Boolean) -> Unit) = callback(true)

        override fun removeAllCookies(callback: (Boolean) -> Unit) = callback(true)
    }
}
