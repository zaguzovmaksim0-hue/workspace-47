package dev.junta.firmamobile.browser

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDataCleanerTest {
    @Test
    fun currentSiteNeverFallsBackToGlobalDeletionWhenCookieInfoIsUnavailable() {
        val cookies = FakeCookieStore()
        val storage = FakeSiteWebStorage()
        val cleaner = SiteDataCleaner(cookies, storage)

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
    fun supportedCookieInfoExpiresOnlyNamesAtTheirExactDomainAndPath() {
        val secretOne = "secret-one"
        val secretTwo = "secret-two"
        val cookies = FakeCookieStore(
            cookieInfo = listOf(
                "SESSION=$secretOne; Domain=tramita.unizar.es; Path=/private; Secure; HttpOnly",
                "PREF=$secretTwo; Path=/; SameSite=Lax",
            ),
        )
        val storage = FakeSiteWebStorage()
        val cleaner = SiteDataCleaner(cookies, storage)

        val result = cleaner.clearOrigin(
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
        val cleaner = SiteDataCleaner(cookies, FakeSiteWebStorage())
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            cleaner.clearOrigin(URI("https://example.org/"), capabilities(true)))
        assertTrue(cookies.writes.isEmpty())
        assertEquals(0, cookies.removeAllCalls)
    }

    @Test
    fun parentDomainCookiesAreNotExpired() {
        val cookies = FakeCookieStore(
            cookieInfo = listOf("SESSION=secret; Domain=unizar.es; Path=/"),
        )
        val storage = FakeSiteWebStorage()
        val cleaner = SiteDataCleaner(cookies, storage)

        val result = cleaner.clearOrigin(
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

        val result = SiteDataCleaner(cookies, storage).clearOrigin(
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
        val cleaner = SiteDataCleaner(cookies, invalidStorage)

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
    fun clearOriginSupportsValidNonDefaultHttpsPortsWithoutTouchingDefaultPort() {
        for (port in listOf(443, 8443, 65_535)) {
            val cookies = FakeCookieStore()
            val storage = FakeSiteWebStorage()
            val cleaner = SiteDataCleaner(cookies, storage)
            val expectedOrigin = if (port == 443) "https://portal.example" else "https://portal.example:$port"

            val result = cleaner.clearOrigin(
                URI("https://portal.example:$port/private/page?q=1"),
                capabilities(getCookieInfo = true),
            )

            assertEquals("port=$port", SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
            assertEquals("port=$port", listOf(expectedOrigin), storage.deletedOrigins)
            assertEquals("port=$port", listOf("$expectedOrigin/private/page"), cookies.infoUrls)
        }
        val invalidCleaner = SiteDataCleaner(FakeCookieStore(), FakeSiteWebStorage())
        assertEquals(
            SiteClearResult.FAILED,
            invalidCleaner.clearOrigin(URI("https://portal.example:0/"), capabilities(true)),
        )
        assertEquals(
            SiteClearResult.FAILED,
            invalidCleaner.clearOrigin(URI("https://portal.example:65536/"), capabilities(true)),
        )
    }

    @Test
    fun carneJovenSessionClearCoversBothPortalAndSharedAuthenticationOrigins() {
        val cookies = FakeCookieStore()
        val storage = FakeSiteWebStorage()
        val cleaner = SiteDataCleaner(cookies, storage)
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
        val cleaner = SiteDataCleaner(cookies, storage)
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
        SiteDataCleaner(cookies, FakeSiteWebStorage()).clearProfileSession(profile, capabilities(true)) { result = it }
        assertTrue(persistentAuth)
        assertEquals(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, result)
    }

    @Test
    fun onlyExplicitLogoutMayClearGlobalSessionCookies() {
        val profile = checkNotNull(dev.junta.firmamobile.profile.BuiltInSiteProfiles.qaRegistry
            .profile(dev.junta.firmamobile.profile.ProfileId("carne-joven-andalucia")))
        val cookies = FakeCookieStore()
        val cleaner = SiteDataCleaner(cookies, FakeSiteWebStorage())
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
        SiteDataCleaner(FakeCookieStore(), FakeSiteWebStorage(failDeleteOrigin = true))
            .clearProfileSession(profile, capabilities(false)) { result = it }
        assertEquals(SiteClearResult.FAILED, result)
    }

    @Test
    fun globalDeletionTreatsNoCookiesRemovedAsSuccessfulCompletion() {
        val cookies = FakeCookieStore(removeAllResult = false)
        val storage = FakeSiteWebStorage()
        val cleaner = SiteDataCleaner(cookies, storage)
        var callback: Boolean? = null

        cleaner.clearAllConfirmed { callback = it }

        assertEquals(1, cookies.removeAllCalls)
        assertEquals(1, storage.deleteAllCalls)
        assertEquals(0, cookies.flushCalls)
        assertEquals(true, callback)
    }

    @Test
    fun globalDeletionStillFailsWhenWebStorageClearThrows() {
        val cookies = FakeCookieStore(removeAllResult = false)
        val storage = FakeSiteWebStorage(failDeleteAll = true)
        val cleaner = SiteDataCleaner(cookies, storage)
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
        val cleaner = SiteDataCleaner(cookies, storage)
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
        val cleaner = SiteDataCleaner(cookies, storage)
        var callback: Boolean? = null

        cleaner.clearAllConfirmed { callback = it }

        assertEquals(1, storage.deleteAllCalls)
        assertEquals(1, cookies.removeAllCalls)
        assertEquals(0, cookies.flushCalls)
        assertEquals(false, callback)
    }

    @Test
    fun globalDeletionRunsOnlyThroughTheSeparatelyConfirmedMethod() {
        val cookies = FakeCookieStore(removeAllResult = true)
        val storage = FakeSiteWebStorage()
        val cleaner = SiteDataCleaner(cookies, storage)
        var callback: Boolean? = null

        cleaner.clearAllConfirmed { callback = it }

        assertEquals(1, cookies.removeAllCalls)
        assertEquals(1, storage.deleteAllCalls)
        assertEquals(1, cookies.flushCalls)
        assertEquals(true, callback)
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
    ) : SiteWebStorage {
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
    ) : WebCookieStore {
        val infoUrls = mutableListOf<String>()
        val writes = mutableListOf<Pair<String, String>>()
        var flushCalls = 0
        var removeSessionCalls = 0
        var removeAllCalls = 0

        override fun getCookie(url: String): String? = null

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
            callback(true)
        }

        override fun removeAllCookies(callback: (Boolean) -> Unit) {
            removeAllCalls += 1
            if (failRemoveAll) error("cookie removal unavailable")
            callback(removeAllResult)
        }
    }
}
