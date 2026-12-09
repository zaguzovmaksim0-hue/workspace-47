package dev.junta.firmamobile

import android.os.StrictMode
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave17PracticalHelpInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun helpUsesLocalResourcesAndBackDoesNotLaunchOrMutateAnything() = exerciseHelp(fontScale = 1f)

    @Test
    fun largeTextTopicsReachableWithOneSelectionAndDismissible() = exerciseHelp(fontScale = 2f)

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
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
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
            }
            try {
                openHelp()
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
                openHelp()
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

    private fun openHelp() {
        rule.onNodeWithTag("home-practical-help-button").performScrollTo().performClick()
        rule.onNodeWithTag("wave17-practical-help-dialog").assertIsDisplayed()
    }
}
