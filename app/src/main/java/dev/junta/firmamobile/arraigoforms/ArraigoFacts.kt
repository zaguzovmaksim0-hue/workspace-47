package dev.junta.firmamobile.arraigoforms

import java.time.LocalDate

/** Only the five ordinary routes, not the separate, time-limited DA 20/21 programmes. */
internal enum class Route(val spanish: String, val russian: String, val ministrySheet: String) {
    SECOND_CHANCE("arraigo de segunda oportunidad", "повторная возможность", "Hoja 27"),
    SOCIOLABORAL("arraigo sociolaboral", "трудовые связи", "Hoja 29"),
    SOCIAL("arraigo social", "социальные связи", "Hoja 28"),
    SOCIOFORMATIVO("arraigo socioformativo", "обучение", "Hoja 30"),
    FAMILIAR("arraigo familiar", "семейные связи", "Hoja 31"),
}

/** For an adult considering an initial application. Null means unknown, never implicit compliance. */
internal data class ArraigoFacts(
    val date: LocalDate,
    val general: GeneralEvidence = GeneralEvidence(),
    val stay: Stay? = null,
    val prior: PriorPermit? = null,
    val work: WorkPlan? = null,
    val social: SocialEvidence? = null,
    val integration: Report? = null,
    val study: Study = Study(),
    val family: FamilyEvidence? = null,
)

internal data class GeneralEvidence(
    val adultOutsideEuRegime: Boolean? = null,
    val inSpain: Boolean? = null,
    val protection: Protection? = null,
    val permit: Permit? = null,
    /** Includes other applications for grant, extension, renewal or change of stay/residence. */
    val noOtherPermitProceeding: Boolean? = null,
    val publicSafetyClear: Boolean? = null,
    /** Art. 126.d: Spain + countries of residence during five years before entering Spain. */
    val criminalRecordsClear: Boolean? = null,
    val noEntryBan: Boolean? = null,
    val noReturnCommitment: Boolean? = null,
    /** Use null if the fee is not yet due. No payment or filing is initiated. */
    val feePaid: Boolean? = null,
)

/** Pending includes declared intent and unresolved judicial review; recheck during processing. */
internal enum class Protection { CLEAR_IN_LOOKBACK, PENDING, ENDED_IN_LOOKBACK }
internal enum class Permit { NONE, ACTIVE, TEMPORARY_PROTECTION_2022_382 }

/** Absence total in the two calendar years immediately before the application, not lifetime absence. */
internal data class Stay(val since: LocalDate, val daysAway: Int)

internal data class PriorPermit(val lastDay: LocalDate, val ordinaryRenewable: Boolean?, val cause: Renewal?)
internal enum class Renewal { DEADLINE_MISSED, OTHER_REQUIREMENTS, PUBLIC_ORDER, OTHER_EXTINCTION, JUDICIAL_EXCEPTION }

/**
 * Employee contracts only. Employer numbers are local aliases, not personal identifiers. Minutes are
 * weekly averages across the contract; null days means explicitly indefinite, not unknown duration.
 * Check pay pro rata against the applicable SMI/agreement and employer under arts. 74.1.d/e and 76.
 */
internal data class Contract(
    val employer: Int,
    val weeklyMinutes: Int,
    val days: Int?,
    val payMeetsFloor: Boolean?,
    val employerCompliant: Boolean?,
)

/** PARALLEL means fully coincident periods. A SEASONAL_CHAIN must be continuous and disjoint. */
internal enum class Arrangement { ONE, PARALLEL_PART_TIME, SEASONAL_CHAIN }
internal data class WorkPlan(val jobs: List<Contract>, val arrangement: Arrangement)

/**
 * Ties refer to a foreign holder of residence. Funds are documented, sustainable, available in Spain
 * and expressed in whole IPREM percentages (round down); include the sponsor for the family path.
 * Eligible source includes cohabiting sponsor or verified art. 84 self-employment, where applicable.
 */
internal data class SocialEvidence(val tie: Tie?, val ipremPercent: Int?, val validSourceInSpain: Boolean?)
internal enum class Tie { NONE_PROVEN, SPOUSE, REGISTERED_PARTNER, FIRST_DEGREE_DIRECT }
internal enum class Report { FAVOURABLE, UNFAVOURABLE, OVERDUE_OTHER_PROOF }

/** Only approved full programmes. A generic course, job offer or university degree is not enough. */
internal enum class Programme { POST_COMPULSORY_SECONDARY, GRADE_C, ADULT_COMPULSORY, PUBLIC_EMPLOYMENT, OTHER }
internal enum class Enrolment { ENROLLED, ATTENDING, ADMISSION_REQUESTED, COMMITMENT, NONE }

internal data class Study(
    val programme: Programme? = null,
    val enrolment: Enrolment? = null,
    val inPersonPercent: Int? = null,
    val noRepeatInThreeYears: Boolean? = null,
    val registrationOpens: LocalDate? = null,
    /** Public employment service, listed shortage occupation and a registered provider. */
    val verifiedShortageCourse: Boolean? = null,
)

internal enum class Citizenship { OTHER_EU_EEA_SWISS, SPAIN, OTHER }

internal sealed interface FamilyEvidence {
    val citizenship: Citizenship?

    data class Minor(
        override val citizenship: Citizenship?,
        val parentOrGuardian: Boolean?,
        val inCare: Boolean?,
        val livesTogether: Boolean?,
        val parentalDutiesUpToDate: Boolean?,
    ) : FamilyEvidence

    data class Support(
        override val citizenship: Citizenship?,
        val relative: Boolean?,
        val inCare: Boolean?,
        val livesTogether: Boolean?,
        val legalCapacitySupport: Boolean?,
        val onlySupportApplicant: Boolean?,
    ) : FamilyEvidence
}
