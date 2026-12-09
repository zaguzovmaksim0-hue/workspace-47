package dev.junta.firmamobile

import android.os.StrictMode
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.ui.CertificateReminderSettingsUiState
import dev.junta.firmamobile.ui.certificateReminderSettingsDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave18ReminderReadinessInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun localReadinessAndBlockedPriorityWithoutNetworkOrRealCertificate() {
        val state = mutableStateOf(
            CertificateReminderSettingsUiState(
                enabled = true, isLoaded = true, readiness = ReminderReadiness.NoCertificateMetadata,
            ),
        )
        val actions = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var previous: StrictMode.ThreadPolicy
            lateinit var done: String
            lateinit var blocked: String
            scenario.onActivity { activity ->
                done = activity.getString(R.string.certificate_reminder_done)
                blocked = activity.getString(R.string.certificate_reminder_blocked)
                previous = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(
                    StrictMode.ThreadPolicy.Builder(previous).detectNetwork().penaltyDeathOnNetwork().build(),
                )
                activity.setContent {
                    JuntaFirmaTheme {
                        certificateReminderSettingsDialog(
                            state.value, { actions += "toggle" }, { actions += "settings" }, { actions += "done" },
                        )
                    }
                }
            }
            try {
                for (readiness in listOf(
                    ReminderReadiness.NoCertificateMetadata,
                    ReminderReadiness.UnreadableMetadata,
                    ReminderReadiness.NextScheduled(LocalDate.parse("2026-11-16")),
                    ReminderReadiness.DuePending,
                    ReminderReadiness.NoUpcomingWindow,
                )) {
                    rule.runOnIdle { state.value = state.value.copy(readiness = readiness) }
                    rule.onNodeWithTag("certificate-reminder-readiness").performScrollTo().assertIsDisplayed()
                }
                rule.runOnIdle { state.value = state.value.copy(blocked = true) }
                rule.onNodeWithTag("certificate-reminder-readiness").assertDoesNotExist()
                rule.onNodeWithText(blocked).performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(done).performClick()
                rule.runOnIdle { assertTrue(actions == listOf("done")) }
            } finally {
                scenario.onActivity { StrictMode.setThreadPolicy(previous) }
            }
        }
    }
}
