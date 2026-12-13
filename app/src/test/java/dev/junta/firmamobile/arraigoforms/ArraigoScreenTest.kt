package dev.junta.firmamobile.arraigoforms

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArraigoScreenTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val firstDay = today.minusYears(2)
    private val facts = ArraigoFacts(
        date = today,
        general = GeneralEvidence(
            adultOutsideEuRegime = true,
            inSpain = true,
            protection = Protection.CLEAR_IN_LOOKBACK,
            permit = Permit.NONE,
            noOtherPermitProceeding = true,
            publicSafetyClear = true,
            criminalRecordsClear = true,
            noEntryBan = true,
            noReturnCommitment = true,
            feePaid = true,
        ),
        stay = Stay(firstDay, 90),
        prior = PriorPermit(firstDay, true, Renewal.DEADLINE_MISSED),
        work = WorkPlan(listOf(job(20, 91)), Arrangement.ONE),
        social = SocialEvidence(Tie.SPOUSE, 200, true),
        integration = Report.FAVOURABLE,
        study = Study(Programme.GRADE_C, Enrolment.ENROLLED, 50, true),
        family = FamilyEvidence.Minor(Citizenship.OTHER_EU_EEA_SWISS, true, false, false, true),
    )

    @Test fun allRoutesAreIndependentPossibilitiesNeverAnApproval() {
        val result = screenArraigo(facts)
        assertEquals(5, result.size)
        assertEquals(Route.entries.toSet(), result.keys)
        assertTrue(result.values.all { it.status == Screen.POSSIBLE && it.unconfirmed.isEmpty() })
        assertTrue(screenArraigo(ArraigoFacts(today)).values.all { it.status == Screen.REVIEW })
        assertTrue(screenArraigo(facts.copy(date = today.plusDays(1))).values.all { it.status == Screen.REVIEW })
        assertTrue(screenArraigo(facts.copy(date = LocalDate.MIN)).values.all { it.status == Screen.REVIEW })
    }

    @Test fun noMinimumStayForFamilyButProtectionAndPermitRestrictionsRemain() {
        val short = screenArraigo(facts.copy(stay = Stay(firstDay.plusDays(1), 0)))
        assertEquals(Screen.POSSIBLE, short.getValue(Route.FAMILIAR).status)
        assertTrue(short.filterKeys { it != Route.FAMILIAR }.values.all { Check.STAY in it.missing })
        val pending = facts.general.copy(protection = Protection.PENDING)
        assertTrue(screenArraigo(facts.copy(general = pending)).values.all { Check.PROTECTION in it.missing })
        val closed = facts.general.copy(protection = Protection.ENDED_IN_LOOKBACK)
        val assessment = screenArraigo(facts.copy(general = closed))
        assertTrue(assessment.filterKeys { it != Route.FAMILIAR }.values.all { Check.STAY in it.unconfirmed })
        assertEquals(Screen.POSSIBLE, assessment.getValue(Route.FAMILIAR).status)
        val permit = facts.general.copy(permit = Permit.ACTIVE)
        assertTrue(screenArraigo(facts.copy(general = permit)).values.all { Check.PERMIT in it.missing })
        val special = facts.general.copy(permit = Permit.TEMPORARY_PROTECTION_2022_382)
        assertTrue(screenArraigo(facts.copy(general = special)).values.all { it.status == Screen.REVIEW })
        val otherApplication = facts.general.copy(noOtherPermitProceeding = false)
        assertTrue(screenArraigo(facts.copy(general = otherApplication)).values.all { it.status == Screen.NOT_MET })
    }

    @Test fun seededNinetyDayLimitAndCalendarYearBoundaries() {
        val random = Random(125126)
        repeat(1_024) {
            val day = today.minusDays(random.nextLong(0, 206))
            val start = day.minusYears(2).plusDays(random.nextLong(-12, 12))
            val absence = random.nextInt(78, 103)
            val result = screenArraigo(facts.copy(date = day, stay = Stay(start, absence)))
            val expect = !start.plusYears(2).isAfter(day) && absence <= 90
            assertEquals(expect, result.getValue(Route.SOCIAL).status == Screen.POSSIBLE)
            assertEquals(Screen.POSSIBLE, result.getValue(Route.FAMILIAR).status)
        }
        val firstSupported = LocalDate.of(2026, 4, 16)
        val insufficient = facts.copy(date = firstSupported, stay = Stay(firstSupported.minusDays(729), 0))
        assertEquals(Screen.NOT_MET, screenArraigo(insufficient).getValue(Route.SOCIAL).status)
        assertEquals(Screen.REVIEW, screenArraigo(facts.copy(stay = Stay(today, -1))).getValue(Route.SOCIAL).status)
    }

    @Test fun ordinaryPermitInTwoYearWindowAndActualCauseOfNonRenewalRequired() {
        fun outcome(prior: PriorPermit) = screenArraigo(facts.copy(prior = prior)).getValue(Route.SECOND_CHANCE)
        assertEquals(Screen.NOT_MET, outcome(PriorPermit(firstDay.minusDays(1), true, Renewal.DEADLINE_MISSED)).status)
        assertEquals(Screen.NOT_MET, outcome(PriorPermit(firstDay, false, Renewal.DEADLINE_MISSED)).status)
        assertEquals(Screen.NOT_MET, outcome(PriorPermit(firstDay, true, Renewal.PUBLIC_ORDER)).status)
        assertEquals(Screen.REVIEW, outcome(PriorPermit(firstDay, true, Renewal.JUDICIAL_EXCEPTION)).status)
        assertEquals(Screen.POSSIBLE, outcome(PriorPermit(firstDay, true, Renewal.OTHER_REQUIREMENTS)).status)
        assertEquals(Screen.REVIEW, outcome(PriorPermit(today.plusDays(1), true, Renewal.DEADLINE_MISSED)).status)
    }

    @Test fun simultaneousHoursAddButSequentialHoursAreWeightedAndDistinctEmployersAreRequired() {
        val first = job(10, 91)
        val second = job(10, 91, 2)
        assertEquals(Screen.POSSIBLE, work(Arrangement.PARALLEL_PART_TIME, first, second))
        assertEquals(Screen.NOT_MET, work(Arrangement.PARALLEL_PART_TIME, first, first))
        assertEquals(Screen.NOT_MET, work(Arrangement.SEASONAL_CHAIN, first, second))
        assertEquals(Screen.POSSIBLE, work(Arrangement.SEASONAL_CHAIN, job(30, 46), job(10, 46, 2)))
        assertEquals(Screen.NOT_MET, work(Arrangement.SEASONAL_CHAIN, job(30, 45), job(10, 46, 2)))
        assertEquals(Screen.REVIEW, work(Arrangement.PARALLEL_PART_TIME, first, job(20, 30, 2)))
        assertEquals(Screen.NOT_MET, work(Arrangement.ONE, job(40, 90)))
        assertEquals(Screen.NOT_MET, work(Arrangement.ONE, job(20, null).copy(payMeetsFloor = false)))
        assertEquals(Screen.REVIEW, work(Arrangement.ONE, job(20, null).copy(employerCompliant = null)))
        assertEquals(Screen.POSSIBLE, work(Arrangement.ONE, job(20, null)))
    }

    @Test fun seededSeasonalWeightedAverageAndDurationComparedWithoutRounding() {
        val random = Random(12701)
        repeat(2_048) {
            val days = random.nextInt(1, 100)
            val other = random.nextInt(1, 100)
            val hours = random.nextInt(1, 40)
            val hours2 = random.nextInt(1, 40)
            val expected = days + other > 90 && (hours * days + hours2 * other).toDouble() / (days + other) >= 20
            val result = work(Arrangement.SEASONAL_CHAIN, job(hours, days), job(hours2, other, 2))
            assertEquals(expected, result == Screen.POSSIBLE)
        }
    }

    @Test fun tiesNeedCombinedSupportWhileReportPathNeedsOwnSupportAndEvidence() {
        fun assess(tie: Tie, percent: Int, report: Report): Screen {
            val sample = facts.copy(social = SocialEvidence(tie, percent, true), integration = report)
            return screenArraigo(sample).getValue(Route.SOCIAL).status
        }
        for (tie in Tie.entries.filterNot { it == Tie.NONE_PROVEN }) {
            assertEquals(Screen.POSSIBLE, assess(tie, 200, Report.UNFAVOURABLE))
            assertEquals(Screen.NOT_MET, assess(tie, 199, Report.FAVOURABLE))
        }
        assertEquals(Screen.POSSIBLE, assess(Tie.NONE_PROVEN, 100, Report.FAVOURABLE))
        assertEquals(Screen.NOT_MET, assess(Tie.NONE_PROVEN, 99, Report.FAVOURABLE))
        assertEquals(Screen.REVIEW, assess(Tie.NONE_PROVEN, 100, Report.OVERDUE_OTHER_PROOF))
        assertEquals(Screen.NOT_MET, assess(Tie.NONE_PROVEN, 100, Report.UNFAVOURABLE))
    }

    @Test fun courseModeAndRepeatWindowAndSeparateEmploymentCommitment() {
        fun check(study: Study, report: Report? = Report.FAVOURABLE) =
            screenArraigo(facts.copy(study = study, integration = report)).getValue(Route.SOCIOFORMATIVO).status
        assertEquals(Screen.NOT_MET, check(facts.study.copy(inPersonPercent = 49)))
        assertEquals(Screen.NOT_MET, check(facts.study.copy(noRepeatInThreeYears = false)))
        assertEquals(Screen.REVIEW, check(facts.study, null))
        val adult = facts.study.copy(programme = Programme.ADULT_COMPULSORY)
        assertEquals(Screen.NOT_MET, check(adult))
        assertEquals(Screen.POSSIBLE, check(adult.copy(inPersonPercent = 100)))
        val course = Study(Programme.PUBLIC_EMPLOYMENT, Enrolment.COMMITMENT, null, true)
        assertEquals(Screen.REVIEW, check(course))
        assertEquals(Screen.POSSIBLE, check(course.copy(verifiedShortageCourse = true)))
        assertEquals(Screen.NOT_MET, check(course.copy(verifiedShortageCourse = false)))
        val requested = facts.study.copy(enrolment = Enrolment.ADMISSION_REQUESTED)
        assertEquals(Screen.POSSIBLE, check(requested.copy(registrationOpens = today.plusMonths(2))))
        assertEquals(Screen.NOT_MET, check(requested.copy(registrationOpens = today.plusMonths(2).plusDays(1))))
        assertEquals(Screen.NOT_MET, check(requested.copy(registrationOpens = today)))
        assertEquals(Screen.REVIEW, check(requested))
    }

    @Test fun familyRoutesProtectSpanishRelativeAndDoNotConflateSupportWithCohabitation() {
        val other = Citizenship.OTHER_EU_EEA_SWISS
        fun family(evidence: FamilyEvidence) = screenArraigo(facts.copy(family = evidence))
            .getValue(Route.FAMILIAR).status
        val child = FamilyEvidence.Minor(other, true, true, true, false)
        assertEquals(Screen.POSSIBLE, family(child))
        assertEquals(Screen.NOT_MET, family(child.copy(livesTogether = false)))
        assertEquals(Screen.NOT_MET, family(child.copy(citizenship = Citizenship.SPAIN)))
        assertEquals(Screen.REVIEW, family(child.copy(inCare = null)))
        val support = FamilyEvidence.Support(other, true, true, true, true, true)
        assertEquals(Screen.POSSIBLE, family(support))
        assertEquals(Screen.NOT_MET, family(support.copy(livesTogether = false)))
        assertEquals(Screen.NOT_MET, family(support.copy(relative = false)))
        assertEquals(Screen.NOT_MET, family(support.copy(onlySupportApplicant = false)))
        assertEquals(Screen.NOT_MET, family(support.copy(legalCapacitySupport = false)))
    }

    @Test fun futureDatesRequireLawReviewButStillShowTheChecklistAsOfTheLastRevision() {
        val future = facts.copy(date = today.plusDays(10), family = null)
        val result = screenArraigo(future)
        assertTrue(result.values.all { Check.LAW_VERSION in it.unconfirmed && it.status == Screen.REVIEW })
        assertTrue(Check.FAMILY_LINK in result.getValue(Route.FAMILIAR).unconfirmed)
        assertTrue(Check.PRIOR_PERMIT in result.getValue(Route.SECOND_CHANCE).missing)
    }

    @Test fun pendingFeeIsAFollowUpNotAReasonToExcludeAnApplicantBeforeFiling() {
        val result = screenArraigo(facts.copy(general = facts.general.copy(feePaid = false)))
        assertTrue(result.values.all { it.status == Screen.REVIEW && Check.FEE in it.unconfirmed })
    }

    @Test fun unknownOrFailedArticle126ConditionsCannotLeakAPositiveResult() {
        val common = facts.general
        val cases = listOf(
            common.copy(inSpain = null),
            common.copy(protection = null),
            common.copy(permit = null),
            common.copy(noOtherPermitProceeding = null),
            common.copy(publicSafetyClear = false),
            common.copy(criminalRecordsClear = false),
            common.copy(noEntryBan = false),
            common.copy(noReturnCommitment = false),
            common.copy(feePaid = null),
            common.copy(adultOutsideEuRegime = false),
        )
        for (sample in cases) {
            val result = screenArraigo(facts.copy(general = sample))
            assertTrue(result.values.none { it.status == Screen.POSSIBLE })
            assertTrue(result.values.none { it.unconfirmed.intersect(it.missing).isNotEmpty() })
        }
    }

    @Test fun threeValuedFamilyAlternativesAreNotFlattenedIntoFalse() {
        val states = listOf(false, true, null)
        for (inCare in states) for (livesWith in states) for (parentalDuties in states) {
            val child = FamilyEvidence.Minor(Citizenship.OTHER_EU_EEA_SWISS, true, inCare, livesWith, parentalDuties)
            val expected = when {
                parentalDuties == true || (inCare == true && livesWith == true) -> Screen.POSSIBLE
                parentalDuties == false && (inCare == false || livesWith == false) -> Screen.NOT_MET
                else -> Screen.REVIEW
            }
            assertEquals(expected, screenArraigo(facts.copy(family = child)).getValue(Route.FAMILIAR).status)
        }
    }

    @Test fun improperNumbersAndOverflowCannotCreateAnEligibleSchedule() {
        assertEquals(Screen.REVIEW, work(Arrangement.ONE, job(20, 0)))
        assertEquals(Screen.REVIEW, work(Arrangement.ONE, job(20, 100).copy(weeklyMinutes = Int.MAX_VALUE)))
        assertEquals(Screen.REVIEW, work(Arrangement.SEASONAL_CHAIN, job(30, null), job(15, 110, 2)))
        assertEquals(Screen.REVIEW, work(Arrangement.ONE, job(30, 100), job(15, 110, 2)))
        assertEquals(Screen.NOT_MET, work(Arrangement.ONE, job(20, 91).copy(weeklyMinutes = 1199)))
        assertEquals(Screen.NOT_MET, work(Arrangement.ONE, job(20, 91).copy(employerCompliant = false)))
        assertEquals(Screen.NOT_MET, work(Arrangement.ONE))
    }

    @Test fun staleRulesWarnWithoutHidingExplicitGeneralExclusionsOnAnyRoute() {
        val afterReview = ArraigoScope.checkedThrough.plusDays(1)
        val evidence = facts.general.copy(feePaid = null)
        val cases = listOf(
            evidence.copy(inSpain = false) to Check.SPAIN,
            evidence.copy(protection = Protection.PENDING) to Check.PROTECTION,
            evidence.copy(permit = Permit.ACTIVE) to Check.PERMIT,
            evidence.copy(noOtherPermitProceeding = false) to Check.OTHER_PROCEEDING,
            evidence.copy(publicSafetyClear = false) to Check.SAFETY,
            evidence.copy(criminalRecordsClear = false) to Check.RECORDS,
            evidence.copy(noEntryBan = false) to Check.ENTRY,
            evidence.copy(noReturnCommitment = false) to Check.RETURN,
        )
        for ((general, exclusion) in cases) {
            val result = screenArraigo(facts.copy(date = afterReview, general = general))
            for (assessment in result.values) {
                assertTrue(exclusion in assessment.missing)
                assertTrue(Check.LAW_VERSION in assessment.unconfirmed && Check.FEE in assessment.unconfirmed)
                assertEquals(exclusion.name, Screen.NOT_MET, assessment.status)
            }
        }
    }

    @Test fun unknownOrOutOfScopeEvidenceIsNeverADisqualification() {
        val afterReview = ArraigoScope.checkedThrough.plusDays(1)
        val unknown = GeneralEvidence(adultOutsideEuRegime = true)
        val assessments = screenArraigo(ArraigoFacts(afterReview, unknown))
        for (assessment in assessments.values) {
            assertEquals(Screen.REVIEW, assessment.status)
            assertTrue(assessment.missing.isEmpty())
            assertTrue(assessment.unconfirmed.containsAll(setOf(Check.LAW_VERSION, Check.ENTRY, Check.RECORDS)))
        }
        val barred = facts.general.copy(noEntryBan = false)
        val before = facts.copy(date = ArraigoScope.appliesFrom.minusDays(1), general = barred)
        val special = barred.copy(permit = Permit.TEMPORARY_PROTECTION_2022_382)
        assertTrue(screenArraigo(before).values.all { it.status == Screen.REVIEW })
        assertTrue(screenArraigo(facts.copy(date = afterReview, general = special)).values.all {
            it.status == Screen.REVIEW && Check.PERMIT in it.unconfirmed
        })
    }

    @Test fun fullyOverlappingJobsCountDaysOnceAndCheckHoursIndependently() {
        val short = parallel(90, 600)
        assertEquals(Screen.NOT_MET, short.status)
        assertEquals(setOf(Check.DURATION), short.missing)
        assertTrue(short.unconfirmed.isEmpty())
        assertEquals(setOf(Check.DURATION, Check.HOURS), parallel(89, 599).missing)
        assertEquals(setOf(Check.HOURS), parallel(91, 599).missing)
        assertEquals(Screen.POSSIBLE, parallel(91, 600).status)
        assertEquals(Screen.POSSIBLE, parallel(null, 600).status)
    }

    @Test fun seededCoincidentPeriodsHaveIndependentDurationAndHoursOnBothSidesOfTheSnapshot() {
        val random = Random(12790)
        repeat(512) {
            val days = random.nextInt(1, 121)
            val minutes = random.nextInt(1, 841)
            val afterSnapshot = random.nextBoolean()
            val filing = if (afterSnapshot) ArraigoScope.checkedThrough.plusDays(1) else today
            val result = parallel(days, minutes, filing)
            val expected = when {
                days <= 90 || minutes < 600 -> Screen.NOT_MET
                afterSnapshot -> Screen.REVIEW
                else -> Screen.POSSIBLE
            }
            assertEquals(expected, result.status)
            assertEquals(days <= 90, Check.DURATION in result.missing)
            assertEquals(minutes < 600, Check.HOURS in result.missing)
            assertEquals(afterSnapshot, Check.LAW_VERSION in result.unconfirmed)
        }
    }

    private fun parallel(days: Int?, secondMinutes: Int, date: LocalDate = today): Assessment {
        val second = job(10, days, 2).copy(weeklyMinutes = secondMinutes)
        val plan = WorkPlan(listOf(job(10, days), second), Arrangement.PARALLEL_PART_TIME)
        return screenArraigo(facts.copy(date = date, work = plan)).getValue(Route.SOCIOLABORAL)
    }

    private fun job(hours: Int, days: Int?, id: Int = 1) = Contract(id, hours * 60, days, true, true)

    private fun work(type: Arrangement, vararg jobs: Contract) =
        screenArraigo(facts.copy(work = WorkPlan(jobs.toList(), type))).getValue(Route.SOCIOLABORAL).status
}
