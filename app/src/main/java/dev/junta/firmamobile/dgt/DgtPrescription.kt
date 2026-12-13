package dev.junta.firmamobile.dgt

import java.time.LocalDate
import java.time.Period

enum class DgtHistory { VERIFIED_UNINTERRUPTED, INTERRUPTED_OR_SPECIAL, INCOMPLETE }

/**
 * [eventAnniversary] marks when to review the record, NOT an authoritative last day or a finding
 * of extinction. It is date-to-date from the triggering fact, not from the first counted day.
 * No procedural business-day rounding and no permission to ignore an official demand.
 */
data class PrescriptionReview(val startsOn: LocalDate, val eventAnniversary: LocalDate, val reviewDue: Boolean)

/**
 * RDL 6/2015 art. 112: https://www.boe.es/buscar/act.php?id=BOE-A-2015-11722#a112
 * LGT arts. 66.b, 67.1, 68.2: https://www.boe.es/buscar/act.php?id=BOE-A-2003-23186#a66
 *
 * Use the actual offence date, confirmed administrative finality for the sanction, or confirmed
 * last voluntary payment day for collection from the original debtor, respectively. Not the
 * one-year procedural caducidad of art. 112.3. The suspension below is the art. 80 sanction.
 */
enum class DgtClock(private val term: Period, private val startsNextDay: Boolean) {
    MINOR_OFFENCE(Period.ofMonths(MINOR_MONTHS), false),
    SERIOUS_OFFENCE(Period.ofMonths(SERIOUS_MONTHS), false),
    VERY_SERIOUS_OFFENCE(Period.ofMonths(SERIOUS_MONTHS), false),
    FINAL_FINE(Period.ofYears(FINE_YEARS), true),
    ARTICLE_80_SUSPENSION(Period.ofYears(1), true),
    LGT_COLLECTION(Period.ofYears(FINE_YEARS), true);

    /**
     * Verified means the whole applicable history was checked through asOf. Notifications, inquiries
     * to identify/locate the driver, stays, appeals, collection measures and debtor actions can
     * alter the clock. A quiet inbox is not evidence; never guess a restart after inactivity.
     */
    fun inspect(event: LocalDate?, asOf: LocalDate, history: DgtHistory): DgtEstimate<PrescriptionReview> =
        when {
            history != DgtHistory.VERIFIED_UNINTERRUPTED -> DgtEstimate.Unknown(DgtIssue.CHECK_HISTORY)
            event == null -> DgtEstimate.Unknown(DgtIssue.EVENT_REQUIRED)
            !event.supportedThrough(asOf) -> DgtEstimate.Unknown(DgtIssue.CHECK_DATES)
            else -> {
                val first = if (startsNextDay) event.plusDays(1) else event
                val anniversary = event.plus(term)
                DgtEstimate.Calculated(PrescriptionReview(first, anniversary, asOf >= anniversary))
            }
        }
}

private const val MINOR_MONTHS = 3
private const val SERIOUS_MONTHS = 6
private const val FINE_YEARS = 4
