package dev.junta.firmamobile.browser

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.SiteProfile
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CookiePortalFlowTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun originNormalizesHostCaseAndImplicitHttpsPort() {
        val implicit = CookiePortalOrigin.from(URI("https://ExTrAnEt.BoE.Es/anuncios/"))
        val explicit = CookiePortalOrigin.from(URI("https://extranet.boe.es:443/anuncios/"))
        val customPort = CookiePortalOrigin.from(URI("https://Sede.Example.Org:8443/path"))

        assertEquals(CookiePortalOrigin("extranet.boe.es", 443), implicit)
        assertEquals(implicit, explicit)
        assertEquals(CookiePortalOrigin("sede.example.org", 8443), customPort)
    }

    @Test
    fun createRejectsNullInvalidAndNonHttpsUrls() {
        val rejected = listOf(
            null,
            "",
            "about:blank",
            "http://example.org/",
            "javascript:alert(1)",
            "https://user@example.org/path",
            "https://localhost/path",
        )
        for (url in rejected) {
            assertNull("Expected create to reject: $url", CookiePortalFlow.create(url, null))
        }
        assertNotNull(CookiePortalFlow.create("https://portal.example.org/start", null))
    }

    @Test
    fun permitsAnchorCurrentSharedIdpsAndBlocksOtherRegisteredPortals() {
        val (first, second) = twoDistinctActiveProfiles()
        val flow = checkNotNull(CookiePortalFlow.create(first.startUrl.toASCIIString(), first.profileId))
        val anchor = CookiePortalOrigin.from(first.startUrl)
        val current = CookiePortalOrigin("transient.example.org", 443)

        assertTrue(flow.permits(first.startUrl, current = null, redirect = false))
        assertTrue(flow.permits(URI("https://transient.example.org/callback"), current = current, redirect = false))
        assertFalse(flow.permits(URI("https://unrelated.example.org/"), current = anchor, redirect = true))

        for (idp in SHARED_IDPS) {
            assertTrue(flow.permits(URI("https://$idp/auth"), current = anchor, redirect = false))
            assertTrue(flow.permits(URI("https://$idp:443/auth"), current = anchor, redirect = true))
            assertFalse(flow.permits(URI("https://$idp:8443/auth"), current = anchor, redirect = true))
        }

        assertFalse(flow.permits(second.startUrl, current = anchor, redirect = false))
        assertFalse(flow.permits(second.startUrl, current = anchor, redirect = true))

        val unprofiled = checkNotNull(CookiePortalFlow.create("https://portal.example.org/home", null))
        assertTrue(unprofiled.permits(URI("https://portal.example.org/next"), current = null, redirect = false))
        assertTrue(unprofiled.permits(URI("https://pasarela.clave.gob.es/login"), current = null, redirect = true))
        assertFalse(unprofiled.permits(second.startUrl, current = null, redirect = true))
    }

    @Test
    fun cookieNavigationBlockedRespectsMainFrameViewTypeAndOwnerState() {
        val subFrame = NavigationRequest(
            targetUrl = "https://portal.example.org/frame",
            isModernMainFrame = false,
            method = "GET",
            hasUserGesture = true,
            isRedirect = false,
            observation = null,
        )
        val mainFrame = subFrame.copy(targetUrl = "https://portal.example.org/home", isModernMainFrame = true)
        val plainView = WebView(context)
        try {
            val trustedView = TrustedJuntaWebView(context)
            try {
                assertFalse(cookieNavigationBlocked(plainView, mainFrame, ownerCurrent = false))
                assertFalse(cookieNavigationBlocked(trustedView, subFrame, ownerCurrent = false))
                assertTrue(cookieNavigationBlocked(trustedView, mainFrame, ownerCurrent = false))
                assertFalse(cookieNavigationBlocked(trustedView, mainFrame, ownerCurrent = true))
            } finally {
                trustedView.destroy()
            }
        } finally {
            plainView.destroy()
        }
    }

    @Test
    fun seededFlowPermitsNeverDependsOnRedirectFlagAndEnforcesOriginBounds() {
        val random = Random(13025)
        val anchorUri = URI("https://portal.example.org/start")
        val flow = checkNotNull(CookiePortalFlow.create(anchorUri.toASCIIString(), null))
        val anchor = CookiePortalOrigin.from(anchorUri)
        val unrelatedHosts = listOf("other.example.org", "cdn.example.net", "evil.example.com")

        repeat(160) {
            val current = if (random.nextBoolean()) {
                CookiePortalOrigin("step-${random.nextInt(4)}.example.org", if (random.nextBoolean()) 443 else 8443)
            } else {
                null
            }
            val (target, expected) = when (random.nextInt(5)) {
                0 -> URI("https://PORTAL.EXAMPLE.ORG/p/${random.nextInt(100)}") to true
                1 -> {
                    val idp = SHARED_IDPS[random.nextInt(SHARED_IDPS.size)]
                    val port = if (random.nextBoolean()) 443 else random.nextInt(8000, 9000)
                    val uri = if (port == 443 && random.nextBoolean()) {
                        URI("https://$idp/s")
                    } else {
                        URI("https://$idp:$port/s")
                    }
                    uri to (port == 443)
                }
                2 -> {
                    val host = unrelatedHosts[random.nextInt(unrelatedHosts.size)]
                    URI("https://$host/page") to false
                }
                3 -> {
                    val origin = current ?: anchor
                    URI("https://${origin.host}:${origin.port}/next") to true
                }
                else -> {
                    val altOrigin = CookiePortalOrigin("portal.example.org", 8443)
                    URI("https://portal.example.org:8443/alt") to (current == altOrigin)
                }
            }

            val withoutRedirect = flow.permits(target, current = current, redirect = false)
            val withRedirect = flow.permits(target, current = current, redirect = true)
            assertEquals(withoutRedirect, withRedirect)
            assertEquals("Mismatch for target=$target current=$current", expected, withoutRedirect)
        }
    }

    private fun twoDistinctActiveProfiles(): Pair<SiteProfile, SiteProfile> {
        val registry = BuiltInSiteProfiles.qaRegistry
        val active = BuiltInSiteProfiles.catalog.profiles.filter {
            registry.profile(it.profileId) != null &&
                registry.resolve(it.startUrl)?.profile?.profileId == it.profileId
        }
        val first = active.first()
        val firstOrigin = CookiePortalOrigin.from(first.startUrl)
        val second = active.first { candidate ->
            candidate.profileId != first.profileId &&
                CookiePortalOrigin.from(candidate.startUrl) != firstOrigin &&
                registry.resolveForProfile(first.profileId, candidate.startUrl) == null
        }
        return first to second
    }

    private companion object {
        val SHARED_IDPS = listOf(
            "pasarela.clave.gob.es",
            "pasarela-ident.clave.gob.es",
            "pasarela-ident-sistemas.clave.gob.es",
            "eidas.izenpe.com",
            "eidas2.izenpe.com",
            "valid.aoc.cat",
        )
    }
}
