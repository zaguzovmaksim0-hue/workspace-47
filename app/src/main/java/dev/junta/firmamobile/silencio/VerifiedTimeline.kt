package dev.junta.firmamobile.silencio

import java.time.LocalDate

/**
 * Confirm the record is complete before constructing. Only supply evidenced suspensions
 * (art. 22.1 is discretionary). A request for corrections alone is not an automatic pause.
 * A cause attributable to the party in an ex officio proceeding requires separate review.
 */
internal class VerifiedTimeline(
    suspensions: List<Suspension> = emptyList(),
    val extension: Extension? = null,
    val partyInterruption: Boolean = false,
) {
    val periods = suspensions.take(MAX_PERIODS + 1).sortedBy { it.from }

    companion object {
        const val MAX_PERIODS = 128
    }
}

/** Art. 23: a reasoned, notified order specifying the revised total in months from commencement. */
internal data class Extension(val notified: LocalDate, val totalMonthsFromStart: Int)

/** Use effective dates in the competent authority's calendar. No raw notices or identifiers. */
internal sealed interface Suspension {
    val from: LocalDate
    val end: LocalDate?

    /** Art. 22.1.a: effective notification, actual compliance, and last day granted. */
    data class Correction(
        override val from: LocalDate,
        override val end: LocalDate?,
        val grantedThrough: LocalDate,
    ) : Suspension

    /** Art. 22.1.d: mandatory report; both request and receipt must have been communicated. */
    data class Report(override val from: LocalDate, override val end: LocalDate?) : Suspension

    /** Dates already established by the record. Null end means confirmed still open. */
    data class Documented(
        override val from: LocalDate,
        override val end: LocalDate?,
        val cause: Cause,
    ) : Suspension

    enum class Cause {
        EU_OPINION,
        EU_PROCEEDING,
        TECHNICAL_EVIDENCE,
        NEGOTIATION,
        JUDICIAL_DECISION,
        INTER_ADMINISTRATION_REVIEW,
        COMPLEMENTARY_ACTION,
        RECUSAL,
    }
}
