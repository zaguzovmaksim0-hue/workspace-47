package dev.junta.firmamobile.certificate

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Local planning information, not confirmation that Android will deliver a notification. */
internal sealed interface ReminderReadiness {
    data object NoCertificateMetadata : ReminderReadiness
    data object UnreadableMetadata : ReminderReadiness
    data class NextScheduled(val localDate: LocalDate) : ReminderReadiness
    data object DuePending : ReminderReadiness
    data object NoUpcomingWindow : ReminderReadiness
}

internal fun reminderReadiness(next: CertificateExpiryReminder?, now: Instant, zone: ZoneId): ReminderReadiness =
    when {
        next == null -> ReminderReadiness.NoUpcomingWindow
        !next.at.isAfter(now) -> ReminderReadiness.DuePending
        else -> ReminderReadiness.NextScheduled(next.at.atZone(zone).toLocalDate())
    }
