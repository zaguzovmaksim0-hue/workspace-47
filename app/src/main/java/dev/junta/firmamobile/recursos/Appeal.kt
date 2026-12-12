package dev.junta.firmamobile.recursos

import java.time.LocalDate

internal enum class AppealRoute { ALZADA, REPOSICION, EXTRAORDINARY_REVIEW, CONTENCIOSO }

internal enum class ActStage {
    OPEN_ADMINISTRATIVE_ROUTE,
    ENDS_ADMINISTRATIVE_ROUTE,
    ALZADA_DECIDED,
    REPOSICION_DECIDED,
    REPOSICION_PENDING,
    FIRM_ACT,
    UNKNOWN,
}

internal enum class AppealTrigger {
    EXPRESS_NOTICE,
    NEGATIVE_SILENCE,
    POSITIVE_SILENCE,
    FACT_ERROR_NOTICE,
    ESSENTIAL_DOCUMENT_KNOWN,
    FALSE_EVIDENCE_JUDGMENT_FINAL,
    OFFENCE_JUDGMENT_FINAL,
    UNKNOWN,
}

internal enum class Procedure {
    STANDARD_CONFIRMED,
    FUNDAMENTAL_RIGHTS,
    URGENT_OR_SUSPENDED,
    OTHER_OR_UNKNOWN,
}

/**
 * Standard appealable individual acts only, not regulations or disputes between administrations.
 * Confirm the route, effective local notification date (not email availability) or actual silence
 * effect under the applicable procedure. For decided appeals supply that decision, not the original.
 * For art. 125 supply the trigger for the asserted statutory ground, not the date of filing.
 */
internal data class Appeal(
    val route: AppealRoute,
    val stage: ActStage,
    val trigger: AppealTrigger,
    val date: LocalDate?,
    val procedure: Procedure,
)

internal enum class ReviewReason {
    SPECIAL_PROCEDURE,
    ROUTE_NOT_CONFIRMED,
    TRIGGER_NOT_CONFIRMED,
    DATE_NOT_SUPPORTED,
    JUDICIAL_SILENCE,
    CALENDAR_NOT_CONFIRMED,
}

internal sealed interface AppealResult {
    /** Inclusive estimate, not a finding of admissibility. No additional procedural grace day assumed. */
    data class Estimate(
        val route: AppealRoute,
        val trigger: AppealTrigger,
        val nominal: LocalDate,
        val due: LocalDate,
        val scope: CalendarScope,
    ) : AppealResult

    /** LPAC arts. 122/124 while the silence persists. Recalculate on a later express decision. */
    data class OpenFrom(val date: LocalDate) : AppealResult

    data class Review(val reason: ReviewReason) : AppealResult
}
