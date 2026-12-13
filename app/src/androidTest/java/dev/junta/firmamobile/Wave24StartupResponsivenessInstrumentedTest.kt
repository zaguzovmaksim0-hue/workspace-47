package dev.junta.firmamobile

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave24StartupResponsivenessInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun catalogAcceptsSearchBeforeSigningGateOpens() {
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        app.beforeSigningWarmupForTest = {
            entered.complete(Unit)
            release.await()
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                awaitTag("signing-warmup-pending")
                assertTrue(entered.isCompleted)
                rule.onNodeWithTag("jfm-certificate-card").assertDoesNotExist()
                rule.onNodeWithTag("browse-without-certificate").performClick()
                awaitTag("catalog-list")
                rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag("public-web-address"))
                rule.onNodeWithTag("public-web-address").performTextReplacement("Madrid")
                rule.onNodeWithTag("public-web-address").assertTextContains("Madrid")
                assertFalse(release.isCompleted)

                release.complete(Unit)
                rule.onNodeWithTag("catalog-list").performScrollToIndex(0)
                rule.onNodeWithTag("public-web-address").performImeAction()
                awaitTag("shell-tab-Home")
                rule.onNodeWithTag("shell-tab-Home").performClick()
                awaitTag("jfm-certificate-card")
                rule.onNodeWithTag("signing-warmup-pending").assertDoesNotExist()
                app.warmedSigningProvider()
            }
        } finally {
            release.complete(Unit)
            app.beforeSigningWarmupForTest = null
        }
    }

    private fun awaitTag(tag: String) {
        rule.waitUntil(20_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }
    }
}
