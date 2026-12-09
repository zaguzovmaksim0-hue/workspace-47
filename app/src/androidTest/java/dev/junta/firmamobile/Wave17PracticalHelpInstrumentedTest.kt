package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import android.os.StrictMode
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave17PracticalHelpInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun helpUsesLocalResourcesAndBackDoesNotLaunchOrMutateAnything() = withSystemFontScale(1f) { exerciseHelp(1f) }

    @Test
    fun largeTextTopicsReachableWithOneSelectionAndDismissible() = withSystemFontScale(2f) { exerciseHelp(2f) }

    private fun exerciseHelp(fontScale: Float) {
        val events = mutableListOf<String>()
        // Synthetic host: no browser, real certificates, network fixtures or portal requests.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var previousPolicy: StrictMode.ThreadPolicy
            scenario.onActivity { activity ->
                previousPolicy = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(
                    StrictMode.ThreadPolicy.Builder(previousPolicy).detectNetwork().penaltyDeathOnNetwork().build(),
                )
                activity.setContent {
                    JuntaFirmaTheme {
                        AppRoot(
                            state = CertificateUiState.NoCertificate(),
                            onSelectCertificate = { events += "select" },
                            onUnlock = { _, _ -> events += "unlock" },
                            onRestoreSavedUnlock = { events += "restore" },
                            onLock = { events += "lock" },
                            onForget = { events += "forget" },
                            onContinue = { events += "continue" },
                            onLeaveCertificateSurface = { events += "leave" },
                        )
                    }
                }
            }
            try {
                openHelp(fontScale)
                for (topic in listOf("identify", "autofirma", "receipts", "offline")) {
                    rule.onNodeWithTag("wave22-help-jump-$topic").performScrollTo()
                        .assertIsDisplayed().assertHasClickAction().performClick()
                    // No scroll action on the target heading: one contents selection must reveal it.
                    rule.onNodeWithTag("wave17-help-$topic-title").assertIsDisplayed()
                        .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                    rule.onNodeWithTag("wave17-help-$topic-body").performScrollTo().assertIsDisplayed()
                    rule.onNodeWithTag("wave17-help-close").assertIsDisplayed()
                }
                rule.onNodeWithTag("wave17-help-disclaimer").performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("wave17-help-close").assertIsDisplayed().performClick()
                rule.onNodeWithTag("wave17-practical-help-dialog").assertDoesNotExist()
                openHelp(fontScale)
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                rule.onNodeWithTag("wave17-practical-help-dialog").assertDoesNotExist()
                rule.onNodeWithTag("browse-without-certificate").assertExists()
                rule.onNodeWithTag("open-legal-information").performScrollTo().assertIsDisplayed()
                rule.runOnIdle { assertTrue(events.isEmpty()) }
            } finally {
                scenario.onActivity { StrictMode.setThreadPolicy(previousPolicy) }
            }
        }
    }

    private fun withSystemFontScale(fontScale: Float, block: () -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val original = shell("settings get system font_scale")
        check(original == "null" || original.toFloatOrNull()?.let { it.isFinite() && it > 0 } == true)
        val originalScale = instrumentation.targetContext.resources.configuration.fontScale
        var primaryFailure: Throwable? = null
        try {
            shell("settings put system font_scale $fontScale")
            assertEquals(fontScale, shell("settings get system font_scale").toFloat(), 0f)
            // Settings persistence precedes the asynchronous resource configuration update.
            rule.waitUntil(timeoutMillis = 15_000) {
                instrumentation.targetContext.resources.configuration.fontScale == fontScale
            }
            block()
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            try {
                shell(if (original == "null") "settings delete system font_scale" else "settings put system font_scale $original")
                assertEquals("font_scale restoration failed", original, shell("settings get system font_scale"))
                rule.waitUntil(timeoutMillis = 15_000) {
                    instrumentation.targetContext.resources.configuration.fontScale == originalScale
                }
            } catch (cleanupFailure: Throwable) {
                val failure = primaryFailure
                if (failure == null) throw cleanupFailure
                if (failure !== cleanupFailure) failure.addSuppressed(cleanupFailure)
            }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }

    private fun openHelp(fontScale: Float) {
        rule.onNodeWithTag("home-practical-help-button").performScrollTo().performClick()
        val dialog = rule.onNodeWithTag("wave17-practical-help-dialog").assertIsDisplayed()
        // Read the density of the actual Dialog layout, not the host activity's composition.
        val dialogNode = dialog.fetchSemanticsNode()
        rule.runOnIdle {
            assertEquals("Dialog must use the requested system font scale", fontScale, dialogNode.layoutInfo.density.fontScale, 0f)
        }
    }
}
