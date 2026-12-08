package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.SiteClearResult
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserNoticeLifecycleTest {
    private val entry = "https://portal.example/entry"
    private val login = "https://portal.example/login.xhtml"

    @Test
    fun clearReloadRedirectSettlesThenGesturelessOnwardStartDismisses() {
        var phase = ClearReloadRetentionState.AWAITING_RELOAD_FINISH
        phase = phase.onNavigationStarted(entry, entry)
        phase = phase.onNavigationStarted(login, entry)
        assertEquals(ClearReloadRetentionState.AWAITING_RELOAD_FINISH, phase)
        assertEquals(
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            retainSiteClearNoticeOnNavigation(SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE, login, entry, false, true),
        )
        phase = phase.onPageFinished(login, entry)
        assertEquals(ClearReloadRetentionState.SETTLED_ON_RELOAD_PAGE, phase)
        assertEquals(
            ClearReloadRetentionState.IDLE,
            phase.onNavigationStarted("https://portal.example/tramite/step2", entry),
        )
        assertEquals(ClearReloadRetentionState.IDLE, phase.onNavigationStarted(entry, entry))
    }

    @Test
    fun seededSameOriginRedirectChainsRetainOnlyUntilSettled() {
        val random = Random(0x1208)
        repeat(64) {
            var phase = ClearReloadRetentionState.AWAITING_RELOAD_FINISH
            repeat(random.nextInt(1, 12)) {
                val url = "https://portal.example/redirect/${random.nextInt()}"
                phase = phase.onNavigationStarted(url, entry)
                assertEquals(ClearReloadRetentionState.AWAITING_RELOAD_FINISH, phase)
                assertEquals(true, retainGlobalClearNoticeOnNavigation(true, url, entry, true))
            }
            phase = phase.onPageFinished(login, entry)
            val onward = "https://portal.example/tramite/${random.nextInt()}"
            phase = phase.onNavigationStarted(onward, entry)
            assertEquals(ClearReloadRetentionState.IDLE, phase)
            assertEquals(null, retainGlobalClearNoticeOnNavigation(true, onward, entry, false))
            assertEquals(
                ClearReloadRetentionState.IDLE,
                phase.onPageFinished(onward, entry),
            )
        }
    }

    @Test
    fun crossOriginStartOrFinishEndsReloadRetention() {
        val phase = ClearReloadRetentionState.AWAITING_RELOAD_FINISH
        val outside = "https://another.example/entry"
        assertEquals(ClearReloadRetentionState.IDLE, phase.onNavigationStarted(outside, entry))
        assertEquals(ClearReloadRetentionState.IDLE, phase.onPageFinished(outside, entry))
    }

    @Test
    fun settledNoticeClearsOnAnyNewDocumentIncludingSameUrlPost() {
        val notice = SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        val initial = ClearReloadNotices(ClearReloadRetentionState.AWAITING_RELOAD_FINISH, notice, true)
        val redirected = initial.onNavigationStarted(login, entry, false)
        assertEquals(notice, redirected.site)
        assertEquals(true, redirected.global)
        val settled = redirected.copy(phase = redirected.phase.onPageFinished(login, entry))
        for (next in listOf(login, entry, "https://portal.example/tramite/step2")) {
            val onward = settled.onNavigationStarted(next, entry, false)
            assertEquals(ClearReloadRetentionState.IDLE, onward.phase)
            assertEquals(null, onward.site)
            assertEquals(null, onward.global)
        }
        val immediateRedirect = settled.copy(phase = settled.phase.onAdmittedRedirect(entry, entry))
        assertEquals(notice, immediateRedirect.onNavigationStarted(entry, entry, false).site)
        assertEquals(null, settled.onExplicitNavigation(false).site)
    }

    @Test
    fun settledManualNoticeExplicitReloadAndSameUrlPostCannotRetainNoticeInIdle() {
        val notice = SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        val initial = ClearReloadNotices(ClearReloadRetentionState.AWAITING_RELOAD_FINISH, notice, true)
        val settled = initial.copy(phase = initial.phase.onPageFinished(entry, entry))
        val explicit = settled.onExplicitNavigation(false)
        val empty = ClearReloadNotices(ClearReloadRetentionState.IDLE, null, null)
        assertEquals(empty, explicit)
        assertEquals(empty, explicit.onNavigationStarted(entry, entry, false).onNavigationStarted(entry, entry, false))
        val idleWithLegacyPayload = initial.copy(phase = ClearReloadRetentionState.IDLE)
        assertEquals(empty, idleWithLegacyPayload.onNavigationStarted(entry, entry, false))
        assertEquals(empty, idleWithLegacyPayload.onExplicitNavigation(false))
    }

    @Test
    fun seededExplicitNavigationAndSameUrlPostDismissNoticesExceptSuppressedSiteFailure() {
        val random = Random(0x120805)
        repeat(96) {
            val url = "$entry?case=${random.nextInt()}"
            val suppressed = random.nextBoolean()
            val site = if (suppressed) SiteClearResult.FAILED else SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
            val initial = ClearReloadNotices(ClearReloadRetentionState.AWAITING_RELOAD_FINISH, site, random.nextBoolean())
            val settled = initial.copy(phase = initial.phase.onPageFinished(url, url))
            val expected = ClearReloadNotices(ClearReloadRetentionState.IDLE, site.takeIf { suppressed }, null)
            var notices = settled.onExplicitNavigation(suppressed)
            assertEquals(expected, notices)
            repeat(random.nextInt(1, 6)) {
                notices = notices.onNavigationStarted(url, url, suppressed)
                assertEquals(expected, notices)
            }
            assertEquals(expected, settled.copy(phase = ClearReloadRetentionState.IDLE).onNavigationStarted(url, url, suppressed))
        }
    }

}
