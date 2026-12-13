package dev.junta.firmamobile

import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.signing.share.ShareSignAdmission
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.BrowserPageStatusState
import dev.junta.firmamobile.ui.browseraddons.readyForOutput
import dev.junta.firmamobile.ui.shell.FirmaTab
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirmaRootPolicyTest {
    @Test fun anyPairOfTabsIsAReplacementWithBackToHome() {
        FirmaTab.entries.forEach { first ->
            FirmaTab.entries.forEach { next ->
                val navigation = AppNavigationState()
                navigation.showTab(first)
                navigation.showTab(next)
                assertEquals(next, navigation.destination.tab)
                assertNull(navigation.activeBrowserSessionId)
                navigation.showCertificate()
                assertEquals(AppDestination.Certificate, navigation.destination)
            }
        }
    }

    @Test fun shellCannotReplaceTheActiveBrowserOrCertificatePanel() {
        val navigation = AppNavigationState()
        val session = navigation.openBrowser(null, URI("https://example.invalid/"))
        FirmaTab.entries.forEach(navigation::showTab)
        assertEquals(session, navigation.activeBrowserSessionId)
        navigation.showCatalog()
        navigation.showCertificatePanel()
        FirmaTab.entries.forEach(navigation::showTab)
        assertEquals(AppDestination.Catalog, navigation.destination)
    }

    @Test fun widgetCanOnlySuggestTwoPublicRoots() {
        assertEquals(FirmaTab.Documents, widgetTab(FirmaStatusWidgetProvider.ACTION_SIGN_PDF))
        assertEquals(FirmaTab.Portals, widgetTab(FirmaStatusWidgetProvider.ACTION_OPEN_CATALOG))
        for (action in listOf(null, "sign", "android.intent.action.SEND", "https://example.invalid/")) {
            assertNull(widgetTab(action))
        }
    }

    @Test fun aBusyHostRejectsAnyShareAndLockedHostsCanOnlyUnlock() {
        for (busy in listOf(false, true)) {
            for (unlocked in listOf(false, true)) {
                val expected = when {
                    busy -> null
                    unlocked -> FirmaTab.Documents
                    else -> FirmaTab.Home
                }
                assertEquals(expected, shareDestination(busy, unlocked))
            }
        }
    }

    @Test fun staleShareCannotConsumeOrDismissAReplacementEvenAtTheExpiryBoundary() {
        var clock = 0L
        val slot = ShareSignAdmission(ttlNanos = 10) { clock }
        val first = ShareSignRequest("content://foo/first", "application/pdf")
        val second = ShareSignRequest("content://foo/second", "application/pdf")
        assertEquals(true, slot.launchPending(first) { true })
        val stale = requireNotNull(slot.pending.value)
        clock += 10
        assertEquals(false, slot.available(stale))
        assertEquals(true, slot.launchPending(second) { true })
        slot.reject(stale)
        val latest = requireNotNull(slot.pending.value)
        assertNull(slot.take(stale))
        assertEquals(second, slot.take(latest))
        assertNull(slot.take(latest))
    }

    @Test fun outputRequiresSettledContentWithNoErrorsOrCredentialChanges() {
        val page = BrowserPageStatusState()
        assertEquals(true, page.readyForOutput())
        for (error in BrowserErrorCode.entries) {
            assertEquals(false, page.copy(browserError = error).readyForOutput())
        }
        for (barrier in ClientCertPreferenceBarrierState.entries) {
            val ready = page.copy(clientCertPreferenceState = barrier).readyForOutput()
            assertEquals(barrier == ClientCertPreferenceBarrierState.IDLE, ready)
        }
        listOf(
            page.copy(compatibilityError = true), page.copy(pageLoading = true),
            page.copy(clientAuthPreparing = true), page.copy(slowLoad = true), page.copy(dedicatedClientAuth = true),
        ).forEach { assertEquals(false, it.readyForOutput()) }
    }
}
