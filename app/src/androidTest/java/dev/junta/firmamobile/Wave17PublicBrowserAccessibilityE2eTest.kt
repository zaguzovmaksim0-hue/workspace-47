package dev.junta.firmamobile

import android.view.KeyEvent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.BrowserLayout
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real browser chrome and dialog, with a network-free stand-in for the page. */
@RunWith(AndroidJUnit4::class)
class Wave17PublicBrowserAccessibilityE2eTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun portraitAtNormalFontScale() = withBrowser(1f, false)

    @Test
    fun portraitAtDoubleFontScale() = withBrowser(2f, false)

    @Test
    fun compactLandscapeAtDoubleFontScale() = withBrowser(2f, true)

    private fun withBrowser(fontScale: Float, landscape: Boolean) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
            else Configuration.ORIENTATION_PORTRAIT
            scenario.onActivity { activity ->
                if (activity.resources.configuration.orientation != orientation) {
                    activity.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }
            rule.waitUntil(timeoutMillis = 5_000) {
                var ready = false
                scenario.onActivity { ready = it.resources.configuration.orientation == orientation }
                ready
            }
            lateinit var labels: Map<Int, String>
            scenario.onActivity { activity ->
                labels = LABEL_IDS.associateWith { activity.getString(it) }
                activity.setContent {
                    val density = LocalDensity.current
                    val configuration = Configuration(LocalConfiguration.current).apply {
                        // Exercise the short-height policy even on a large landscape emulator.
                        if (landscape) screenHeightDp = minOf(screenHeightDp, COMPACT_HEIGHT_DP)
                    }
                    CompositionLocalProvider(
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(density.density, fontScale),
                    ) {
                        JuntaFirmaTheme {
                            publicBrowserFixture()
                        }
                    }
                }
            }
            assertChrome(labels, landscape)
            openFromMenu(labels)
            assertSiteInformation(labels, landscape)
            rule.onNodeWithTag("browser-site-information-close")
                .assertIsDisplayed().assertHasClickAction()
                .assertTextContains(labels.getValue(R.string.close)).performClick()
            assertRecovered(labels, landscape)

            if (landscape) {
                rule.onNodeWithTag("browser-certificate-site-information")
                    .assertHasClickAction().performClick()
            } else {
                rule.onNodeWithTag("browser_bottom_bar").assertHasClickAction().performClick()
            }
            rule.onNodeWithTag("browser-site-information").assertIsDisplayed()
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            rule.waitForIdle()
            assertRecovered(labels, landscape)
        }
    }

    private fun assertChrome(labels: Map<Int, String>, compact: Boolean) {
        rule.onNodeWithTag("browser_toolbar").assertIsDisplayed()
        rule.onNodeWithTag("browser_address_label").assertIsDisplayed().assertTextContains(HOST)
        ACTION_IDS.forEach { id ->
            rule.onNodeWithContentDescription(labels.getValue(id))
                .assertIsDisplayed().assertHasClickAction()
        }
        rule.onNodeWithTag("wave17-local-page").assertIsDisplayed()
        if (compact) {
            rule.onNodeWithTag("browser_bottom_bar").assertDoesNotExist()
            rule.onNodeWithTag("browser-certificate-site-information").assertIsDisplayed()
        } else {
            rule.onNodeWithTag("browser_bottom_bar").assertIsDisplayed()
            rule.onNodeWithTag("browser-certificate-site-information").assertDoesNotExist()
        }
    }

    private fun openFromMenu(labels: Map<Int, String>) {
        rule.onNodeWithContentDescription(labels.getValue(R.string.browser_action_more)).performClick()
        rule.onNodeWithText(labels.getValue(R.string.browser_site_information))
            .assertIsDisplayed().assertHasClickAction().performClick()
    }

    private fun assertSiteInformation(labels: Map<Int, String>, compact: Boolean) {
        rule.onNodeWithTag("browser-site-information").assertIsDisplayed()
        rule.onNodeWithTag("browser_profile_title").performScrollTo().assertIsDisplayed().assertTextContains(HOST)
        val status = rule.onNodeWithTag("browser_profile_status")
        status.performScrollTo().assertIsDisplayed().assertTextContains(HOST, substring = true)
        if (compact) {
            status.assertTextContains(labels.getValue(R.string.browser_no_unlocked_certificate), substring = true)
        }
        rule.onNodeWithTag("public-browsing-notice").assertExists()
        rule.onNodeWithText(labels.getValue(R.string.browser_consent_title))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(labels.getValue(R.string.browser_consent_explanation))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(labels.getValue(R.string.wave12_portal_info_sign_in))
            .performScrollTo().assertIsDisplayed()
        // Scroll back to the host after visiting the last paragraph.
        rule.onNodeWithTag("browser_profile_title").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("browser-site-information-copy")
            .assertIsDisplayed().assertHasClickAction()
            .assertTextContains(labels.getValue(R.string.wave12_portal_info_copy))
    }

    private fun assertRecovered(labels: Map<Int, String>, compact: Boolean) {
        rule.onNodeWithTag("browser-site-information").assertDoesNotExist()
        rule.onNodeWithTag("public-browsing-notice").assertDoesNotExist()
        assertChrome(labels, compact)
    }

    private companion object {
        const val HOST = "a.example"
        const val COMPACT_HEIGHT_DP = 320
        val ACTION_IDS = listOf(
            R.string.browser_action_back, R.string.browser_action_home,
            R.string.browser_action_reload, R.string.browser_action_more,
        )
        val LABEL_IDS = ACTION_IDS + listOf(
            R.string.browser_site_information, R.string.browser_no_unlocked_certificate,
            R.string.browser_consent_title, R.string.browser_consent_explanation,
            R.string.wave12_portal_info_sign_in, R.string.wave12_portal_info_copy, R.string.close,
        )
    }
}

@androidx.compose.runtime.Composable
private fun publicBrowserFixture() {
    BrowserLayout(
        certificateOwner = "",
        currentUrl = "https://a.example/form",
        profileName = null,
        certificateAvailable = false,
        browserInsets = WindowInsets(0, 0, 0, 0),
        imeVisible = false,
        onBack = {},
        onHome = {},
        onReload = {},
        onChangeCertificate = {},
        onLockCertificate = {},
        onClearCurrentSite = {},
        onClearSession = {},
        onDeleteAllBrowserData = {},
    ) { modifier ->
        Box(modifier.testTag("wave17-local-page")) {
            Text("Local fixture")
        }
    }
}
