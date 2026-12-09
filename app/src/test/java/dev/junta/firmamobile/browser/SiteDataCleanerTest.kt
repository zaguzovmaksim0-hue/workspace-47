package dev.junta.firmamobile.browser

import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDataCleanerTest {
    @Test
    fun currentSiteNeverFallsBackToGlobalDeletionWhenCookieInfoIsUnavailable() {
        val cookies = FakeCookieStore()
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)

        val result = cleaner.clearOrigin(
            URI("https://tramita.unizar.es/private/path?ticket=redacted"),
            capabilities(getCookieInfo = false),
        )

        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
        assertEquals(listOf("https://tramita.unizar.es"), storage.deletedOrigins)
        assertEquals(0, storage.deleteAllCalls)
        assertEquals(0, cookies.removeAllCalls)
        assertTrue(cookies.infoUrls.isEmpty())
        assertTrue(cookies.writes.isEmpty())
    }

    @Test
    fun configuredSessionExpiresOnlyCookiesAtTheirMatchingDomainAndPath() {
        val secretOne = "secret-one"
        val secretTwo = "secret-two"
        val cookies = FakeCookieStore(
            cookieInfo = listOf(
                "SESSION=$secretOne; Domain=tramita.unizar.es; Path=/private; Secure; HttpOnly",
                "PREF=$secretTwo; Path=/; SameSite=Lax",
            ),
        )
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)

        val result = cleaner.clearSessionOrigin(
            URI("https://tramita.unizar.es/private/path?ticket=redacted#fragment"),
            capabilities(getCookieInfo = true),
        )

        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
        assertEquals(listOf("https://tramita.unizar.es"), storage.deletedOrigins)
        assertEquals(
            listOf("https://tramita.unizar.es/private/path"),
            cookies.infoUrls,
        )
        assertEquals(2, cookies.writes.size)
        val expiryHeaders = cookies.writes.map { it.second }
        assertTrue(expiryHeaders.any { it.startsWith("SESSION=;") && "Domain=tramita.unizar.es" in it && "Path=/private" in it })
        assertTrue(expiryHeaders.any { it.startsWith("PREF=;") && "Path=/" in it })
        assertTrue(expiryHeaders.all { "Max-Age=0" in it && "Expires=Thu, 01 Jan 1970 00:00:00 GMT" in it })
        assertTrue(expiryHeaders.none { secretOne in it || secretTwo in it })
        assertEquals(1, cookies.flushCalls)
        assertEquals(0, cookies.removeAllCalls)
        assertEquals(0, storage.deleteAllCalls)
    }

    @Test
    fun emptyUrlCookieListCannotProveCookiesAtOtherPathsAreGone() {
        val cookies = FakeCookieStore(cookieInfo = emptyList())
        val cleaner = testCleaner(cookies, FakeSiteWebStorage())
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            cleaner.clearSessionOrigin(URI("https://example.org/"), capabilities(true)))
        assertTrue(cookies.writes.isEmpty())
        assertEquals(0, cookies.removeAllCalls)
    }

    @Test
    fun parentDomainCookiesAreNotExpired() {
        val cookies = FakeCookieStore(
            cookieInfo = listOf("SESSION=secret; Domain=unizar.es; Path=/"),
        )
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)

        val result = cleaner.clearSessionOrigin(
            URI("https://tramita.unizar.es/private"),
            capabilities(getCookieInfo = true),
        )

        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
        assertTrue(cookies.writes.isEmpty())
        assertEquals(0, cookies.flushCalls)
        assertEquals(0, cookies.removeAllCalls)
    }

    @Test
    fun parentDomainCookieDoesNotPreventExpiringExactHostCookies() {
        val cookies = FakeCookieStore(
            cookieInfo = listOf(
                "SSO=shared; Domain=.unizar.es; Path=/; Secure",
                "SESSION=local; Path=/private; Secure; HttpOnly",
                "PREF=local; Domain=.tramita.unizar.es; Path=/",
            ),
        )
        val storage = FakeSiteWebStorage()

        val result = testCleaner(cookies, storage).clearSessionOrigin(
            URI("https://tramita.unizar.es/private"),
            capabilities(getCookieInfo = true),
        )

        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
        assertEquals(listOf("https://tramita.unizar.es"), storage.deletedOrigins)
        assertEquals(
            listOf(
                "SESSION=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/private; Secure",
                "PREF=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Domain=tramita.unizar.es",
            ),
            cookies.writes.map { it.second },
        )
        assertEquals(1, cookies.flushCalls)
        assertEquals(0, cookies.removeAllCalls)
        assertEquals(0, cookies.removeSessionCalls)
        assertEquals(0, storage.deleteAllCalls)
    }

    @Test
    fun invalidOriginOrStorageFailureFailsWithoutCookieOrGlobalOperations() {
        val cookies = FakeCookieStore()
        val invalidStorage = FakeSiteWebStorage(failDeleteOrigin = true)
        val cleaner = testCleaner(cookies, invalidStorage)

        assertEquals(
            SiteClearResult.FAILED,
            cleaner.clearOrigin(URI("http://tramita.unizar.es/private"), capabilities(true)),
        )
        assertEquals(
            SiteClearResult.FAILED,
            cleaner.clearOrigin(URI("https://tramita.unizar.es/private"), capabilities(true)),
        )
        assertTrue(cookies.infoUrls.isEmpty())
        assertTrue(cookies.writes.isEmpty())
        assertEquals(0, cookies.removeAllCalls)
        assertEquals(0, invalidStorage.deleteAllCalls)
    }

    @Test
    fun carneJovenSessionClearCoversBothPortalAndSharedAuthenticationOrigins() {
        val cookies = FakeCookieStore()
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        val profile = checkNotNull(
            dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
                .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")),
        )
        var callback: SiteClearResult? = null

        cleaner.clearProfileSession(profile, capabilities(getCookieInfo = false)) { callback = it }

        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, callback)
        assertEquals(0, cookies.removeSessionCalls)
        assertEquals(0, cookies.removeAllCalls)
        assertEquals(
            setOf(
                "https://ws104.juntadeandalucia.es",
                "https://ws235.juntadeandalucia.es",
            ),
            storage.deletedOrigins.toSet(),
        )
    }

    @Test
    fun veaSessionClearIncludesObservedWs235ContinuationAndReturnOrigins() {
        val cookies = FakeCookieStore()
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        val profile = checkNotNull(
            dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
                .profile(dev.junta.firmamobile.profile.ProfileId("junta-andalucia-vea-peg")),
        )
        var callback: SiteClearResult? = null

        cleaner.clearProfileSession(profile, capabilities(getCookieInfo = false)) { callback = it }

        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, callback)
        assertEquals(0, cookies.removeSessionCalls)
        assertEquals(0, cookies.removeAllCalls)
        val cleared = storage.deletedOrigins.toSet()
        assertTrue("https://veaja.cloud.juntadeandalucia.es" in cleared)
        assertTrue("https://api-veaja.cloud.juntadeandalucia.es" in cleared)
        assertTrue("https://ws235.juntadeandalucia.es" in cleared)
        for (index in 1..6) {
            assertTrue("https://ws235-$index.juntadeandalucia.es" in cleared)
        }
    }

    @Test
    fun profileSessionDoesNotClaimSuccessForPersistentCookieAtUnobservedPath() {
        var persistentAuth = true
        val cookies = object : WebCookieStore {
            override fun getCookie(url: String): String? = if (persistentAuth) "AUTH=synthetic" else null
            override fun getCookieInfo(url: String): List<String> =
                if (URI(url).path.startsWith("/auth")) listOf("AUTH=synthetic; Path=/auth; Max-Age=86400") else emptyList()
            override fun setCookie(url: String, value: String) { if (value.startsWith("AUTH=")) persistentAuth = false }
            override fun flush() = Unit
            override fun removeSessionCookies(callback: (Boolean) -> Unit) { callback(false) }
            override fun removeAllCookies(callback: (Boolean) -> Unit) { error("Must not broaden cleanup") }
        }
        val profile = checkNotNull(dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
            .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")))
        var result: SiteClearResult? = null
        testCleaner(cookies, FakeSiteWebStorage()).clearProfileSession(profile, capabilities(true)) { result = it }
        assertTrue(persistentAuth)
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
    }

    @Test
    fun onlyExplicitLogoutMayClearGlobalSessionCookies() {
        val profile = checkNotNull(dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
            .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")))
        val cookies = FakeCookieStore()
        val cleaner = testCleaner(cookies, FakeSiteWebStorage())
        cleaner.clearProfileSession(profile, capabilities(false)) { }
        assertEquals(0, cookies.removeSessionCalls)
        cleaner.clearProfileSession(profile, capabilities(false), clearAllSessionCookies = true) { }
        assertEquals(1, cookies.removeSessionCalls)
        assertEquals(0, cookies.removeAllCalls)
    }

    @Test
    fun profileStorageFailureIsNotDowngradedToPartialSuccess() {
        val profile = checkNotNull(dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
            .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")))
        var result: SiteClearResult? = null
        testCleaner(FakeCookieStore(), FakeSiteWebStorage(failDeleteOrigin = true))
            .clearProfileSession(profile, capabilities(false)) { result = it }
        assertEquals(SiteClearResult.FAILED, result)
    }

    @Test
    fun legacyNoCookiesIsCompletedButDoesNotConfirmAllWebsiteStorage() {
        val cookies = FakeCookieStore(removeAllResult = false)
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        var callback: GlobalSiteClearResult? = null

        cleaner.clearAllWithResult { callback = it }

        assertEquals(1, cookies.removeAllCalls)
        assertEquals(1, storage.deleteAllCalls)
        assertEquals(0, cookies.flushCalls)
        assertEquals(GlobalSiteClearResult.PARTIAL, callback)
    }

    @Test
    fun globalDeletionStillFailsWhenWebStorageClearThrows() {
        val cookies = FakeCookieStore(removeAllResult = false)
        val storage = FakeSiteWebStorage(failDeleteAll = true)
        val cleaner = testCleaner(cookies, storage)
        var callback: Boolean? = null

        cleaner.clearAllConfirmed { callback = it }

        assertEquals(1, storage.deleteAllCalls)
        assertEquals(1, cookies.removeAllCalls)
        assertEquals(0, cookies.flushCalls)
        assertEquals(false, callback)
    }

    @Test
    fun globalDeletionStillFailsWhenRemovedCookieFlushThrows() {
        val cookies = FakeCookieStore(removeAllResult = true, failFlush = true)
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        var callback: Boolean? = null

        cleaner.clearAllConfirmed { callback = it }

        assertEquals(1, storage.deleteAllCalls)
        assertEquals(1, cookies.removeAllCalls)
        assertEquals(1, cookies.flushCalls)
        assertEquals(false, callback)
    }

    @Test
    fun globalDeletionStillFailsWhenCookieRemovalCannotStart() {
        val cookies = FakeCookieStore(failRemoveAll = true)
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        var callback: Boolean? = null

        cleaner.clearAllConfirmed { callback = it }

        assertEquals(1, storage.deleteAllCalls)
        assertEquals(1, cookies.removeAllCalls)
        assertEquals(0, cookies.flushCalls)
        assertEquals(false, callback)
    }

    @Test
    fun legacyFlushStillDoesNotConfirmAllWebsiteStorage() {
        val cookies = FakeCookieStore(removeAllResult = true)
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        var callback: GlobalSiteClearResult? = null

        cleaner.clearAllWithResult { callback = it }

        assertEquals(1, cookies.removeAllCalls)
        assertEquals(1, storage.deleteAllCalls)
        assertEquals(1, cookies.flushCalls)
        assertEquals(GlobalSiteClearResult.PARTIAL, callback)
    }

    @Test
    fun fullDeletionIsConfirmedOnlyByTheProviderCallbackAndExactlyOnce() {
        var completion: (() -> Unit)? = null
        val storage = FakeSiteWebStorage(modernDelete = { done -> completion = done; true })
        val cookies = FakeCookieStore()
        val outcomes = mutableListOf<GlobalSiteClearResult>()
        testCleaner(cookies, storage).clearAllWithResult { outcomes += it }
        assertTrue(outcomes.isEmpty())
        checkNotNull(completion).invoke()
        checkNotNull(completion).invoke()
        assertEquals(listOf(GlobalSiteClearResult.CONFIRMED), outcomes)
        assertEquals(1, storage.modernSignals)
        assertEquals(0, storage.deleteAllCalls)
        assertEquals(0, cookies.removeAllCalls)
    }

    @Test
    fun supportedApiErrorIsNotReportedAsLegacyOrConfirmed() {
        val storage = FakeSiteWebStorage(modernDelete = { error("provider unavailable") })
        val outcomes = mutableListOf<GlobalSiteClearResult>()
        testCleaner(FakeCookieStore(), storage).clearAllWithResult { outcomes += it }
        assertEquals(listOf(GlobalSiteClearResult.FAILED), outcomes)
        assertEquals(0, storage.deleteAllCalls)
    }

    @Test
    fun seededCompletionOrderCannotMixIndependentRequests() {
        val callbacks = mutableListOf<() -> Unit>()
        val storage = FakeSiteWebStorage(modernDelete = { done -> callbacks += done; true })
        val cleaner = testCleaner(FakeCookieStore(), storage)
        val results = Array(25) { mutableListOf<Boolean>() }
        results.forEach { bucket -> cleaner.clearAllConfirmed { bucket += it } }
        for (index in results.indices.shuffled(Random(20261207))) {
            assertTrue(results[index].isEmpty())
            callbacks[index]()
            callbacks[index]()
            assertEquals(listOf(true), results[index])
        }
    }

    @Test
    fun bareHttpsOriginClearsExactlyItsOwnStorage() {
        val storage = FakeSiteWebStorage()
        val cookies = FakeCookieStore()
        val cleaner = testCleaner(cookies, storage)
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            cleaner.clearOrigin(URI("https://sede.example:8443"), capabilities(true)))
        assertEquals(listOf("https://sede.example:8443"), storage.deletedOrigins)
        assertTrue(cookies.writes.isEmpty())
    }

    @Test
    fun seededOriginOnlyAndSlashFormsChooseTheSameStorageBucket() {
        val rng = Random(0x470a02)
        repeat(600) {
            val host = "s" + rng.nextInt(100_000) + ".example.es"
            val port = if (rng.nextBoolean()) 443 else rng.nextInt(1, 65536)
            val authority = if (port == 443 && rng.nextBoolean()) host else "$host:$port"
            val canonical = if (port == 443) "https://$host" else "https://$host:$port"
            val suffix = listOf("", "?record=42", "#fragment").random(rng)
            val storage = FakeSiteWebStorage()
            val cookies = FakeCookieStore()
            val cleaner = testCleaner(cookies, storage)
            for (path in listOf("", "/")) {
                val address = URI("https://$authority$path$suffix")
                assertEquals(address.toString(), SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                    cleaner.clearOrigin(address, capabilities(rng.nextBoolean())))
            }
            assertEquals(listOf(canonical, canonical), storage.deletedOrigins)
            assertEquals(0, storage.deleteAllCalls)
            assertTrue(cookies.infoUrls.isEmpty())
            assertTrue(cookies.writes.isEmpty())
        }
    }

    @Test
    fun exactStorageClearNormalizesDefaultPortAndPreservesNonDefaultPorts() {
        val cookies = FakeCookieStore(cookieInfo = listOf("AUTH=secret; Path=/"))
        val storage = FakeSiteWebStorage()
        val cleaner = testCleaner(cookies, storage)
        val host = "sede.example"
        for (port in listOf("", ":443", ":8443", ":4443", ":1", ":65535")) {
            assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                cleaner.clearOrigin(URI("https://$host$port/private?ticket=redacted#fragment"), capabilities(true)))
        }
        assertEquals(listOf("https://$host", "https://$host", "https://$host:8443",
            "https://$host:4443", "https://$host:1", "https://$host:65535"), storage.deletedOrigins)
        for (port in listOf(":", ":0", ":-1", ":65536", ":999999999999", ":abc")) {
            assertEquals(SiteClearResult.FAILED, cleaner.clearOrigin(URI("https://$host$port/x"), capabilities(true)))
        }
        assertEquals(6, storage.deletedOrigins.size)
        assertEquals(SiteClearResult.FAILED, cleaner.clearSessionOrigin(URI("https://$host:8443/x"), capabilities(true)))
        assertEquals(6, storage.deletedOrigins.size)
        assertEquals(SiteClearResult.FAILED,
            testCleaner(cookies, FakeSiteWebStorage(failDeleteOrigin = true))
                .clearOrigin(URI("https://$host:8443/x"), capabilities(true)))
        assertTrue(cookies.infoUrls.isEmpty())
        assertTrue(cookies.writes.isEmpty())
        assertEquals(0, cookies.flushCalls)
        assertEquals(0, cookies.removeSessionCalls)
        assertEquals(0, cookies.removeAllCalls)
        assertEquals(0, storage.modernSignals)
        assertEquals(0, storage.deleteAllCalls)
    }

    @Test
    fun seededExactOriginClearNeverTouchesSiblingDomainsPortsOrGlobalData() {
        val random = Random(20261207)
        repeat(24) {
            val host = "s" + random.nextInt(10_000) + ".sede.example"
            val storage = FakeSiteWebStorage(modernDelete = { error("would broaden exact origin") })
            val cookies = FakeCookieStore(cookieInfo = listOf("key=value; Path=/", "wide=value; Domain=.sede.example"))
            val cleaner = testCleaner(cookies, storage)
            val result = cleaner.clearOrigin(URI("https://$host:443/x?token=omit"), capabilities(random.nextBoolean()))
            assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
            assertEquals(listOf("https://$host"), storage.deletedOrigins)
            val port = random.nextInt(1, 65536).let { if (it == 443) 8443 else it }
            assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                cleaner.clearOrigin(URI("https://$host:$port/x?token=omit"), capabilities(random.nextBoolean())))
            val invalidPort = if (random.nextBoolean()) 0 else random.nextInt(65536, 1000000)
            assertEquals(SiteClearResult.FAILED,
                cleaner.clearOrigin(URI("https://$host:$invalidPort/x"), capabilities(true)))
            assertEquals(listOf("https://$host", "https://$host:$port"), storage.deletedOrigins)
            assertEquals(0, storage.modernSignals)
            assertEquals(0, storage.deleteAllCalls)
            assertTrue(cookies.infoUrls.isEmpty())
            assertTrue(cookies.writes.isEmpty())
            assertEquals(0, cookies.removeSessionCalls)
            assertEquals(0, cookies.removeAllCalls)
        }
    }

    @Test
    fun legacyOutcomeMapsToUnconfirmedEvenWhenAllCookieOperationsComplete() {
        val results = mutableListOf<Boolean>()
        val storage = FakeSiteWebStorage()
        val cookies = FakeCookieStore(removeAllResult = true)
        testCleaner(cookies, storage).clearAllConfirmed { results += it }
        assertEquals(listOf(false), results)
        assertEquals(1, cookies.flushCalls)
    }

    @Test
    fun lostModernCallbackTimesOutAndLateSuccessCannotReplaceIt() {
        val timer = FakeTimeoutScheduler()
        var provider: (() -> Unit)? = null
        val storage = FakeSiteWebStorage(modernDelete = { provider = it; true })
        val results = mutableListOf<GlobalSiteClearResult>()
        testCleaner(FakeCookieStore(), storage, timer).clearAllWithResult { results += it }
        assertTrue(results.isEmpty())
        timer.tasks.single().fire()
        checkNotNull(provider).invoke()
        checkNotNull(provider).invoke()
        assertEquals(listOf(GlobalSiteClearResult.TIMED_OUT), results)
        assertTrue(timer.tasks.single().cancelled)
    }

    @Test
    fun legacyCookieCompletionCancelsTimeoutAndCannotFlushTwice() {
        val timer = FakeTimeoutScheduler()
        var provider: ((Boolean) -> Unit)? = null
        val cookies = FakeCookieStore(deferAll = { provider = it })
        val results = mutableListOf<GlobalSiteClearResult>()
        testCleaner(cookies, FakeSiteWebStorage(), timer).clearAllWithResult { results += it }
        checkNotNull(provider).invoke(true)
        checkNotNull(provider).invoke(true)
        timer.tasks.single().fire()
        assertEquals(listOf(GlobalSiteClearResult.PARTIAL), results)
        assertEquals(1, cookies.flushCalls)
        assertTrue(timer.tasks.single().cancelled)
    }

    @Test
    fun lostSessionCookieCallbackReportsUnconfirmedAndIgnoresLateFlush() {
        val timer = FakeTimeoutScheduler()
        var provider: ((Boolean) -> Unit)? = null
        val cookies = FakeCookieStore(deferSession = { provider = it })
        val profile = checkNotNull(dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
            .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")))
        val results = mutableListOf<SiteClearResult>()
        testCleaner(cookies, FakeSiteWebStorage(), timer)
            .clearProfileSession(profile, capabilities(false), clearAllSessionCookies = true) { results += it }
        timer.tasks.single().fire()
        checkNotNull(provider).invoke(true)
        assertEquals(listOf(SiteClearResult.FAILED), results)
        assertEquals(0, cookies.flushCalls)
    }

    @Test
    fun seededOverlappingTimeoutsAndCallbacksHaveIndependentFirstTerminalOutcome() {
        val random = Random(202612071)
        repeat(30) {
            val timer = FakeTimeoutScheduler()
            val callbacks = mutableListOf<() -> Unit>()
            val modern = random.nextBoolean()
            val storage = FakeSiteWebStorage(modernDelete = { done ->
                if (modern) callbacks += done
                modern
            })
            val cookies = FakeCookieStore(deferAll = { done -> callbacks += { done(true) } })
            val cleaner = testCleaner(cookies, storage, timer)
            val outcomes = List(12) { mutableListOf<GlobalSiteClearResult>() }
            outcomes.forEach { bucket -> cleaner.clearAllWithResult { bucket += it } }
            val first = MutableList<GlobalSiteClearResult?>(outcomes.size) { null }
            val events = outcomes.indices.flatMap { index ->
                listOf(index to true, index to true, index to false)
            }.shuffled(random)
            for ((index, providerWins) in events) {
                val expected = if (providerWins) {
                    if (modern) GlobalSiteClearResult.CONFIRMED else GlobalSiteClearResult.PARTIAL
                } else GlobalSiteClearResult.TIMED_OUT
                if (first[index] == null) first[index] = expected
                if (providerWins) callbacks[index]() else timer.tasks[index].fire()
                assertEquals(listOf(first[index]), outcomes[index])
            }
            assertTrue(timer.tasks.all { it.cancelled })
            assertEquals(if (modern) 0 else first.count { it == GlobalSiteClearResult.PARTIAL }, cookies.flushCalls)
        }
    }

    @Test
    fun compatibilityPurgeDoesNotReleaseEarlyOrFlushDuplicateCallbacks() {
        val timer = FakeTimeoutScheduler()
        var provider: ((Boolean) -> Unit)? = null
        val cookies = FakeCookieStore(deferAll = { provider = it })
        val results = mutableListOf<Boolean>()
        testCleaner(cookies, FakeSiteWebStorage(), timer).compatibility.clearCompatibilityCookies { results += it }
        assertTrue(results.isEmpty())
        assertTrue(timer.tasks.isEmpty())
        checkNotNull(provider).invoke(false)
        checkNotNull(provider).invoke(true)
        assertEquals(listOf(true), results)
        assertEquals(1, cookies.flushCalls)
    }

    @Test
    fun compatibilityPurgeRequiresVerifiedEmptyJar() {
        for (remaining in listOf(true, null)) {
            val cookies = FakeCookieStore(jarHasCookies = remaining)
            val results = mutableListOf<Boolean>()
            testCleaner(cookies, FakeSiteWebStorage()).compatibility.clearCompatibilityCookies { results += it }
            assertEquals(listOf(false), results)
            assertEquals(1, cookies.flushCalls)
        }
    }

    @Test
    fun profileCleanupInTransactionWaitsForActualProviderCompletion() {
        val timer = FakeTimeoutScheduler()
        var provider: ((Boolean) -> Unit)? = null
        val cookies = FakeCookieStore(deferSession = { provider = it })
        val profile = checkNotNull(dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
            .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")))
        val results = mutableListOf<SiteClearResult>()
        testCleaner(cookies, FakeSiteWebStorage(), timer)
            .compatibility.clearProfileSessionInTransaction(profile, capabilities(false)) { results += it }
        assertTrue(timer.tasks.isEmpty())
        assertTrue(results.isEmpty())
        checkNotNull(provider).invoke(false)
        checkNotNull(provider).invoke(true)
        assertEquals(listOf(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE), results)
        assertEquals(1, cookies.flushCalls)
    }

    @Test
    fun alreadyPurgedGlobalClearRequiresProviderConfirmationAndNeverPurgesAgainOnLegacy() {
        val random = Random(202612082)
        repeat(30) {
            val modern = random.nextBoolean()
            var provider: (() -> Unit)? = null
            val storage = FakeSiteWebStorage(modernDelete = { provider = it; modern })
            val cookies = FakeCookieStore()
            val timer = FakeTimeoutScheduler()
            val results = mutableListOf<Boolean>()
            testCleaner(cookies, storage, timer).compatibility.clearAfterCompatibilityPurge { results += it }
            if (modern) {
                assertTrue(results.isEmpty())
                checkNotNull(provider).invoke()
            }
            assertEquals(listOf(modern), results)
            assertEquals(if (modern) 0 else 1, storage.deleteAllCalls)
            assertEquals(0, cookies.removeAllCalls)
            assertTrue(timer.tasks.isEmpty())
        }
    }

    private fun testCleaner(
        cookies: WebCookieStore,
        storage: SiteWebStorage,
        scheduler: SiteClearTimeoutScheduler = FakeTimeoutScheduler(),
    ) = SiteDataCleaner(cookies, storage, scheduler)

    private class FakeTimeoutScheduler : SiteClearTimeoutScheduler {
        class Task(private val callback: () -> Unit) {
            var cancelled = false
            // Deliberately allow an already queued timer to race cancellation.
            fun fire() = callback()
        }

        val tasks = mutableListOf<Task>()

        override fun schedule(onTimeout: () -> Unit): () -> Unit {
            val task = Task(onTimeout)
            tasks += task
            return { task.cancelled = true }
        }
    }

    private fun capabilities(getCookieInfo: Boolean) = WebViewProfileCapabilities(
        providerPackage = "test.webview",
        providerVersion = "1",
        multiProfile = false,
        getCookieInfo = getCookieInfo,
        webMessageListener = true,
        documentStartScript = true,
    )

    private class FakeSiteWebStorage(
        private val failDeleteOrigin: Boolean = false,
        private val failDeleteAll: Boolean = false,
        private val modernDelete: ((() -> Unit) -> Boolean)? = null,
    ) : SiteWebStorage {
        var modernSignals = 0

        override fun deleteBrowsingDataIfSupported(onComplete: () -> Unit): Boolean {
            modernSignals += 1
            return modernDelete?.invoke(onComplete) ?: false
        }

        val deletedOrigins = mutableListOf<String>()
        var deleteAllCalls = 0

        override fun deleteOrigin(origin: String) {
            if (failDeleteOrigin) error("storage unavailable")
            deletedOrigins += origin
        }

        override fun deleteAllData() {
            deleteAllCalls += 1
            if (failDeleteAll) error("storage unavailable")
        }
    }

    private class FakeCookieStore(
        private val cookieInfo: List<String> = emptyList(),
        private val removeAllResult: Boolean = true,
        private val failFlush: Boolean = false,
        private val failRemoveAll: Boolean = false,
        private val deferAll: (((Boolean) -> Unit) -> Unit)? = null,
        private val deferSession: (((Boolean) -> Unit) -> Unit)? = null,
        private val jarHasCookies: Boolean? = false,
    ) : WebCookieStore {
        val infoUrls = mutableListOf<String>()
        val writes = mutableListOf<Pair<String, String>>()
        var flushCalls = 0
        var removeSessionCalls = 0
        var removeAllCalls = 0

        override fun getCookie(url: String): String? = null

        override fun hasCookies(): Boolean? = jarHasCookies

        override fun getCookieInfo(url: String): List<String> {
            infoUrls += url
            return cookieInfo
        }

        override fun setCookie(url: String, value: String) {
            writes += url to value
        }

        override fun flush() {
            flushCalls += 1
            if (failFlush) error("flush unavailable")
        }

        override fun removeSessionCookies(callback: (Boolean) -> Unit) {
            removeSessionCalls += 1
            if (deferSession == null) callback(true) else deferSession.invoke(callback)
        }

        override fun removeAllCookies(callback: (Boolean) -> Unit) {
            removeAllCalls += 1
            if (failRemoveAll) error("cookie removal unavailable")
            if (deferAll == null) callback(removeAllResult) else deferAll.invoke(callback)
        }
    }
}
