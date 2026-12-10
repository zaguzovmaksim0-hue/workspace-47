package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The production Activity reinstalls its own content after recreation. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave36PracticalHelpRecreationInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val dialog get() = rule.onNodeWithTag("wave17-practical-help-dialog")

    @Test
    fun selectedTopicsAndDismissalsSurviveRecreationAt320Dp() = withNarrowDisplay {
        withFontScale(1f) { exercise(1f) }
    }

    @Test
    fun selectedTopicsAndDismissalsSurviveRecreationAtDoubleFont() = withNarrowDisplay {
        withFontScale(2f) { exercise(2f) }
    }

    private fun exercise(fontScale: Float) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitHelp()
            openHelp(fontScale)
            rule.onNodeWithTag("wave22-help-jump-receipts").performScrollTo().performClick()
            assertTopic(scenario, "receipts", R.string.wave22_help_receipts_steps)
            // Move away from the chosen anchor; recreation must restore the topic, not a raw pixel offset.
            rule.onNodeWithTag("wave22-help-jump-identify").performScrollTo()
            scenario.recreate()
            awaitHelp()
            dialog.assertIsDisplayed()
            assertTopic(scenario, "receipts", R.string.wave22_help_receipts_steps)
            rule.onNodeWithTag("wave17-help-close").assertIsDisplayed().performClick()
            dialog.assertDoesNotExist()
            scenario.recreate()
            awaitHelp()
            dialog.assertDoesNotExist()

            openHelp(fontScale)
            // Closing and reopening must reset the dialog to its first topic, not retain receipts.
            rule.onNodeWithTag("wave17-help-identify-title").assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            rule.onNodeWithTag("wave22-help-jump-offline").performScrollTo().performClick()
            assertTopic(scenario, "offline", R.string.wave22_help_offline_steps)
            rule.onNodeWithTag("wave22-help-jump-identify").performScrollTo()
            scenario.recreate()
            awaitHelp()
            dialog.assertIsDisplayed()
            assertTopic(scenario, "offline", R.string.wave22_help_offline_steps)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            dialog.assertDoesNotExist()
            scenario.recreate()
            awaitHelp()
            dialog.assertDoesNotExist()
        }
    }

    private fun awaitHelp() {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithTag("home-practical-help-button").fetchSemanticsNodes().size == 1
        }
    }

    private fun openHelp(fontScale: Float) {
        rule.onNodeWithTag("home-practical-help-button").performScrollTo().performClick()
        val node = dialog.assertIsDisplayed().fetchSemanticsNode()
        rule.runOnIdle {
            val density = node.layoutInfo.density
            assertEquals(fontScale, density.fontScale, 0f)
            assertEquals(320f, node.boundsInRoot.width / density.density, 1f)
        }
    }

    private fun assertTopic(scenario: ActivityScenario<MainActivity>, topic: String, bodyRes: Int) {
        // No scroll on the heading: the selected anchor must already be visible.
        rule.onNodeWithTag("wave17-help-$topic-title").assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        lateinit var body: String
        scenario.onActivity { body = it.getString(bodyRes) }
        rule.onNodeWithTag("wave17-help-$topic-body").performScrollTo().assertIsDisplayed()
            .assertTextEquals(body)
        rule.onNodeWithTag("wave17-help-close").assertIsDisplayed()
    }

    private fun withFontScale(scale: Float, block: () -> Unit) {
        val original = shell("settings get system font_scale")
        val originalScale = instrumentation.targetContext.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            shell("settings put system font_scale $scale")
            assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                val config = instrumentation.targetContext.resources.configuration
                config.fontScale == scale && config.screenWidthDp == 320
            }
            block()
        } finally {
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale"))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun withNarrowDisplay(block: () -> Unit) {
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            block()
        } finally {
            try {
                shell("wm size ${originalSize ?: "reset"}")
                assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            } finally {
                shell("wm density ${originalDensity ?: "reset"}")
                assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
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
    ).bufferedReader().use { it.readText().trim() }

    private companion object {
        const val TIMEOUT = 25_000L
    }
}
