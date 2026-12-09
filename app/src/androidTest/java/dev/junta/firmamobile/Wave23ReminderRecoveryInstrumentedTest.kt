package dev.junta.firmamobile

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import dev.junta.firmamobile.ui.ReminderSettingsState
import dev.junta.firmamobile.ui.certificateReminderSettings
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave23ReminderRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun retryAndReturnFromSettingsRecoverWithoutPermissionLaunch() {
        var snapshot = ReminderSettingsSnapshot(false, true, true, true)
        var prompts = 0
        var opened = 0
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = { snapshot.copy(enabled = it) },
        )
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    prompts++
                    dispatchResult(requestCode, false)
                }
            }
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val config = Configuration(LocalConfiguration.current)
                    val density = LocalDensity.current.density * config.screenWidthDp / 320f
                    config.screenWidthDp = 320
                    config.fontScale = 2f
                    CompositionLocalProvider(
                        LocalConfiguration provides config,
                        LocalDensity provides Density(density, 2f),
                        LocalActivityResultRegistryOwner provides owner,
                    ) {
                        JuntaFirmaTheme {
                            certificateReminderSettings(settings) { opened++ }
                        }
                    }
                }
            }
            val toggle = rule.onNodeWithTag("certificate-reminder-toggle")
            val retry = rule.onNodeWithTag("certificate-reminder-retry")
            val system = rule.onNodeWithTag("certificate-reminder-system-settings")
            val readiness = rule.onNodeWithTag("certificate-reminder-readiness")
            val close = rule.onNodeWithTag("certificate-reminder-close")
            rule.waitUntil(timeoutMillis = 5_000) { settings.state.isLoaded }
            rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
            toggle.performScrollTo().assertIsDisplayed().assertIsOff()
            readiness.assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(0, prompts)
                snapshot = snapshot.copy(failed = false)
            }
            retry.performScrollTo().assertIsDisplayed().performClick()
            retry.assertDoesNotExist()
            system.performScrollTo().assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(1, opened) }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity {
                snapshot = ReminderSettingsSnapshot(true, false, false, false, ReminderReadiness.DuePending)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            rule.waitUntil(timeoutMillis = 5_000) { settings.state.enabled }
            toggle.performScrollTo().assertIsDisplayed().assertIsOn()
            readiness.performScrollTo().assertIsDisplayed()
            system.assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.waitUntil(timeoutMillis = 5_000) { !settings.state.enabled && !settings.state.busy }
            toggle.assertIsOff()
            close.assertIsDisplayed().performClick()
            toggle.assertDoesNotExist()
            rule.runOnIdle { assertEquals(0, prompts) }
        }
    }
}
