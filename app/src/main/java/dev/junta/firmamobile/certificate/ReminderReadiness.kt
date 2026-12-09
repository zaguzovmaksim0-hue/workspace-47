package dev.junta.firmamobile.certificate

import java.time.LocalDate
import java.time.ZoneId

/** Local planning information, not confirmation that Android will deliver a notification. */
internal sealed interface ReminderReadiness {
    data object NoCertificateMetadata : ReminderReadiness
    data object UnreadableMetadata : ReminderReadiness
    data class NextScheduled(val localDate: LocalDate) : ReminderReadiness
    data object NoUpcomingWindow : ReminderReadiness
}

internal fun reminderReadiness(next: CertificateExpiryReminder?, zone: ZoneId): ReminderReadiness =
    next?.let { ReminderReadiness.NextScheduled(it.at.atZone(zone).toLocalDate()) }
        ?: ReminderReadiness.NoUpcomingWindow
