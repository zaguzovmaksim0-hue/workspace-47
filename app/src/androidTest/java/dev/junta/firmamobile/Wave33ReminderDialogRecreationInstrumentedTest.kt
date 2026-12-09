package dev.junta.firmamobile

import android.Manifest
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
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
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave33ReminderDialogRecreationInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun openDialogRefreshesAndExplicitlyClosedDialogStaysClosed() = atCompactDoubleFont {
        val fixture = Fixture(
            ReminderSettingsSnapshot(true, false, false, false, ReminderReadiness.NoCertificateMetadata),
        )
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            fixture.attach(scenario)
            waitLoaded(fixture)
            rule.onNodeWithTag(OPEN).performClick()
            reachable(TOGGLE).assertIsOn()
            reachable(READINESS).assertTextEquals(string(scenario, R.string.wave18_reminder_no_metadata))
            rule.runOnIdle {
                fixture.snapshot = fixture.snapshot.copy(readiness = ReminderReadiness.DuePending)
            }
            fixture.recreate(scenario)
            waitLoaded(fixture)
            reachable(TOGGLE).assertIsOn()
            reachable(READINESS).assertTextEquals(string(scenario, R.string.wave18_reminder_due_pending))
            reachable(CLOSE, scroll = false).performClick()
            rule.onNode(isDialog()).assertDoesNotExist()
            fixture.recreate(scenario)
            waitLoaded(fixture)
            rule.onNode(isDialog()).assertDoesNotExist()
            rule.onNodeWithTag(OPEN).assertIsDisplayed()
            rule.runOnIdle {
                assertEquals(0, fixture.launches)
                assertEquals(emptyList<Boolean>(), fixture.finishes)
            }
        }
    }

    @Test
    fun permissionWaitSurvivesRecreationWithoutDuplicateLaunchOrFinish() = atCompactDoubleFont {
        val fixture = Fixture(
            ReminderSettingsSnapshot(false, true, true, true, ReminderReadiness.NoCertificateMetadata),
        )
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            fixture.attach(scenario)
            waitLoaded(fixture)
            rule.onNodeWithTag(OPEN).performClick()
            reachable(SYSTEM).assertIsEnabled().performClick()
            rule.runOnIdle {
                assertEquals(1, fixture.settingsOpened)
                fixture.snapshot = fixture.snapshot.copy(failed = false)
            }
            reachable(RETRY).assertIsEnabled().performClick()
            dialogNode(RETRY).assertDoesNotExist()
            reachable(TOGGLE).assertIsOff().performClick()
            rule.waitUntil(TIMEOUT) { fixture.launches == 1 }
            reachable(TOGGLE).assertIsNotEnabled()
            reachable(CLOSE, scroll = false).assertIsEnabled()
            rule.runOnIdle {
                assertEquals(emptyList<Boolean>(), fixture.finishes)
                fixture.snapshot = fixture.snapshot.copy(readiness = ReminderReadiness.DuePending)
            }

            fixture.recreate(scenario)
            waitLoaded(fixture)
            reachable(TOGGLE).assertIsNotEnabled().assertIsOff()
            reachable(CLOSE, scroll = false).assertIsEnabled()
            rule.runOnIdle {
                assertTrue(fixture.state.state.waitingPermission)
                assertEquals(ReminderReadiness.DuePending, fixture.state.state.readiness)
                assertEquals(1, fixture.launches)
                assertEquals(emptyList<Boolean>(), fixture.finishes)
                fixture.snapshot = fixture.snapshot.copy(needsPermission = false, blocked = false)
                fixture.registry.complete(checkNotNull(fixture.requestCode), granted = true)
            }

            rule.waitUntil(TIMEOUT) { fixture.state.state.enabled && !fixture.state.state.busy }
            reachable(TOGGLE).assertIsEnabled().assertIsOn()
            reachable(READINESS).assertTextEquals(string(scenario, R.string.wave18_reminder_due_pending))
            dialogNode(SYSTEM).assertDoesNotExist()
            fixture.recreate(scenario)
            waitLoaded(fixture)
            reachable(TOGGLE).assertIsEnabled().assertIsOn()
            rule.runOnIdle {
                assertEquals(1, fixture.prepares)
                assertEquals(1, fixture.launches)
                assertEquals(listOf(true), fixture.finishes)
                assertTrue(!fixture.state.state.waitingPermission)
            }
            reachable(CLOSE, scroll = false).performClick()
            rule.onNode(isDialog()).assertDoesNotExist()
        }
    }

    // Each host gets fresh UI state and a fresh registry. Only the registry bundle and
    // the Activity's own saved instance state cross recreation, not the reminder state.
    private class Fixture(var snapshot: ReminderSettingsSnapshot) {
        var launches = 0
        var prepares = 0
        var settingsOpened = 0
        var requestCode: Int? = null
        val finishes = mutableListOf<Boolean>()
        lateinit var state: ReminderSettingsState
        lateinit var registry: PermissionRegistry

        fun attach(scenario: ActivityScenario<ComponentActivity>, registryState: Bundle? = null) {
            scenario.onActivity { activity ->
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                assertEquals(2f, activity.resources.configuration.fontScale, 0f)
                state = ReminderSettingsState(
                    load = { snapshot },
                    persist = {
                        finishes += it
                        snapshot = snapshot.copy(enabled = it)
                        snapshot
                    },
                    preparePermissionRequest = {
                        prepares++
                        true
                    },
                )
                registry = PermissionRegistry { code ->
                    launches++
                    requestCode = code
                }
                registryState?.let { registry.onRestoreInstanceState(it) }
                val owner = object : ActivityResultRegistryOwner {
                    override val activityResultRegistry = registry
                }
                val currentState = state
                // Stable view ID lets Compose consume its restored SavedStateRegistry entry
                // even though the test installs content after ActivityScenario.recreate().
                activity.setContentView(ComposeView(activity).apply {
                    id = android.R.id.custom
                    setContent {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                            JuntaFirmaTheme {
                                certificateReminderSettings(currentState) { settingsOpened++ }
                            }
                        }
                    }
                })
            }
        }

        fun recreate(scenario: ActivityScenario<ComponentActivity>) {
            val oldState = state
            val oldRegistry = registry
            val saved = Bundle()
            scenario.onActivity { oldRegistry.onSaveInstanceState(saved) }
            scenario.recreate()
            attach(scenario, saved)
            assertNotSame(oldState, state)
            assertNotSame(oldRegistry, registry)
        }
    }

    private class PermissionRegistry(private val launched: (Int) -> Unit) : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            assertTrue(contract is ActivityResultContracts.RequestPermission)
            assertEquals(Manifest.permission.POST_NOTIFICATIONS, input)
            launched(requestCode)
        }

        fun complete(requestCode: Int, granted: Boolean) {
            assertTrue(dispatchResult(requestCode, granted))
        }
    }

    private fun waitLoaded(fixture: Fixture) {
        rule.waitUntil(TIMEOUT) { fixture.state.state.isLoaded }
        rule.waitForIdle()
    }

    private fun string(scenario: ActivityScenario<ComponentActivity>, res: Int): String {
        lateinit var value: String
        scenario.onActivity { value = it.getString(res) }
        return value
    }

    private fun dialogNode(tag: String): SemanticsNodeInteraction =
        rule.onNode(hasTestTag(tag) and hasAnyAncestor(isDialog()))

    private fun reachable(tag: String, scroll: Boolean = true): SemanticsNodeInteraction {
        val node = dialogNode(tag)
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
        assertEquals(2f, node.fetchSemanticsNode().layoutInfo.density.fontScale, 0f)
        return node
    }

    private fun atCompactDoubleFont(test: () -> Unit) {
        val originalScale = shell("settings get system font_scale").trim()
        val originalConfig = instrumentation.targetContext.resources.configuration
        val originalFont = originalConfig.fontScale
        val originalWidth = originalConfig.screenWidthDp
        val size = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val density = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0f)
            rule.waitUntil(TIMEOUT) {
                val config = instrumentation.targetContext.resources.configuration
                config.screenWidthDp == 320 && config.fontScale == 2f
            }
            test()
        } finally {
            try {
                if (originalScale == "null") shell("settings delete system font_scale")
                else shell("settings put system font_scale $originalScale")
            } finally {
                try {
                    shell("wm size ${size ?: "reset"}")
                } finally {
                    shell("wm density ${density ?: "reset"}")
                }
            }
            assertEquals(originalScale, shell("settings get system font_scale").trim())
            assertEquals(size, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(density, overrideValue("wm density", "Override density", Regex("[0-9]+")))
            rule.waitUntil(TIMEOUT) {
                val config = instrumentation.targetContext.resources.configuration
                config.fontScale == originalFont && config.screenWidthDp == originalWidth
            }
        }
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private companion object {
        const val TIMEOUT = 25_000L
        const val OPEN = "open-certificate-reminder-settings"
        const val TOGGLE = "certificate-reminder-toggle"
        const val READINESS = "certificate-reminder-readiness"
        const val SYSTEM = "certificate-reminder-system-settings"
        const val RETRY = "certificate-reminder-retry"
        const val CLOSE = "certificate-reminder-close"
    }
}
