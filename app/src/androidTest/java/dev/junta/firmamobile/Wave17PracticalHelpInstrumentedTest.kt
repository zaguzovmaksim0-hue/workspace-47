package dev.junta.firmamobile

import android.os.StrictMode
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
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
    fun helpUsesLocalResourcesAndBackDoesNotLaunchOrMutateAnything() {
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
                openHelp()
                for (topic in listOf("identify", "autofirma", "receipts", "offline")) {
                    rule.onNodeWithTag("wave17-help-$topic-title").performScrollTo().assertIsDisplayed()
                    rule.onNodeWithTag("wave17-help-$topic-body").performScrollTo().assertIsDisplayed()
                }
                rule.onNodeWithTag("wave17-help-disclaimer").performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("wave17-help-close").assertIsDisplayed().performClick()
                rule.onNodeWithTag("wave17-practical-help-dialog").assertDoesNotExist()
                openHelp()
                pressBack()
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
