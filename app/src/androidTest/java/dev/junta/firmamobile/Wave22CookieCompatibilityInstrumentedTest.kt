package dev.junta.firmamobile

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.ui.rememberCookieCompatibilityMenu
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave22CookieCompatibilityInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun compactDoubleFontDisclosureAndCancelUseLocalSession() {
        val admitted = mutableStateOf(true)
        val epoch = mutableStateOf(5L)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var owned: TrustedJuntaWebView? = null
            lateinit var activity: ComponentActivity
            wave22WithCleanup({
                scenario.onActivity { owned?.destroy() }
                awaitBrowserFixtureCookieCleanup(scenario)
            }) {
                scenario.onActivity {
                    activity = it
                    owned = TrustedJuntaWebView(it)
                }
                val view = checkNotNull(owned)
                awaitBrowserFixtureCookieCleanup(scenario)
                scenario.onActivity {
                    assertTrue(
                        "The local root must be available before composing the menu",
                        view.thirdPartyCookies.available,
                    )
                    it.setContent {
                        val compact = Configuration(LocalConfiguration.current).apply {
                            screenWidthDp = 320
                            fontScale = 2f
                        }
                        CompositionLocalProvider(
                            LocalConfiguration provides compact,
                            LocalDensity provides Density(LocalDensity.current.density, 2f),
                        ) {
                            JuntaFirmaTheme {
                                rememberCookieCompatibilityMenu(
                                    view.thirdPartyCookies, { epoch.value }, { admitted.value },
                                )?.let { menu ->
                                    TextButton(menu.onClick, modifier = Modifier.testTag("cookie-menu-fixture")) {
                                        Text(stringResource(menu.label))
                                    }
                                }
                            }
                        }
                    }
                }
                val menu = rule.onNodeWithTag("cookie-menu-fixture")
                val confirm = rule.onNodeWithTag("cookie-compatibility-confirm")
                val cancel = rule.onNodeWithTag("cookie-compatibility-cancel")
                val details = rule.onNodeWithTag("cookie-compatibility-details")
                val toggle = rule.onNodeWithTag("cookie-compatibility-details-toggle")
                menu.assertIsDisplayed().performClick()
                details.assertDoesNotExist()
                for (id in listOf(R.string.wave22_cookie_purpose, R.string.wave22_cookie_effect)) {
                    rule.onNodeWithText(activity.getString(id)).performScrollTo().assertIsDisplayed()
                }
                toggle.performScrollTo().assertIsDisplayed().performClick()
                details.assertExists()
                confirm.assertIsDisplayed()
                cancel.assertIsDisplayed()
                assertTrue(confirm.getUnclippedBoundsInRoot().height >= 48.dp)
                assertTrue(cancel.getUnclippedBoundsInRoot().height >= 48.dp)
                toggle.performScrollTo().performClick()
                details.assertDoesNotExist()
                cancel.performClick()
                rule.runOnIdle { assertFalse(view.thirdPartyCookies.enabled) }
                menu.performClick()
                details.assertDoesNotExist()
                rule.runOnIdle { epoch.value++ }
                confirm.assertDoesNotExist()
                rule.runOnIdle { assertFalse(view.thirdPartyCookies.enabled) }
                menu.performClick()
                confirm.assertIsDisplayed()
                rule.runOnIdle { admitted.value = false }
                confirm.assertDoesNotExist()
                rule.runOnIdle { assertFalse(view.thirdPartyCookies.enabled) }
            }
        }
    }
}
