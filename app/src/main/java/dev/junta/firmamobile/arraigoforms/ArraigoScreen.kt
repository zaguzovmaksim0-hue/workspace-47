package dev.junta.firmamobile.arraigoforms

import java.time.LocalDate

/**
 * Ordinary initial applications only. RD 1155/2024 arts. 125–127 (RD 316/2026, consolidated
 * 22 September 2026), DA 19; SEM 1/2025 instructions 1–5 and 7; Migraciones hojas 27–31.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099#a126
 * https://www.boe.es/eli/es/rd/2026/04/14/316
 * SEM: https://www.inclusion.gob.es/web/migraciones/instrucciones
 * A positive screen is a checklist, not a decision, right to work, or instruction to end protection.
 */
internal object ArraigoScope {
    val appliesFrom: LocalDate = LocalDate.parse("2026-04-16")
    val checkedThrough: LocalDate = LocalDate.parse("2026-12-12")
}

internal enum class Screen { POSSIBLE, REVIEW, NOT_MET }

internal enum class Check {
    LAW_VERSION, ADULT_REGIME, SPAIN, PROTECTION, PERMIT, OTHER_PROCEEDING, SAFETY, RECORDS, ENTRY, RETURN,
    FEE, STAY, PRIOR_PERMIT, RENEWAL_CAUSE, CONTRACTS, EMPLOYERS, SALARY, HOURS, DURATION, TIE, FUNDS,
    SOURCE, INTEGRATION, PROGRAMME, REPEAT, ATTENDANCE, ENROLMENT, FAMILY_LINK, NATIONALITY, CARE, ONLY_CARER,
}

// Only these checks use the requested filing date to evaluate a time window.
private val applicationDateWindows = setOf(Check.STAY, Check.PRIOR_PERMIT, Check.ENROLMENT)

/** NOT_MET describes the checklist, not a legal refusal. Keep any law-version warning visible. */
internal class Assessment internal constructor(val missing: Set<Check>, val unconfirmed: Set<Check>) {
    val status = when {
        missing.any { it !in applicationDateWindows } -> Screen.NOT_MET
        Check.LAW_VERSION in unconfirmed -> Screen.REVIEW
        missing.isNotEmpty() -> Screen.NOT_MET
        unconfirmed.isNotEmpty() -> Screen.REVIEW
        else -> Screen.POSSIBLE
    }
}

/** Retain all reasons; an unanswered question must neither pass nor be recorded as a refusal. */
internal class Checklist {
    private val missing = mutableSetOf<Check>()
    private val unconfirmed = mutableSetOf<Check>()

    fun check(rule: Check, met: Boolean?) {
        when (met) {
            false -> missing.add(rule)
            null -> unconfirmed.add(rule)
            true -> Unit
        }
    }

    fun result() = Assessment(missing.toSet(), unconfirmed.toSet())
}

internal fun screenArraigo(facts: ArraigoFacts): Map<Route, Assessment> = Route.entries.associateWith { route ->
    val checks = Checklist()
    // Beyond this snapshot, neither a positive screen nor a date-window rejection is reliable.
    if (facts.date > ArraigoScope.checkedThrough) checks.check(Check.LAW_VERSION, null)
    when {
        facts.date < ArraigoScope.appliesFrom -> checks.check(Check.LAW_VERSION, null)
        facts.general.adultOutsideEuRegime != true -> checks.check(Check.ADULT_REGIME, null)
        // DA 19 expressly allows an application: do not apply the ordinary art. 126.h exclusion blindly.
        facts.general.permit == Permit.TEMPORARY_PROTECTION_2022_382 -> checks.check(Check.PERMIT, null)
        else -> {
            checks.general(facts.general)
            if (route != Route.FAMILIAR) checks.check(Check.STAY, facts.assessStay())
            checks.specific(route, facts)
        }
    }
    checks.result()
}

private fun Checklist.general(evidence: GeneralEvidence) {
    check(Check.SPAIN, evidence.inSpain)
    check(Check.PROTECTION, evidence.protection?.let { it != Protection.PENDING })
    check(Check.PERMIT, evidence.permit?.let { it == Permit.NONE })
    check(Check.OTHER_PROCEEDING, evidence.noOtherPermitProceeding)
    check(Check.SAFETY, evidence.publicSafetyClear)
    check(Check.RECORDS, evidence.criminalRecordsClear)
    check(Check.ENTRY, evidence.noEntryBan)
    check(Check.RETURN, evidence.noReturnCommitment)
    // Hojas 27–31 allow payment after filing. An unpaid fee alone is not an exclusion at intake.
    check(Check.FEE, evidence.feePaid?.takeIf { it })
}

private const val MAX_DAYS_AWAY = 90
private const val LOOKBACK_YEARS = 2L

private fun ArraigoFacts.assessStay(): Boolean? {
    // Any overlap needs reconstruction of creditable periods, not subtraction from a made-up 730 days.
    val history = stay ?: return null
    return when {
        general.protection != Protection.CLEAR_IN_LOOKBACK -> null
        history.daysAway < 0 || history.since > date -> null
        else -> history.since <= date.minusYears(LOOKBACK_YEARS) && history.daysAway <= MAX_DAYS_AWAY
    }
}

private fun Checklist.specific(route: Route, facts: ArraigoFacts) {
    when (route) {
        Route.SECOND_CHANCE -> secondChance(facts.prior, facts.date)
        Route.SOCIOLABORAL -> employment(facts.work)
        Route.SOCIAL -> support(facts.social, facts.integration)
        Route.SOCIOFORMATIVO -> training(facts.study, facts.integration, facts.date)
        Route.FAMILIAR -> family(facts.family)
    }
}

private fun Checklist.secondChance(prior: PriorPermit?, date: LocalDate) {
    val permit = when {
        prior == null || prior.lastDay >= date -> null
        prior.lastDay < date.minusYears(LOOKBACK_YEARS) -> false
        else -> prior.ordinaryRenewable
    }
    check(Check.PRIOR_PERMIT, permit)
    val renewal = when (prior?.cause) {
        Renewal.DEADLINE_MISSED, Renewal.OTHER_REQUIREMENTS -> true
        Renewal.PUBLIC_ORDER, Renewal.OTHER_EXTINCTION -> false
        Renewal.JUDICIAL_EXCEPTION, null -> null
    }
    check(Check.RENEWAL_CAUSE, renewal)
}

private fun Checklist.family(link: FamilyEvidence?) {
    check(Check.NATIONALITY, link?.citizenship?.let { it == Citizenship.OTHER_EU_EEA_SWISS })
    when (link) {
        null -> check(Check.FAMILY_LINK, null)
        is FamilyEvidence.Minor -> {
            check(Check.FAMILY_LINK, link.parentOrGuardian)
            check(Check.CARE, either(both(link.inCare, link.livesTogether), link.parentalDutiesUpToDate))
        }
        is FamilyEvidence.Support -> {
            check(Check.FAMILY_LINK, both(link.relative, link.legalCapacitySupport))
            check(Check.CARE, both(link.inCare, link.livesTogether))
            check(Check.ONLY_CARER, link.onlySupportApplicant)
        }
    }
}

private fun both(first: Boolean?, second: Boolean?): Boolean? = when {
    first == false || second == false -> false
    first == null || second == null -> null
    else -> true
}

private fun either(first: Boolean?, second: Boolean?): Boolean? = both(first?.not(), second?.not())?.not()
