package dev.junta.firmamobile.alquilerlau

import java.time.LocalDate

internal enum class Phase { MANDATORY, ORDINARY_END, TACIT }

/**
 * Expiry is the exclusive term boundary (anniversary), not the previous occupied day.
 * A missing landlord deadline means no ordinary veto calculated for that stage.
 */
internal data class Notice(
    val expiresOn: LocalDate,
    val phase: Phase,
    val tenantBy: LocalDate,
    val landlordBy: LocalDate?,
)

internal class RenewalSchedule(val minimumUntil: LocalDate, val notices: List<Notice>) {
    val ordinaryExpiry: LocalDate = notices.single { it.phase == Phase.ORDINARY_END }.expiresOn
    val latestTacitExpiry: LocalDate = notices.last().expiresOn
}

/**
 * LAU arts. 9–10: an ordinary projection assuming no party opted out. Not a guarantee of occupancy:
 * check actual notices, owner need under art. 9.3, vulnerable households, stressed areas and
 * extraordinary extensions (including BOE-A-2026-20823 DF 5) separately. Each annual boundary
 * is anchored to the original start, so 29 February is not lost by repeated additions.
 */
internal fun Lease.renewals(): RenewalSchedule? {
    if (!regime.primary) return null
    val minimum = startsOn.plusYears(landlord.minimumYears)
    val notices = buildList {
        var months = firstTermMonths
        var date = startsOn.plusMonths(months)
        while (date < minimum) {
            add(Notice(date, Phase.MANDATORY, date.minusDays(TENANT_NOTICE_DAYS), null))
            months += MONTHS_PER_YEAR
            date = startsOn.plusMonths(months)
        }
        add(Notice(date, Phase.ORDINARY_END, date.minusMonths(2), date.minusMonths(LANDLORD_NOTICE_MONTHS)))
        repeat(TACIT_YEARS) {
            months += MONTHS_PER_YEAR
            date = startsOn.plusMonths(months)
            add(Notice(date, Phase.TACIT, date.minusMonths(1), null))
        }
    }
    return RenewalSchedule(minimum, notices)
}

internal const val TENANT_NOTICE_DAYS = 30L
private const val LANDLORD_NOTICE_MONTHS = 4L
private const val TACIT_YEARS = 3
