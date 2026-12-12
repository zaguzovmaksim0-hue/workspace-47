package dev.junta.firmamobile.silencio

import java.time.LocalDate

private const val LIABILITY_MONTHS = 6
private const val NULLITY_MONTHS = 6
private const val ALZADA_MONTHS = 3
private const val EXTRAORDINARY_REVIEW_MONTHS = 3

/**
 * LPAC common procedure only. Use dates from the competent body's record, not email timestamps.
 * A missing rule, procedural timeline or notification check is NOT evidence of its absence.
 * Sources: Ley 39/2015, arts. 21–25, 30, 40.4, 43.3, 91.3, 106.5, 122.2, 124.2, 126.3.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-10565#a21 (checked 2026-12-12).
 */
internal data class SilenceFile(
    val rule: SilenceRule,
    val start: StartEvidence?,
    val term: ResolutionTerm = ResolutionTerm.Unchecked,
    val timeline: VerifiedTimeline? = null,
    val notice: NoticeCheck = NoticeCheck.Unchecked,
    /** Date a separate certificate request entered the competent electronic registry, if any. */
    val certificateEntry: LocalDate? = null,
)

internal sealed interface StartEvidence {
    val on: LocalDate

    /** Art. 21.3.b: entry at the competent administration, not necessarily initial filing. */
    data class RegistryEntry(override val on: LocalDate) : StartEvidence

    /** Art. 21.3.a: adoption of the commencement order, not its later delivery. */
    data class InitiationOrder(override val on: LocalDate) : StartEvidence
}

internal sealed interface ResolutionTerm {
    data object Unchecked : ResolutionTerm

    /** Use only after checking the rules for this procedure and finding no specified maximum. */
    data object NoSpecificTerm : ResolutionTerm

    /** Only the specifically listed LPAC proceedings with a fixed period below. */
    data object NamedProcedure : ResolutionTerm

    /** Confirmed month-based rule, without a different counting regime or special start event. */
    data class Months(val count: Int, val statuteOrEu: Boolean = false) : ResolutionTerm
}

internal enum class SilenceEffect { POSITIVE, NEGATIVE, LAPSE }

/**
 * The caller must check the applicable regime, including special legislation and transitional rules.
 * Leave declarations, communications, settlements, special regimes and unclear appeals UNVERIFIED.
 * The alzada exception is narrow: only a previous tacit rejection of a request, outside the
 * excluded subjects in art. 24.1. A generic rejection, or merely being a second appeal, is not it.
 */
internal enum class SilenceRule(
    val effect: SilenceEffect?,
    val fixedMonths: Int? = null,
    val exOfficio: Boolean = false,
) {
    UNVERIFIED(null),
    CHECKED_ORDINARY(SilenceEffect.POSITIVE),
    STATUTORY_EXCEPTION(SilenceEffect.NEGATIVE),
    CONSTITUTIONAL_PETITION(SilenceEffect.NEGATIVE),
    PUBLIC_DOMAIN_OR_SERVICE_TRANSFER(SilenceEffect.NEGATIVE),
    ENVIRONMENTAL_RISK(SilenceEffect.NEGATIVE),
    LIABILITY_CLAIM(SilenceEffect.NEGATIVE, LIABILITY_MONTHS),
    NULLITY_REVIEW_REQUEST(SilenceEffect.NEGATIVE, NULLITY_MONTHS),
    CHALLENGE_ACT_OR_PROVISION(SilenceEffect.NEGATIVE),
    ALZADA_ORDINARY(SilenceEffect.NEGATIVE, ALZADA_MONTHS),
    ALZADA_AFTER_SILENCE_NON_EXCLUDED(SilenceEffect.POSITIVE, ALZADA_MONTHS),
    REPOSICION(SilenceEffect.NEGATIVE, 1),
    EXTRAORDINARY_REVIEW(SilenceEffect.NEGATIVE, EXTRAORDINARY_REVIEW_MONTHS),
    // Art. 25.1.a requires actual appearance. Otherwise leave UNVERIFIED.
    RIGHTS_CLAIMANT_APPEARED(SilenceEffect.NEGATIVE, exOfficio = true),
    SANCTION_OR_ADVERSE_INTERVENTION(SilenceEffect.LAPSE, exOfficio = true),
}

internal sealed interface NoticeCheck {
    data object Unchecked : NoticeCheck

    /** The complete file was checked through the assessment date, including absent attempts. */
    data object NoneAfterReview : NoticeCheck

    /** Only a legally sufficient step for the final decision, never a mere alert or draft. */
    data class Evidence(val on: LocalDate, val step: Step) : NoticeCheck

    enum class Step { NOTIFIED, DOCUMENTED_ATTEMPT, ELECTRONIC_AVAILABILITY }
}

internal enum class ReviewIssue {
    UNSUPPORTED,
    MISSING_START,
    INVALID_DATES,
    MISSING_TERM,
    INVALID_TERM,
    MISSING_TIMELINE,
    MISSING_CALENDAR,
    UNVERIFIED_NOTICE,
    LATE_NOTICE,
    CONFLICTING_RECORDS,
    CERTIFICATE_CHRONOLOGY,
    INVALID_EXTENSION,
    PAUSE_CHRONOLOGY,
    UNRESOLVED_CORRECTION,
    PARTY_INTERRUPTION,
    TOO_MANY_PAUSES,
}

/** Estimates only. Neither an approval, a refusal on the merits, nor an order archiving a file. */
internal sealed interface SilenceEstimate {
    data class Review(val issue: ReviewIssue, val due: LocalDate? = null) : SilenceEstimate

    /** The estimated period has not elapsed; this does not confirm the file is still active. */
    data class Pending(val due: LocalDate) : SilenceEstimate
    data class Suspended(val since: LocalDate) : SilenceEstimate

    /** The maximum notification period was met. This is not the start of an appeal period. */
    data class TimelyStep(val due: LocalDate, val evidence: NoticeCheck.Evidence) : SilenceEstimate

    data class Possible(
        val due: LocalDate,
        val effect: SilenceEffect,
        val certificates: CertificateDates?,
    ) : SilenceEstimate
}

/**
 * Art. 24.4 estimates for requests only, not evidence of certificate issue or expiry of
 * a citizen's right to ask. A missing date with a present trigger means incomplete calendar.
 */
internal data class CertificateDates(
    val automatic: LocalDate?,
    val requestEntry: LocalDate?,
    val requested: LocalDate?,
)
