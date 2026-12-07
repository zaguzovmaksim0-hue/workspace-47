package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.ClientCertPreferenceClearResult
import dev.junta.firmamobile.browser.SiteClearResult
import org.junit.Assert.assertEquals
import org.junit.Test

class UnboundSessionClearCompletionTest {
    @Test
    fun failedOriginIsDisclosedAndBrowserStaysEvenAfterPreferencesClear() {
        assertEquals(
            listOf("notice:${R.string.browser_clear_current_site_failed}"),
            effects(SiteClearResult.FAILED, ClientCertPreferenceClearResult.CLEARED),
        )
    }

    @Test
    fun limitedOriginIsDisclosedBeforeBrowserExit() {
        assertEquals(
            listOf("notice:${R.string.browser_clear_session_limited}", "exit"),
            effects(
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                ClientCertPreferenceClearResult.CLEARED,
            ),
        )
    }

    @Test
    fun preferenceFailureDoesNotHideEitherOriginOutcomeOrExit() {
        val expected = mapOf(
            SiteClearResult.FAILED to R.string.browser_clear_current_site_failed,
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE to R.string.browser_clear_session_limited,
        )
        expected.forEach { (origin, notice) ->
            assertEquals(
                listOf("notice:$notice", "preference failure"),
                effects(origin, ClientCertPreferenceClearResult.FAILED),
            )
        }
    }

    private fun effects(origin: SiteClearResult, preferences: ClientCertPreferenceClearResult): List<String> =
        buildList {
            completeUnboundSessionClear(
                origin,
                preferences,
                notify = { add("notice:$it") },
                onPreferenceFailure = { add("preference failure") },
                onExitBrowser = { add("exit") },
            )
        }
}
