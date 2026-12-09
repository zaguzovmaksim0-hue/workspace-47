package dev.junta.firmamobile

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.ui.BrowserSiteInformationDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave21SiteInfoCopyInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun narrowDoubleFontDialogAllowsRepeatedCopyAndDismiss() {
        val host = mutableStateOf("a".repeat(63) + "." + "b".repeat(63) + ".example.es")
        val open = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var label: String
            lateinit var copied: String
            scenario.onActivity { activity ->
                label = activity.getString(R.string.wave12_portal_info_copy)
                copied = activity.getString(R.string.wave21_site_info_copied)
                activity.setContent {
                    val configuration = Configuration(LocalConfiguration.current)
                    val narrowDensity = LocalDensity.current.density * configuration.screenWidthDp / 320f
                    configuration.screenWidthDp = 320
                    configuration.fontScale = 2f
                    CompositionLocalProvider(
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(narrowDensity, 2f),
                    ) {
                        JuntaFirmaTheme {
                            if (open.value) BrowserSiteInformationDialog(null, host.value, "Current site") {
                                open.value = false
                            }
                        }
                    }
                }
            }
            val copy = rule.onNodeWithTag("browser-site-information-copy")
            val close = rule.onNodeWithTag("browser-site-information-close")
            val feedback = rule.onNodeWithTag("browser-site-information-copy-feedback")
            close.assertIsDisplayed().assertHasClickAction()
            val closeBounds = close.getUnclippedBoundsInRoot()
            copy.performScrollTo().assertIsDisplayed().assertTextEquals(label)
            val bounds = copy.getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
            repeat(2) {
                copy.performScrollTo().performClick()
                feedback.assertTextEquals(copied)
                copy.assertTextEquals(label)
                close.assertIsDisplayed()
                assertEquals(closeBounds, close.getUnclippedBoundsInRoot())
            }
            rule.runOnIdle { host.value = "" }
            copy.assertDoesNotExist()
            close.assertIsDisplayed().performClick()
            rule.onNodeWithTag("browser-site-information").assertDoesNotExist()
        }
    }
}
