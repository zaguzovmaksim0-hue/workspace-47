package dev.junta.firmamobile

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag

/** RESUMED can precede initializeReadyContent(), which replaces the loading composition. */
internal fun ComposeTestRule.awaitReadyHomeBeforeReplacingContent() {
    waitUntil(timeoutMillis = 15_000) {
        onAllNodesWithTag("home-scroll").fetchSemanticsNodes().size == 1
    }
}
