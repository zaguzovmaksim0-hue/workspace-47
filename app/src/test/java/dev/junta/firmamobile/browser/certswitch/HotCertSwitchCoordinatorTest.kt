package dev.junta.firmamobile.browser.certswitch

import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.SiteWebStorage
import dev.junta.firmamobile.browser.WebCookieStore
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import java.net.URI
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
class HotCertSwitchCoordinatorTest {
    private fun strings(locale: Locale) = ApplicationProvider.getApplicationContext<Context>()
        .createConfigurationContext(Configuration().apply { setLocale(locale) }).resources


    @Before
    fun setUp() {
        HotCertSwitchCoordinator.resetProcessFlightForTest()
    }

    @After
    fun tearDown() {
        HotCertSwitchCoordinator.resetProcessFlightForTest()
    }

    @Test
    fun partialSiteClearFailsClosedWithPartialClearRequiresFreshSession() {
        val timeline = mutableListOf<String>()
        val clearer = ManualCertClearer { timeline += "cert_clear_started" }
        val scheduler = FakeTimeoutScheduler()
        val cleaner = HostSiteDataCleaner { uri ->
            timeline += "site_data_cleared:${uri.host}"
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        }
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = cleaner,
            timeoutScheduler = scheduler,
        )
        val emitted = mutableListOf<HotCertSwitchEvent>()

        coordinator.switchCertificate(
            currentUrl = "https://sede.agenciatributaria.gob.es/wlpl/start",
            allowGlobalClientCertReset = true,
        ) { event ->
            timeline += "result:${event.result}"
            emitted += event
        }

        assertTrue(coordinator.isBusy.value)
        assertEquals(listOf("cert_clear_started"), timeline)
        assertTrue(emitted.isEmpty())

        clearer.completeNext()

