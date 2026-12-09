package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R

internal enum class Wave23ReminderStatusPresentation {
    Loading, WaitingPermission, Saving, Failed, Blocked, Settled,
}

internal fun CertificateReminderSettingsUiState.presentation(): Wave23ReminderStatusPresentation = when {
    busy && waitingPermission -> Wave23ReminderStatusPresentation.WaitingPermission
    busy -> Wave23ReminderStatusPresentation.Saving
    !isLoaded -> Wave23ReminderStatusPresentation.Loading
    failed -> Wave23ReminderStatusPresentation.Failed
    blocked -> Wave23ReminderStatusPresentation.Blocked
    else -> Wave23ReminderStatusPresentation.Settled
}

internal fun CertificateReminderSettingsUiState.statusLabel(): Int = when (presentation()) {
    Wave23ReminderStatusPresentation.Loading -> R.string.wave16_reminder_loading
    Wave23ReminderStatusPresentation.WaitingPermission -> R.string.wave23_reminder_waiting_permission
    Wave23ReminderStatusPresentation.Saving -> R.string.wave23_reminder_saving
    Wave23ReminderStatusPresentation.Failed -> R.string.wave23_reminder_failed
    Wave23ReminderStatusPresentation.Blocked -> R.string.wave12_cert_life_reminder_blocked
    Wave23ReminderStatusPresentation.Settled -> if (enabled) {
        R.string.wave12_cert_life_reminder_on
    } else {
        R.string.wave12_cert_life_reminder_off
    }
}

internal fun CertificateReminderSettingsUiState.showsSchedule(): Boolean =
    presentation() == Wave23ReminderStatusPresentation.Settled
