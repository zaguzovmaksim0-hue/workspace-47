package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.SiteClearResult
import org.junit.Assert.assertEquals
import org.junit.Test

class CurrentSiteClearCompletionTest {
    @Test
    fun explicitSiteClearPublishesPartialResultButNeverReloadsAfterFailure() {
        val partial = SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
        val failed = SiteClearResult.FAILED
        val scenarios = listOf<Pair<SiteClearResult,
            () -> SiteClearResult>>(
            partial to { partial }, failed to { failed }, failed to { error("platform deletion failed") },
        )
        for ((expected, clear) in scenarios) {
            val events = mutableListOf<String>()
            var published: SiteClearResult? = null
            completeCurrentSiteClear(
                clear = clear,
                publish = { published = it; events += "publish" },
                reload = { events += "reload" },
                onFailure = { events += "failure" },
            )
            assertEquals(expected, published)
            assertEquals(listOf("publish", if (expected == partial) "reload" else "failure"), events)
        }
    }

}
