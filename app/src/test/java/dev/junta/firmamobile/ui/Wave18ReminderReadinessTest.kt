package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateExpiryReminder
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import dev.junta.firmamobile.certificate.reminderReadiness
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w360dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave18ReminderReadinessTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun readinessAndPriority() = exercise(1f)

    @Test
    @Config(qualifiers = "es-rES-w568dp-h320dp-land-mdpi")
    fun readinessAndDismissReachableInLandscapeAt200Percent() = exercise(2f)

    @Test
    fun publishPreservesReadinessAndDenialWins() = runTest {
        val planned = ReminderReadiness.NextScheduled(LocalDate.parse("2026-11-16"))
        val settings = ReminderSettingsState(
            load = { ReminderSettingsSnapshot(true, false, false, false, planned) },
            persist = { ReminderSettingsSnapshot(false, true, false, false, planned) },
        )
        settings.refresh()
        assertEquals(planned, settings.state.readiness)
        settings.save(false, denied = true)
        assertTrue(settings.state.blocked)
        assertEquals(planned, settings.state.readiness)
    }

    private fun exercise(scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        val context = RuntimeEnvironment.getApplication()
        val date = LocalDate.parse("2026-11-16")
        val threshold = date.atStartOfDay(ZoneOffset.UTC).toInstant()
        val reminder = CertificateExpiryReminder(7, threshold)
        val planned = reminderReadiness(reminder, threshold.minusSeconds(1), ZoneOffset.UTC)
        val due = reminderReadiness(reminder, threshold.plusSeconds(86400), ZoneOffset.UTC)
        val state = mutableStateOf(CertificateReminderSettingsUiState(enabled = true, isLoaded = true))
        var dismissed = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                JuntaFirmaTheme {
                    certificateReminderSettingsDialog(state.value, {}, {}, { dismissed = true })
                }
            }
        }
        val formatted = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(context.resources.configuration.locales[0]))
        val cases = listOf(
            ReminderReadiness.NoCertificateMetadata to context.getString(R.string.wave18_reminder_no_metadata),
            ReminderReadiness.UnreadableMetadata to context.getString(R.string.wave18_reminder_unreadable),
            ReminderReadiness.NoUpcomingWindow to context.getString(R.string.wave18_reminder_no_window),
            planned to context.getString(R.string.wave18_reminder_next_date, formatted),
            due to context.getString(R.string.wave18_reminder_due_pending),
        )
        for ((readiness, expected) in cases) {
            rule.runOnIdle { state.value = state.value.copy(readiness = readiness) }
            rule.onNodeWithTag("certificate-reminder-readiness").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(expected).assertExists()
        }
        rule.onNodeWithText(context.getString(R.string.wave18_reminder_next_date, formatted)).assertDoesNotExist()
        rule.runOnIdle { state.value = state.value.copy(blocked = true) }
        rule.onNodeWithTag("certificate-reminder-readiness").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.certificate_reminder_blocked)).performScrollTo().assertIsDisplayed()
        rule.runOnIdle { state.value = state.value.copy(blocked = false, failed = true) }
        rule.onNodeWithTag("certificate-reminder-readiness").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.certificate_reminder_save_failed)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.certificate_reminder_done)).performClick()
        rule.runOnIdle { assertTrue(dismissed) }
    }
}
