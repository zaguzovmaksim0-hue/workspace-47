package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.ReminderReadiness
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class Wave23ReminderStatusPresentationTest {
    @Test
    fun allFlagCombinationsHaveOneStatusAndOnlySettledShowsSchedule() {
        val readiness = listOf(
            ReminderReadiness.NoCertificateMetadata,
            ReminderReadiness.UnreadableMetadata,
            ReminderReadiness.DuePending,
            ReminderReadiness.NoUpcomingWindow,
            ReminderReadiness.NextScheduled(LocalDate.of(2026, 12, 9)),
        )
        val cases = listOf(false, true)
        for (item in readiness) for (flags in 0 until 32) for (enabled in cases) {
            val state = CertificateReminderSettingsUiState(
                enabled = enabled,
                isLoaded = flags and 1 != 0,
                busy = flags and 2 != 0,
                waitingPermission = flags and 4 != 0,
                failed = flags and 8 != 0,
                blocked = flags and 16 != 0,
                readiness = item,
            )
            val expected = when {
                state.busy -> if (state.waitingPermission) {
                    Wave23ReminderStatusPresentation.WaitingPermission
                } else {
                    Wave23ReminderStatusPresentation.Saving
                }
                !state.isLoaded -> Wave23ReminderStatusPresentation.Loading
                state.failed -> Wave23ReminderStatusPresentation.Failed
                state.blocked -> Wave23ReminderStatusPresentation.Blocked
                else -> Wave23ReminderStatusPresentation.Settled
            }
            assertEquals(expected, state.presentation())
            assertEquals(expected == Wave23ReminderStatusPresentation.Settled, state.showsSchedule())
        }
    }

    @Test
    fun labelsDistinguishWaitingSavingAndFailure() {
        val state = CertificateReminderSettingsUiState(enabled = true, isLoaded = true)
        assertEquals(R.string.wave23_reminder_waiting_permission, state.copy(
            busy = true, waitingPermission = true,
        ).statusLabel())
        assertEquals(R.string.wave23_reminder_saving, state.copy(busy = true).statusLabel())
        assertEquals(R.string.wave23_reminder_failed, state.copy(failed = true).statusLabel())
    }
}
