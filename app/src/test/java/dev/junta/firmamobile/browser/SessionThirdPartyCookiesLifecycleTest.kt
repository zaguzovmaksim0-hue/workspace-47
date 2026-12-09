package dev.junta.firmamobile.browser

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.download.BrowserDownloadCapture
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SessionThirdPartyCookiesLifecycleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val cookies: CookieManager get() = CookieManager.getInstance()
    private val marker get() = context.getSharedPreferences("third_party_cookie_cleanup", Context.MODE_PRIVATE)

    @Test
    fun genuineStopDisablesAcceptanceSynchronouslyAndResumeCannotRestoreIt() {
        val root = TrustedJuntaWebView(context)
        try {
            approve(root)
            cookies.setCookie(IDP, "idp=synthetic")
            assertTrue(dirty())

            root.thirdPartyCookies.onBackground(expectedReturn = false)
            assertFalse(root.thirdPartyCookies.enabled)
            assertFalse(root.thirdPartyCookies.acceptanceEnabled)
            assertFalse(cookies.acceptThirdPartyCookies(root))
            assertTrue(dirty())
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
            // The foreground callback may only retain an existing, valid lease.
            root.thirdPartyCookies.onBackground(expectedReturn = true)
            assertFalse(root.thirdPartyCookies.enabled)
            drainCleanup()
            assertFalse(cookies.hasCookies())
            assertTrue(root.isNativeReleased)

            val resumed = TrustedJuntaWebView(context)
            try {
                assertFalse(resumed.thirdPartyCookies.enabled)
                assertFalse(resumed.thirdPartyCookies.acceptanceEnabled)
                assertFalse(cookies.acceptThirdPartyCookies(resumed))
            } finally { resumed.destroy() }
        } finally { root.destroy() }
    }

    @Test
    fun ordinaryViewRevokedByBrowserFailureRequiresFreshOwnerForExplicitRecovery() {
        val root = TrustedJuntaWebView(context)
        try {
            root.loadUrl(PORTAL)
            val session = root.thirdPartyCookies
            val stale = BrowserDownloadCapture(root).browserCookies()
            cookies.setCookie(PORTAL, "ordinary=synthetic")
            assertEquals("ordinary=synthetic", stale.cookieFor(PORTAL))
            assertFalse(session.enabled)
            assertFalse(session.requiresReplacement)
            assertFalse(dirty())

            // BrowserScreen uses this same revocation for SSL and Safe Browsing failures.
            session.revokeSession()
            assertTrue(session.requiresReplacement)
            assertFalse(session.admitTopLevelNavigation(PORTAL))
            assertFalse(session.admitCertificateOrPopup())
            assertFalse(root.admitNetwork())
            assertNull(stale.cookieFor(PORTAL))
            assertFalse(dirty())
            assertTrue(SessionThirdPartyCookies.admitsNetwork())

            // Explicit retry recreates the root without a compatibility handoff.
            val fresh = TrustedJuntaWebView(context)
            try {
                assertFalse(fresh.thirdPartyCookies.requiresReplacement)
                assertFalse(fresh.thirdPartyCookies.enabled)
                assertFalse(fresh.thirdPartyCookies.acceptanceEnabled)
                assertTrue(fresh.thirdPartyCookies.admitTopLevelNavigation(PORTAL))
                fresh.loadUrl(PORTAL)
                assertTrue(fresh.hasStartedNetwork)
                assertEquals(PORTAL, fresh.url)
                assertNull(stale.cookieFor(PORTAL))
                assertFalse(session.admitTopLevelNavigation(PORTAL))
            } finally { fresh.destroy() }
        } finally {
            root.destroy()
            cookies.removeAllCookies(null)
        }
    }

    @Test
    fun staleDirtyMarkerBlocksStartupUntilVerifiedPurgeWithoutRestoringConsent() {
        assertTrue(marker.edit().putBoolean("cleanup_required", true).commit())
        cookies.setCookie(IDP, "old=synthetic")
        val root = TrustedJuntaWebView(context)
        try {
            assertFalse(root.admitNetwork())
            assertFalse(root.thirdPartyCookies.available)
            assertFalse(root.thirdPartyCookies.enabled)
            assertTrue(dirty())
            drainCleanup()
            assertFalse(cookies.hasCookies())
            assertFalse(root.thirdPartyCookies.enabled)
            assertTrue(root.admitNetwork())
        } finally { root.destroy() }
    }

    @Test
    fun crossSiteRedirectAndNativePopupReturnPreserveParentTransactionAndCookies() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val parent = TrustedJuntaWebView(activity.get())
        try {
            approve(parent)
            assertTrue(parent.thirdPartyCookies.admitTopLevelNavigation(IDP, redirect = true))
            parent.loadUrl(IDP)
            parent.thirdPartyCookies.invalidatePending()
            cookies.setCookie(IDP, "state=synthetic")
            val parentUrl = parent.url
            val native = Shadow.newInstanceOf(WebView.WebViewTransport::class.java)
            var delivered: WebView? = null
            val handler = Handler(Looper.getMainLooper()) { message ->
                delivered = (message.obj as WebView.WebViewTransport).webView
                true
            }
            val transfer = checkNotNull(BrowserPopupTransport.create(
                parent, Message.obtain(handler).apply { obj = native },
            ) { true })
            val child = TrustedJuntaWebView(activity.get(), transfer.parentCookies)
            try {
                activity.get().setContentView(child)
                assertFalse(child.thirdPartyCookies.acceptanceEnabled)
                assertFalse(child.thirdPartyCookies.available)
                assertTrue(parent.thirdPartyCookies.admitCertificateOrPopup())
                assertTrue(child.admitNetwork())
                assertTrue(transfer.attach(child))
                shadowOf(Looper.getMainLooper()).idle()
                assertSame(child, delivered)
                assertFalse(transfer.attach(child))
                assertTrue(child.thirdPartyCookies.acceptanceEnabled)
                assertTrue(parent.thirdPartyCookies.acceptanceEnabled)
                assertEquals(parentUrl, parent.url)
                assertFalse(parent.isNativeReleased)
                assertTrue(dirty())
            } finally {
                activity.get().setContentView(parent)
                child.destroy()
            }
            assertTrue(parent.thirdPartyCookies.enabled)
            assertTrue(parent.thirdPartyCookies.acceptanceEnabled)
            assertTrue(cookies.getCookie(IDP).orEmpty().contains("state=synthetic"))
            assertTrue(dirty())
            assertEquals(parentUrl, parent.url)
        } finally {
            parent.destroy()
            drainCleanup()
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun unrelatedSessionCannotUseActiveJarOrStartBeforeCleanup() {
        val owner = TrustedJuntaWebView(context)
        approve(owner)
        cookies.setCookie(IDP, "secret=synthetic")
        assertNull(SessionThirdPartyCookies.nativeCookieAccess { cookies.getCookie(IDP) })
        assertNotNull(SessionThirdPartyCookies.nativeCookieAccess(owner.thirdPartyCookies) { cookies.getCookie(IDP) })
        val unrelated = TrustedJuntaWebView(context)
        try {
            assertFalse(owner.thirdPartyCookies.enabled)
            assertFalse(owner.thirdPartyCookies.acceptanceEnabled)
            assertFalse(unrelated.thirdPartyCookies.admitCertificateOrPopup())
            assertFalse(unrelated.admitNetwork())
            assertNull(unrelated.thirdPartyCookies.request(1))
            assertTrue(dirty())
            drainCleanup()
            assertFalse(cookies.hasCookies())
            assertTrue(unrelated.admitNetwork())
            assertFalse(unrelated.thirdPartyCookies.enabled)
        } finally {
            unrelated.destroy()
            owner.destroy()
        }
    }

    @Test
    fun seededOwnedPopupAndReturnLeasesNeverTransferOrResurrectConsent() {
        val random = Random(20261208)
        repeat(24) {
            val root = TrustedJuntaWebView(context)
            approve(root, random.nextLong(1, Long.MAX_VALUE))
            repeat(random.nextInt(1, 5)) {
                assertTrue(root.thirdPartyCookies.admitTopLevelNavigation(IDP, redirect = true))
                root.loadUrl(IDP)
                root.thirdPartyCookies.invalidatePending()
                assertTrue(root.thirdPartyCookies.admitCertificateOrPopup())
                assertTrue(root.thirdPartyCookies.enabled)
            }
            val child = TrustedJuntaWebView(context, root.thirdPartyCookies)
            try {
                assertFalse(child.thirdPartyCookies.available)
                assertTrue(child.admitNetwork())
                assertTrue(child.thirdPartyCookies.admitPopupAttachment(root.thirdPartyCookies))
                assertTrue(child.thirdPartyCookies.acceptanceEnabled)
                val expectedReturn = random.nextBoolean()
                child.thirdPartyCookies.onBackground(expectedReturn)
                assertEquals(expectedReturn, root.thirdPartyCookies.enabled)
                assertEquals(expectedReturn, child.thirdPartyCookies.acceptanceEnabled)
                if (expectedReturn) {
                    // A valid external return retains the existing lease only.
                    root.thirdPartyCookies.onBackground(true)
                    assertTrue(root.thirdPartyCookies.enabled)
                }
                if (random.nextBoolean()) root.thirdPartyCookies.onBackground(false)
                else root.thirdPartyCookies.revokeSession()
                assertFalse(root.thirdPartyCookies.enabled)
                assertFalse(child.thirdPartyCookies.acceptanceEnabled)
                root.thirdPartyCookies.onBackground(true)
                assertFalse(root.thirdPartyCookies.enabled)
                assertTrue(dirty())
            } finally {
                drainCleanup()
                child.destroy()
                root.destroy()
            }
        }
    }

    @Test
    fun euskadiPostAndAuthorizedTerminalReturnTransferConsentWithoutPurgingJar() {
        val root = TrustedJuntaWebView(context)
        approve(root)
        cookies.setCookie(IDP, "idp=synthetic")
        val first = checkNotNull(root.thirdPartyCookies.beginRootHandoff(EuskadiClientAuthPostBridgeAdapter.TARGET_URL) { true })
        assertTrue(root.thirdPartyCookies.retireForHandoff(first))
        assertFalse(root.thirdPartyCookies.acceptanceEnabled)
        assertFalse(root.admitNetwork())
        assertNull(SessionThirdPartyCookies.nativeCookieAccess(root.thirdPartyCookies) { cookies.getCookie(IDP) })

        // Compose is allowed to destroy the outgoing view before its replacement factory.
        root.destroy()
        val nativeCalls = mutableListOf<Pair<WebView, Boolean>>()
        val dedicated = TrustedJuntaWebView(context, null, first) { view, accept ->
            nativeCalls += view to accept
            cookies.setAcceptThirdPartyCookies(view, accept)
        }
        try {
            assertTrue(dedicated.thirdPartyCookies.enabled)
            assertEquals(listOf(dedicated to false, dedicated to true), nativeCalls)
            assertTrue(dirty())
            assertTrue(SessionThirdPartyCookies.admitsNetwork())
            dedicated.postUrl(EuskadiClientAuthPostBridgeAdapter.TARGET_URL, "state=synthetic".toByteArray())
            assertTrue(dedicated.hasStartedNetwork)
            assertTrue(cookies.getCookie(IDP).orEmpty().contains("idp=synthetic"))

            val terminal = checkNotNull(dedicated.thirdPartyCookies.beginRootHandoff(PORTAL) { true })
            assertTrue(dedicated.thirdPartyCookies.retireForHandoff(terminal))
            // The alternate Compose ordering leaves native destruction until after construction.
            val normal = TrustedJuntaWebView(context, null, terminal)
            try {
                dedicated.destroy()
                first.cancel()
                terminal.cancel()
                normal.loadUrl(PORTAL)
                assertTrue(normal.thirdPartyCookies.enabled)
                assertTrue(normal.thirdPartyCookies.acceptanceEnabled)
                assertTrue(cookies.getCookie(IDP).orEmpty().contains("idp=synthetic"))
                assertTrue(dirty())
                assertTrue(SessionThirdPartyCookies.admitsNetwork())
                assertNull(SessionThirdPartyCookies.nativeCookieAccess(dedicated.thirdPartyCookies) {
                    cookies.getCookie(IDP)
                })
            } finally { normal.destroy(); drainCleanup() }
        } finally { dedicated.destroy() }
    }

    @Test
    fun retiredHandoffCannotSurviveStopSiteClearOrUnrelatedReplacement() {
        repeat(3) { reason ->
            val root = TrustedJuntaWebView(context)
            approve(root)
            cookies.setCookie(IDP, "idp=synthetic")
            val token = checkNotNull(root.thirdPartyCookies.beginRootHandoff { true })
            assertTrue(root.thirdPartyCookies.retireForHandoff(token))
            root.destroy()
            var clearCompleted = false
            var clearWorkRan = false
            when (reason) {
                0 -> token.cancel() // BrowserScreen ON_STOP even if its old WebView is gone.
                1 -> SessionThirdPartyCookies.transaction(context, { clearCompleted = it }) { complete ->
                    clearWorkRan = true
                    complete(true)
                }
                else -> {
                    val unexpected = TrustedJuntaWebView(context)
                    assertFalse(unexpected.thirdPartyCookies.enabled)
                    unexpected.destroy()
                }
            }
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
            val late = TrustedJuntaWebView(context, null, token)
            try {
                assertFalse(late.thirdPartyCookies.enabled)
                assertFalse(late.thirdPartyCookies.acceptanceEnabled)
                assertFalse(late.admitNetwork())
                drainCleanup()
                assertFalse(cookies.hasCookies())
                assertFalse(late.thirdPartyCookies.enabled)
                assertEquals(reason == 1, clearWorkRan)
                assertEquals(reason == 1, clearCompleted)
            } finally { late.destroy() }
        }
    }

    @Test
    fun seededRootHandoffTransfersOnlyToExpectedReplacementAndRevokesOnStop() {
        val random = Random(2026120810)
        repeat(32) {
            val root = TrustedJuntaWebView(context)
            approve(root, random.nextLong(1, Long.MAX_VALUE))
            cookies.setCookie(IDP, "idp=synthetic")
            var expected = true
            val token = checkNotNull(root.thirdPartyCookies.beginRootHandoff { expected })
            assertTrue(root.thirdPartyCookies.retireForHandoff(token))
            val destroyFirst = random.nextBoolean()
            if (destroyFirst) root.destroy()
            expected = random.nextBoolean()
            val next = TrustedJuntaWebView(context, null, token)
            try {
                if (!destroyFirst) root.destroy()
                assertEquals(expected, next.thirdPartyCookies.enabled)
                assertEquals(expected, next.thirdPartyCookies.acceptanceEnabled)
                if (expected) {
                    assertTrue(cookies.getCookie(IDP).orEmpty().contains("idp=synthetic"))
                    assertTrue(dirty())
                    assertTrue(SessionThirdPartyCookies.admitsNetwork())
                    if (random.nextBoolean()) next.thirdPartyCookies.onBackground(false)
                    else SessionThirdPartyCookies.transaction(context, {})
                }
                drainCleanup()
                assertFalse(cookies.hasCookies())
                assertFalse(next.thirdPartyCookies.enabled)
            } finally { next.destroy(); root.destroy() }
        }
    }

    @Test
    fun retiredRootLookupCannotReadFreshOrdinarySessionAfterHandoffAndPurge() {
        verifyRetiredRootLookup(destroyFirst = true, epoch = 1)
    }

    @Test
    fun closedPopupLookupCannotReadWhileParentRetainsConsent() {
        verifyClosedPopupLookup(approveRoot = true, logicalReleaseFirst = true, epoch = 1)
    }

    @Test
    fun seededNativeLookupsNeverResurrectAfterViewRetirement() {
        val random = Random(2026120811)
        repeat(24) {
            verifyRetiredRootLookup(random.nextBoolean(), random.nextLong(1, Long.MAX_VALUE))
            verifyClosedPopupLookup(
                random.nextBoolean(), random.nextBoolean(), random.nextLong(1, Long.MAX_VALUE),
            )
        }
    }

    @Test
    fun unusedRootSurvivesCleanupButItsPreviouslyCapturedLookupDoesNot() {
        val root = TrustedJuntaWebView(context)
        try {
            val capture = BrowserDownloadCapture(root)
            val stale = capture.browserCookies()
            SessionThirdPartyCookies.transaction(context, {}, forceCookiePurge = true)
            assertNull(stale.cookieFor(IDP))
            drainCleanup()
            assertTrue(root.admitNetwork())
            cookies.setCookie(IDP, "fresh=synthetic")
            assertNull(stale.cookieFor(IDP))
            assertEquals("fresh=synthetic", capture.browserCookies().cookieFor(IDP))
        } finally {
            root.destroy()
            cookies.removeAllCookies(null)
        }
    }

    @Test
    fun unrelatedPublicOriginRevokesConsentAndCapturedLookupBeforeDirectNavigation() {
        val root = TrustedJuntaWebView(context)
        try {
            approve(root)
            val stale = BrowserDownloadCapture(root).browserCookies()
            cookies.setCookie(IDP, "private=synthetic")
            assertEquals("private=synthetic", stale.cookieFor(IDP))
            root.loadUrl("https://unrelated.example/")
            assertFalse(root.thirdPartyCookies.enabled)
            assertFalse(root.thirdPartyCookies.acceptanceEnabled)
            assertNull(stale.cookieFor(IDP))
            assertEquals("https://unrelated.example/", root.thirdPartyCookies.restartUrl)
            assertTrue(dirty())
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
            drainCleanup()
            assertTrue(root.nativeDestroyed)
            assertNull(stale.cookieFor(IDP))
        } finally { root.destroy(); drainCleanup() }
    }

    @Test
    fun claveAndVerifiedIzenpeRedirectStayInFlowButRegisteredPortalSwitchDoesNot() {
        val root = TrustedJuntaWebView(context)
        val registry = BuiltInSiteProfiles.qaRegistry
        val junta = checkNotNull(registry.profile(ProfileId("junta-andalucia")))
        val redSara = checkNotNull(registry.profile(ProfileId("reg-age-redsara")))
        val start = junta.startUrl.toASCIIString()
        try {
            root.thirdPartyCookies.profileHint = junta.profileId
            approve(root, portal = start)
            val session = root.thirdPartyCookies
            val lookup = BrowserDownloadCapture(root).browserCookies()
            cookies.setCookie(IDP, "state=synthetic")
            assertTrue(session.admitTopLevelNavigation("https://pasarela.clave.gob.es/Proxy2/ServiceProvider"))
            assertTrue(session.admitTopLevelNavigation("https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen"))
            assertTrue(session.admitTopLevelNavigation(IDP, redirect = true))
            assertTrue(session.admitTopLevelNavigation(start))
            assertTrue(session.enabled)
            assertEquals("state=synthetic", lookup.cookieFor(IDP))
            assertFalse(session.admitTopLevelNavigation(redSara.startUrl.toASCIIString(), redirect = true))
            assertFalse(session.enabled)
            assertNull(lookup.cookieFor(IDP))
            assertTrue(dirty())
            drainCleanup()
            assertTrue(root.nativeDestroyed)
        } finally { root.destroy(); drainCleanup() }
    }

    @Test
    fun profileAuthorizedBizkaiaRedirectPreservesConsentWithoutSharedIdpException() {
        val root = TrustedJuntaWebView(context)
        val registry = BuiltInSiteProfiles.qaRegistry
        val profile = checkNotNull(registry.profile(ProfileId("diputacion-bizkaia-instancia-generica")))
        val start = profile.startUrl.toASCIIString()
        try {
            root.thirdPartyCookies.profileHint = profile.profileId
            approve(root, portal = start)
            val session = root.thirdPartyCookies
            assertTrue(session.admitTopLevelNavigation("https://eidasbiz.izenpe.com/", redirect = true))
            assertTrue(session.admitTopLevelNavigation(start))
            assertTrue(session.enabled)
        } finally { root.destroy(); drainCleanup() }
    }

    @Test
    fun unrelatedServerRedirectRevokesConsentWithoutAdoptingOrigin() {
        val root = TrustedJuntaWebView(context)
        try {
            approve(root)
            val session = root.thirdPartyCookies
            val lookup = BrowserDownloadCapture(root).browserCookies()
            cookies.setCookie(IDP, "state=synthetic")
            assertTrue(session.admitTopLevelNavigation(IDP, redirect = true))
            val field = SessionThirdPartyCookies::class.java.getDeclaredField("currentOrigin")
            field.isAccessible = true
            val before = field.get(session)
            assertEquals(CookiePortalOrigin.from(java.net.URI(IDP)), before)
            assertFalse(session.admitTopLevelNavigation("https://unrelated.example/", redirect = true))
            assertEquals(before, field.get(session))
            assertFalse(session.enabled)
            assertFalse(session.acceptanceEnabled)
            assertNull(lookup.cookieFor(IDP))
            assertNull(session.restartUrl)
            assertTrue(dirty())
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
            drainCleanup()
            assertTrue(root.nativeDestroyed)
        } finally { root.destroy(); drainCleanup() }
    }

    @Test
    fun popupFirstRealTargetMustStayInPortalScopeEvenAfterBlank() {
        val registry = BuiltInSiteProfiles.qaRegistry
        val other = checkNotNull(registry.profile(ProfileId("reg-age-redsara"))).startUrl.toASCIIString()
        val targets = listOf(
            PORTAL to true,
            IDP to true,
            other to false,
            "https://unrelated.example/" to false,
            "https://eidas.izenpe.com.evil.example/" to false,
        )
        for (blankFirst in listOf(false, true)) {
            for ((target, allowed) in targets) {
                val root = TrustedJuntaWebView(context)
                approve(root)
                val child = TrustedJuntaWebView(context, root.thirdPartyCookies)
                try {
                    val session = child.thirdPartyCookies
                    assertTrue(session.admitPopupAttachment(root.thirdPartyCookies))
                    if (blankFirst) assertTrue(session.admitTopLevelNavigation("about:blank"))
                    val lookup = BrowserDownloadCapture(child).browserCookies()
                    cookies.setCookie(IDP, "state=synthetic")
                    assertEquals(allowed, session.admitTopLevelNavigation(target, redirect = blankFirst))
                    assertEquals(allowed, root.thirdPartyCookies.enabled)
                    assertEquals(allowed, session.acceptanceEnabled)
                    if (allowed) {
                        assertEquals("state=synthetic", lookup.cookieFor(IDP))
                        assertFalse(session.admitTopLevelNavigation("about:blank"))
                    }
                    assertFalse(root.thirdPartyCookies.enabled)
                    assertNull(lookup.cookieFor(IDP))
                    assertFalse(SessionThirdPartyCookies.admitsNetwork())
                    drainCleanup()
                    assertTrue(root.nativeDestroyed)
                } finally { child.destroy(); root.destroy(); drainCleanup() }
            }
        }
    }

    @Test
    fun rendererDeathRevokesLeaseWithoutNativeCookieOrNetworkSettingsMutation() {
        val nativeCalls = mutableListOf<Pair<WebView, Boolean>>()
        val root = TrustedJuntaWebView(context, null) { view, accept ->
            nativeCalls += view to accept
            cookies.setAcceptThirdPartyCookies(view, accept)
        }
        try {
            approve(root)
            val lookup = BrowserDownloadCapture(root).browserCookies()
            cookies.setCookie(IDP, "state=synthetic")
            assertFalse(root.settings.blockNetworkLoads)
            assertEquals(listOf(root to false, root to true), nativeCalls)
            val beforeDeath = nativeCalls.toList()
            root.markRendererGone()
            root.thirdPartyCookies.revokeSession()
            assertNull(lookup.cookieFor(IDP))
            assertFalse(root.thirdPartyCookies.acceptanceEnabled)
            assertFalse(root.thirdPartyCookies.enabled)
            // API 36 ShadowCookieManager does not retain per-view acceptance.
            // Verify actual dispatch through the platform boundary instead.
            assertEquals(beforeDeath, nativeCalls)
            assertFalse(root.settings.blockNetworkLoads)
            assertFalse(root.nativeDestroyed)
            assertTrue(dirty())
            assertFalse(root.admitNetwork())
            drainCleanup()
            assertTrue(root.nativeDestroyed)
            assertEquals(beforeDeath, nativeCalls)
            assertNull(lookup.cookieFor(IDP))
        } finally { root.destroy(); drainCleanup() }
    }

    @Test
    fun seededPortalAndCrashLifecycleNeverRestoresRevokedCookieLookup() {
        val random = Random(2026120812)
        repeat(24) {
            val root = TrustedJuntaWebView(context)
            try {
                approve(root, random.nextLong(1, Long.MAX_VALUE))
                val lookup = BrowserDownloadCapture(root).browserCookies()
                cookies.setCookie(IDP, "state=synthetic")
                repeat(random.nextInt(1, 5)) {
                    assertTrue(root.thirdPartyCookies.admitTopLevelNavigation(IDP, redirect = true))
                    assertTrue(root.thirdPartyCookies.admitTopLevelNavigation(PORTAL))
                }
                if (random.nextBoolean()) {
                    root.markRendererGone()
                    root.thirdPartyCookies.revokeSession()
                } else {
                    assertFalse(root.thirdPartyCookies.admitTopLevelNavigation("https://unrelated.example/"))
                }
                assertNull(lookup.cookieFor(IDP))
                assertTrue(dirty())
                assertFalse(root.thirdPartyCookies.admitTopLevelNavigation(PORTAL))
                drainCleanup()
                assertTrue(root.nativeDestroyed)
                val fresh = TrustedJuntaWebView(context)
                try {
                    cookies.setCookie(IDP, "fresh=synthetic")
                    assertNull(lookup.cookieFor(IDP))
                    assertFalse(fresh.thirdPartyCookies.enabled)
                } finally { fresh.destroy(); cookies.removeAllCookies(null) }
            } finally { root.destroy(); drainCleanup() }
        }
    }

    private fun verifyRetiredRootLookup(destroyFirst: Boolean, epoch: Long) {
        val root = TrustedJuntaWebView(context)
        var next: TrustedJuntaWebView? = null
        try {
            approve(root, epoch)
            val stale = BrowserDownloadCapture(root).browserCookies()
            cookies.setCookie(IDP, "old=synthetic")
            assertEquals("old=synthetic", stale.cookieFor(IDP))
            val handoff = checkNotNull(root.thirdPartyCookies.beginRootHandoff { true })
            assertTrue(root.thirdPartyCookies.retireForHandoff(handoff))
            assertNull(stale.cookieFor(IDP))
            if (destroyFirst) root.destroy()
            val replacement = TrustedJuntaWebView(context, null, handoff)
            next = replacement
            if (!destroyFirst) root.destroy()
            assertTrue(replacement.thirdPartyCookies.enabled)
            replacement.loadUrl(PORTAL)
            val nextLookup = BrowserDownloadCapture(replacement).browserCookies()
            assertEquals("old=synthetic", nextLookup.cookieFor(IDP))
            replacement.destroy()
            drainCleanup()
            val fresh = TrustedJuntaWebView(context)
            try {
                fresh.loadUrl(PORTAL)
                cookies.setCookie(IDP, "fresh=synthetic")
                assertEquals("fresh=synthetic", BrowserDownloadCapture(fresh).browserCookies().cookieFor(IDP))
                assertNull(stale.cookieFor(IDP))
                assertNull(nextLookup.cookieFor(IDP))
            } finally {
                fresh.destroy()
                cookies.removeAllCookies(null)
            }
        } finally {
            next?.destroy()
            root.destroy()
            drainCleanup()
        }
    }

    private fun verifyClosedPopupLookup(approveRoot: Boolean, logicalReleaseFirst: Boolean, epoch: Long) {
        val parent = TrustedJuntaWebView(context)
        var child: TrustedJuntaWebView? = null
        try {
            if (approveRoot) approve(parent, epoch) else parent.loadUrl(PORTAL)
            val popup = TrustedJuntaWebView(context, parent.thirdPartyCookies)
            child = popup
            assertTrue(popup.admitNetwork())
            assertTrue(popup.thirdPartyCookies.admitPopupAttachment(parent.thirdPartyCookies))
            val parentLookup = BrowserDownloadCapture(parent).browserCookies()
            val stale = BrowserDownloadCapture(popup).browserCookies()
            cookies.setCookie(IDP, "shared=synthetic")
            assertEquals("shared=synthetic", stale.cookieFor(IDP))
            if (logicalReleaseFirst) {
                assertTrue(popup.beginNativeRelease())
                assertNull(stale.cookieFor(IDP))
            }
            popup.destroy()
            assertNull(stale.cookieFor(IDP))
            assertEquals("shared=synthetic", parentLookup.cookieFor(IDP))
            assertEquals(approveRoot, parent.thirdPartyCookies.enabled)
            assertTrue(SessionThirdPartyCookies.admitsNetwork())
        } finally {
            child?.destroy()
            parent.destroy()
            drainCleanup()
            cookies.removeAllCookies(null)
        }
    }

    private fun approve(view: TrustedJuntaWebView, epoch: Long = 1, portal: String = PORTAL) {
        view.loadUrl(portal)
        val session = view.thirdPartyCookies
        assertFalse(session.acceptanceEnabled)
        session.confirm(checkNotNull(session.request(epoch)), epoch)
        assertTrue(session.enabled)
        assertTrue(session.acceptanceEnabled)
        assertTrue(dirty())
    }

    private fun dirty() = marker.getBoolean("cleanup_required", false)

    private fun drainCleanup() {
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(SessionThirdPartyCookies.admitsNetwork())
        assertFalse(dirty())
    }

    private companion object {
        const val PORTAL = "https://portal.example/"
        const val IDP = "https://eidas.izenpe.com/"
    }
}
