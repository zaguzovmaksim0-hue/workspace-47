package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import dev.junta.firmamobile.ui.ReminderSettingsState
import dev.junta.firmamobile.ui.certificateReminderSettings
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave23ReminderRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun retryAndReturnFromSettingsRecoverWithoutPermissionLaunch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previous = shell("settings get system font_scale").trim()
        val previousScale = context.resources.configuration.fontScale
        check(previous == "null" || previous.toFloatOrNull()?.isFinite() == true)
        var primary: Throwable? = null
        try {
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0.01f)
            rule.waitUntil(timeoutMillis = 25_000L) {
                context.resources.configuration.fontScale >= 1.99f
            }
            exerciseRecovery()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                if (previous == "null") shell("settings delete system font_scale")
                else shell("settings put system font_scale $previous")
                val restored = shell("settings get system font_scale").trim()
                if (previous == "null") assertEquals("null", restored)
                else assertEquals(previous.toFloat(), restored.toFloat(), 0f)
                rule.waitUntil(timeoutMillis = 25_000L) {
                    context.resources.configuration.fontScale == previousScale
                }
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun dialogNode(tag: String): SemanticsNodeInteraction =
        rule.onNode(hasTestTag(tag) and hasAnyAncestor(isDialog()))

    private fun assertDoubleFontScale(node: SemanticsNodeInteraction) {
        val actual = node.fetchSemanticsNode().layoutInfo.density.fontScale
        assertTrue("Expected real 200% font scale, got $actual", actual >= 1.99f)
    }

    private fun exerciseRecovery() {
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
                assertTrue(activity.resources.configuration.fontScale >= 1.99f)
                activity.setContent {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                        JuntaFirmaTheme {
                            certificateReminderSettings(settings) { opened++ }
                        }
                    }
                }
            }
            val toggle = dialogNode("certificate-reminder-toggle")
            val retry = dialogNode("certificate-reminder-retry")
            val system = dialogNode("certificate-reminder-system-settings")
            val readiness = dialogNode("certificate-reminder-readiness")
            val close = dialogNode("certificate-reminder-close")
            rule.waitUntil(timeoutMillis = 5_000) { settings.state.isLoaded }
            rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
            assertDoubleFontScale(rule.onNode(isDialog(), useUnmergedTree = true))
            assertDoubleFontScale(toggle)
            assertDoubleFontScale(retry)
            assertDoubleFontScale(close)
            toggle.performScrollTo().assertIsDisplayed().assertIsOff()
            readiness.assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(0, prompts)
                snapshot = snapshot.copy(failed = false)
            }
            retry.performScrollTo().assertIsDisplayed().performClick()
            retry.assertDoesNotExist()
            assertDoubleFontScale(system)
            system.performScrollTo().assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(1, opened) }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity {
                snapshot = ReminderSettingsSnapshot(true, false, false, false, ReminderReadiness.DuePending)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            rule.waitUntil(timeoutMillis = 5_000) { settings.state.enabled }
            assertDoubleFontScale(toggle)
            assertDoubleFontScale(readiness)
            toggle.performScrollTo().assertIsDisplayed().assertIsOn()
            readiness.performScrollTo().assertIsDisplayed()
            system.assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.waitUntil(timeoutMillis = 5_000) { !settings.state.enabled && !settings.state.busy }
            toggle.assertIsOff()
            close.assertIsDisplayed().performClick()
            toggle.assertDoesNotExist()
            rule.onNode(isDialog()).assertDoesNotExist()
            rule.runOnIdle { assertEquals(0, prompts) }
        }
    }
}