        assertFalse(coordinator.isBusy.value)
        assertEquals(1, scheduler.cancelledCount)
        assertEquals(
            listOf(
                "cert_clear_started",
                "site_data_cleared:sede.agenciatributaria.gob.es",
                "result:PARTIAL_CLEAR_REQUIRES_FRESH_SESSION",
            ),
            timeline,
        )
        val event = emitted.single()
        assertEquals(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION, event.result)
        assertFalse(event.isFullIsolationConfirmed)
        assertEquals("sede.agenciatributaria.gob.es", event.host)
        assertEquals("https://sede.agenciatributaria.gob.es", event.origin)
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, event.siteClearResult)
        assertNull(event.failureReason)
        assertEquals(event, coordinator.lastEvent.value)
    }

    @Test
    fun globalClientCertResetGuardBlocksWithoutExplicitConfirmation() {
        var certClearCalls = 0
        var siteClearCalls = 0
        val scheduler = FakeTimeoutScheduler()
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = {
                certClearCalls += 1
                it()
            },
            hostSiteDataCleaner = {
                siteClearCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
            timeoutScheduler = scheduler,
        )
        val emitted = mutableListOf<HotCertSwitchEvent>()

        coordinator.switchCertificate("https://sede.gob.es/tramite?token=secret") { emitted += it }

        assertEquals(0, certClearCalls)
        assertEquals(0, siteClearCalls)
        assertEquals(0, scheduler.scheduledCount)
        assertFalse(coordinator.isBusy.value)
        val event = emitted.single()
        assertEquals(HotCertSwitchResult.GLOBAL_RESET_CONFIRMATION_REQUIRED, event.result)
        assertEquals("sede.gob.es", event.host)
        assertEquals("https://sede.gob.es", event.origin)
        assertEquals(event, coordinator.lastEvent.value)
    }

    @Test
    fun boundedTimeoutRecoversFromDroppedCallbackAndAllowsRetry() {
        val clearer = ManualCertClearer()
        val scheduler = FakeTimeoutScheduler()
        var cleanerCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = {
                cleanerCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
            timeoutScheduler = scheduler,
            timeoutMs = 2_500L,
        )
        val firstEvents = mutableListOf<HotCertSwitchEvent>()

        coordinator.switchCertificate(
            currentUrl = "https://sede.gob.es/portal?session=secret",
            allowGlobalClientCertReset = true,
        ) { firstEvents += it }

        assertTrue(coordinator.isBusy.value)
        assertEquals(2_500L, scheduler.lastTimeoutMs)
        assertEquals(1, clearer.pendingCount())

        // Platform drops callback; bounded timeout fires and releases lock atomically.
        scheduler.triggerTimeout(0)

        assertFalse(coordinator.isBusy.value)
        assertEquals(0, cleanerCalls)
        val timeoutEvent = firstEvents.single()
        assertEquals(HotCertSwitchResult.TIMED_OUT, timeoutEvent.result)
        assertEquals("sede.gob.es", timeoutEvent.host)
        assertEquals("https://sede.gob.es", timeoutEvent.origin)
        assertEquals(timeoutEvent, coordinator.lastEvent.value)

        // Subsequent retry after timeout succeeds cleanly.
        val retryEvents = mutableListOf<HotCertSwitchEvent>()
        coordinator.switchCertificate(
            currentUrl = "https://sede.gob.es/portal",
            allowGlobalClientCertReset = true,
        ) { retryEvents += it }
        assertTrue(coordinator.isBusy.value)
        clearer.completeLast()

        assertFalse(coordinator.isBusy.value)
        assertEquals(1, cleanerCalls)
        assertEquals(
            listOf(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION),
            retryEvents.map { it.result },
        )
    }

    @Test
    fun staleGenerationCallbackIsIgnoredWhenIdleOrNewGenerationInFlight() {
        val clearer = ManualCertClearer()
        val scheduler = FakeTimeoutScheduler()
        var cleanerCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = {
                cleanerCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
            timeoutScheduler = scheduler,
        )
        val gen1Events = mutableListOf<HotCertSwitchEvent>()
        val gen2Events = mutableListOf<HotCertSwitchEvent>()

        // Generation 1 starts and times out.
        coordinator.switchCertificate(
            currentUrl = "https://first.gob.es/a",
            allowGlobalClientCertReset = true,
        ) { gen1Events += it }
        val gen1Callback = clearer.takeFirst()
        scheduler.triggerTimeout(0)
        assertEquals(listOf(HotCertSwitchResult.TIMED_OUT), gen1Events.map { it.result })

        // Late callback while coordinator is idle must be ignored.
        gen1Callback.invoke()
        assertEquals(0, cleanerCalls)
        assertEquals(1, gen1Events.size)
        assertFalse(coordinator.isBusy.value)

        // Generation 2 starts; another late gen1 callback must not touch gen2 or cleaner.
        coordinator.switchCertificate(
            currentUrl = "https://second.gob.es/b",
            allowGlobalClientCertReset = true,
        ) { gen2Events += it }
        assertTrue(coordinator.isBusy.value)
        gen1Callback.invoke()
        assertTrue(coordinator.isBusy.value)
        assertEquals(0, cleanerCalls)
        assertTrue(gen2Events.isEmpty())

        // Generation 2 completes normally.
        clearer.completeNext()
        assertFalse(coordinator.isBusy.value)
        assertEquals(1, cleanerCalls)
        assertEquals(1, gen2Events.size)
        assertEquals("https://second.gob.es", gen2Events.single().origin)
        assertEquals(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION, gen2Events.single().result)
    }

    @Test
    fun originOnlySanitizationStripsPathQueryFragmentAndNeverLeaksPii() {
        val seenUris = mutableListOf<URI>()
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = { it() },
            hostSiteDataCleaner = { uri ->
                seenUris += uri
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
            timeoutScheduler = FakeTimeoutScheduler(),
        )
        var nonDefaultPortEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate(
            currentUrl = "  HTTPS://Sede.Gob.ES:8443/Carpeta/auth?token=secret123&dni=12345678A#frag  ",
            allowGlobalClientCertReset = true,
        ) { nonDefaultPortEvent = it }

        assertNotNull(nonDefaultPortEvent)
        assertEquals(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION, nonDefaultPortEvent!!.result)
        assertEquals("sede.gob.es", nonDefaultPortEvent!!.host)
        assertEquals("https://sede.gob.es:8443", nonDefaultPortEvent!!.origin)
        assertFalse(nonDefaultPortEvent.toString().contains("secret123"))
        assertFalse(nonDefaultPortEvent.toString().contains("12345678A"))
        assertFalse(nonDefaultPortEvent.toString().contains("frag"))
        assertEquals(URI("https://sede.gob.es:8443/Carpeta/auth"), seenUris.single())

        var defaultPortEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate(
            currentUrl = "https://Sede.Gob.ES:443/Carpeta?code=topsecret#section",
            allowGlobalClientCertReset = true,
        ) { defaultPortEvent = it }

        assertEquals("https://sede.gob.es", defaultPortEvent!!.origin)
        assertFalse(defaultPortEvent.toString().contains("topsecret"))
    }

    @Test
    fun singleFlightGuardRejectsRapidDoubleTapsWithBusyAndLinearizesRelease() {
        val clearer = ManualCertClearer()
        val scheduler = FakeTimeoutScheduler()
        var cleanerCalls = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = clearer,
            hostSiteDataCleaner = {
                cleanerCalls += 1
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
            timeoutScheduler = scheduler,
        )
        val firstEvents = mutableListOf<HotCertSwitchEvent>()
        val secondEvents = mutableListOf<HotCertSwitchEvent>()
        var busyDuringCallback: Boolean? = null
        var lastEventDuringCallback: HotCertSwitchEvent? = null

        coordinator.switchCertificate(
            currentUrl = "https://sede.seg-social.gob.es/wps/portal?secret=1",
            allowGlobalClientCertReset = true,
        ) { event ->
            busyDuringCallback = coordinator.isBusy.value
            lastEventDuringCallback = coordinator.lastEvent.value
            firstEvents += event
        }
        assertTrue(coordinator.isBusy.value)

        coordinator.switchCertificate(
            currentUrl = "https://sede.seg-social.gob.es/wps/portal?secret=2",
            allowGlobalClientCertReset = true,
        ) { secondEvents += it }

        assertEquals(1, clearer.pendingCount())
        assertEquals(0, cleanerCalls)
        assertEquals(HotCertSwitchResult.BUSY, secondEvents.single().result)
        assertEquals("https://sede.seg-social.gob.es", secondEvents.single().origin)
        assertFalse(secondEvents.single().toString().contains("secret"))

        clearer.completeNext()

        assertEquals(false, busyDuringCallback)
        assertEquals(firstEvents.single(), lastEventDuringCallback)
        assertFalse(coordinator.isBusy.value)
        assertEquals(1, cleanerCalls)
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
            timeoutScheduler = FakeTimeoutScheduler(),
        )
        val results = mutableListOf<HotCertSwitchResult>()

        coordinator.switchCertificate(
            currentUrl = "https://sede.gob.es/tramite",
            allowGlobalClientCertReset = true,
        ) { results += it.result }
        assertNotNull(capturedCallback)

        capturedCallback!!.invoke()
        capturedCallback!!.invoke()

        assertEquals(1, cleanerCalls)
        assertEquals(listOf(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION), results)
        assertFalse(coordinator.isBusy.value)
    }

    @Test
    fun nonHttpsAndMalformedUrlsAreRejectedWithoutLeakingRawInput() {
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
            timeoutScheduler = FakeTimeoutScheduler(),
        )

        val invalidUrls = listOf(
            null,
            "",
            "   ",
            "http://sede.agenciatributaria.gob.es/?token=leak",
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
            coordinator.switchCertificate(candidate, allowGlobalClientCertReset = true) { received += it }
            val event = received.single()
            assertEquals("Expected INVALID_URL for <$candidate>", HotCertSwitchResult.INVALID_URL, event.result)
            assertNull(event.host)
            assertNull(event.origin)
            assertFalse("Coordinator must stay idle after INVALID_URL", coordinator.isBusy.value)
        }

        assertEquals(0, certClearCalls)
        assertEquals(0, siteClearCalls)
    }

    @Test
    fun recoversCleanlyFromClearerErrorsWithSanitizedFailureReasons() {
        var certShouldThrow = true
        var cleanerMode = 0
        val coordinator = HotCertSwitchCoordinator(
            certPreferenceClearer = { onCleared ->
                if (certShouldThrow) throw IllegalStateException("secret-token-in-error") else onCleared()
            },
            hostSiteDataCleaner = {
                when (cleanerMode) {
                    0 -> throw RuntimeException("cookie-pii-in-error")
                    1 -> SiteClearResult.FAILED
                    else -> SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
                }
            },
            timeoutScheduler = FakeTimeoutScheduler(),
        )

        var certErrorEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal", allowGlobalClientCertReset = true) {
            certErrorEvent = it
        }
        assertEquals(HotCertSwitchResult.FAILED, certErrorEvent!!.result)
        assertEquals(HotCertSwitchFailureReason.CERT_PREFERENCE_CLEAR_ERROR, certErrorEvent!!.failureReason)
        assertFalse(certErrorEvent.toString().contains("secret-token-in-error"))
        assertFalse(coordinator.isBusy.value)

        certShouldThrow = false
        var cleanerErrorEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal", allowGlobalClientCertReset = true) {
            cleanerErrorEvent = it
        }
        assertEquals(HotCertSwitchResult.FAILED, cleanerErrorEvent!!.result)
        assertEquals(HotCertSwitchFailureReason.SITE_DATA_CLEAR_ERROR, cleanerErrorEvent!!.failureReason)
        assertFalse(cleanerErrorEvent.toString().contains("cookie-pii-in-error"))
        assertFalse(coordinator.isBusy.value)

        cleanerMode = 1
        var failedResultEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal", allowGlobalClientCertReset = true) {
            failedResultEvent = it
        }
        assertEquals(HotCertSwitchResult.FAILED, failedResultEvent!!.result)
        assertEquals(SiteClearResult.FAILED, failedResultEvent!!.siteClearResult)
        assertEquals(HotCertSwitchFailureReason.SITE_DATA_CLEAR_FAILED, failedResultEvent!!.failureReason)
        assertFalse(coordinator.isBusy.value)

        cleanerMode = 2
        var recoveredEvent: HotCertSwitchEvent? = null
        coordinator.switchCertificate("https://sede.gob.es/portal", allowGlobalClientCertReset = true) {
            recoveredEvent = it
        }
        assertEquals(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION, recoveredEvent!!.result)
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
            timeoutScheduler = FakeTimeoutScheduler(),
        )

        var emitted: HotCertSwitchEvent? = null
        coordinator.switchCertificate(
            currentUrl = "https://sede.gob.es/tramite?token=secret",
            allowGlobalClientCertReset = true,
        ) {
            timeline += "switch_done:${it.result}"
            emitted = it
        }

        assertEquals(listOf("cert_clear"), timeline)
        clearer.completeNext()

        assertNotNull(emitted)
        assertEquals(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION, emitted!!.result)
        assertEquals("https://sede.gob.es", emitted!!.origin)
        assertEquals(
            listOf(
                "cert_clear",
                "deleteOrigin:https://sede.gob.es",
                "setCookie:https://sede.gob.es/tramite:" +
                    "JSESSIONID=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure",
                "flush",
                "switch_done:PARTIAL_CLEAR_REQUIRES_FRESH_SESSION",
            ),
            timeline,
        )
    }

    @Test
    fun partialResetMessagingIsHonestAndNeverPromisesAppRestartIsolation() {
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("es-ES"),
            Locale.forLanguageTag("ca-ES"),
            Locale.forLanguageTag("eu-ES"),
            Locale.forLanguageTag("gl-ES"),
            Locale.forLanguageTag("ru-RU"),
            Locale.forLanguageTag("fr-FR"),
        )
        val forbiddenRestartTerms = listOf("restart", "reinicia", "berrabiarazi", "перезапуст")
        val partialEvent = HotCertSwitchEvent(
            result = HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION,
            host = "sede.gob.es",
            origin = "https://sede.gob.es",
            siteClearResult = SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
        )
        assertFalse(partialEvent.isFullIsolationConfirmed)
        assertTrue(HotCertSwitchEvent(HotCertSwitchResult.READY_FOR_RELOAD).isFullIsolationConfirmed)

        for (locale in locales) {
            val message = strings(locale).getString(HotCertSwitchCoordinator.notice(partialEvent.result))
            assertTrue("Expected non-blank partial notice for $locale", message.isNotBlank())
            for (term in forbiddenRestartTerms) {
                assertFalse(
                    "Partial notice for $locale must not advise app restart ('$term'): $message",
                    message.contains(term, ignoreCase = true),
                )
            }
        }

        val englishPartial = strings(Locale.ENGLISH).getString(
            HotCertSwitchCoordinator.notice(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION),
        )
        assertTrue(englishPartial.contains("in-memory", ignoreCase = true))
        assertTrue(englishPartial.contains("session state", ignoreCase = true))
        assertTrue(englishPartial.contains("persistent cookies", ignoreCase = true))
        assertTrue(englishPartial.contains("not guaranteed", ignoreCase = true))

        for (result in HotCertSwitchResult.entries) {
            val msg = strings(Locale.ENGLISH).getString(HotCertSwitchCoordinator.notice(result))
            assertTrue("Expected non-blank notice for $result", msg.isNotBlank())
            assertFalse(
                "Notice for $result must not advise app restart: $msg",
                msg.contains("restart", ignoreCase = true),
            )
        }
    }

    @Test
    fun crossInstanceGlobalFlightSerializesAndBlocksOverlapDuringTimedOutHostClear() {
        val clearerA = ManualCertClearer()
        val schedulerA = FakeTimeoutScheduler()
        val enteredHostClear = CountDownLatch(1)
        val releaseHostClear = CountDownLatch(1)
        val hostClearFinished = CountDownLatch(1)
        val coordinatorA = HotCertSwitchCoordinator(
            certPreferenceClearer = clearerA,
            hostSiteDataCleaner = {
                enteredHostClear.countDown()
                releaseHostClear.await(5, TimeUnit.SECONDS)
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            },
            timeoutScheduler = schedulerA,
        )
        val coordinatorB = HotCertSwitchCoordinator(
            certPreferenceClearer = { it() },
            hostSiteDataCleaner = { SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE },
            timeoutScheduler = FakeTimeoutScheduler(),
        )

        val eventsA = mutableListOf<HotCertSwitchEvent>()
        coordinatorA.switchCertificate(
            currentUrl = "https://sede.gob.es/a",
            allowGlobalClientCertReset = true,
        ) { eventsA += it }

        // While Instance A is in CLEARING_CERTS, Instance B is rejected with BUSY.
        val busyBeforeHostClear = mutableListOf<HotCertSwitchEvent>()
        coordinatorB.switchCertificate(
            currentUrl = "https://sede.gob.es/b",
            allowGlobalClientCertReset = true,
        ) { busyBeforeHostClear += it }
        assertEquals(HotCertSwitchResult.BUSY, busyBeforeHostClear.single().result)

        // Move Instance A into CLEARING_HOST_DATA on a worker thread and pause at barrier.
        val worker = Thread {
            clearerA.completeNext()
            hostClearFinished.countDown()
        }
        worker.start()
        assertTrue(enteredHostClear.await(2, TimeUnit.SECONDS))

        // Timeout fires while host clear is still running: caller gets TIMED_OUT, but
        // process gate remains held until host clear settles so Instance B cannot overlap.
        schedulerA.triggerTimeout(0)
        assertEquals(listOf(HotCertSwitchResult.TIMED_OUT), eventsA.map { it.result })

        val busyDuringTimedOutClear = mutableListOf<HotCertSwitchEvent>()
        coordinatorB.switchCertificate(
            currentUrl = "https://sede.gob.es/b",
            allowGlobalClientCertReset = true,
        ) { busyDuringTimedOutClear += it }
        assertEquals(HotCertSwitchResult.BUSY, busyDuringTimedOutClear.single().result)

        // Release barrier so Instance A settles; Instance B can now run cleanly.
        releaseHostClear.countDown()
        assertTrue(hostClearFinished.await(2, TimeUnit.SECONDS))
        worker.join(2_000L)
        assertFalse(coordinatorA.isBusy.value)
        assertEquals(1, eventsA.size)

        val eventsB = mutableListOf<HotCertSwitchEvent>()
        coordinatorB.switchCertificate(
            currentUrl = "https://sede.gob.es/b",
            allowGlobalClientCertReset = true,
        ) { eventsB += it }
        assertEquals(
            listOf(HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION),
            eventsB.map { it.result },
        )
    }

    @Test
    fun resolvesLocalizedLabelsForFiveLanguagesAndSpanishFallback() {
        val key = R.string.v15_portal_switch
        val labels = listOf("es", "en", "ca", "gl", "eu").map { strings(Locale.forLanguageTag(it)).getString(key) }
        assertEquals("Cambiar certificado", labels.first())
        assertEquals("Switch certificate", labels[1])
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(labels.first(), strings(Locale.forLanguageTag("ru-RU")).getString(key))
    }

    private class FakeTimeoutScheduler : HotCertSwitchTimeoutScheduler {
        private val scheduled = mutableListOf<() -> Unit>()
        var scheduledCount: Int = 0
            private set
        var cancelledCount: Int = 0
            private set
        var lastTimeoutMs: Long? = null
            private set

        override fun schedule(timeoutMs: Long, onTimeout: () -> Unit): () -> Unit {
            scheduledCount += 1
            lastTimeoutMs = timeoutMs
            scheduled += onTimeout
            return { cancelledCount += 1 }
        }

        fun triggerTimeout(index: Int) {
            scheduled[index].invoke()
        }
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

        fun takeFirst(): () -> Unit = pending.removeFirst()

        fun completeNext() {
            pending.removeFirst().invoke()
        }

        fun completeLast() {
            pending.removeLast().invoke()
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
