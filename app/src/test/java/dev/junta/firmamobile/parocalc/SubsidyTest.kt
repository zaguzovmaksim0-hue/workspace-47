package dev.junta.firmamobile.parocalc

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class SubsidyTest {
    private val may = YearMonth.of(2026, 5)
    private val single = PriorIncome(may, BigDecimal("915.75"), 1)
    private val family = PriorIncome(may, BigDecimal("1200.00"), 3, BigDecimal("2747.25"))
    private val reference = SubsidyClaim(filing, short(180), LocalDate.parse("1985-04-02"), single)
    private val senior = reference.copy(
        birthDate = LocalDate.parse("1974-06-01"),
        senior = SeniorRecord(6, pensionConditionsExceptAge = true),
    )

    private fun short(days: Int) = SubsidyGround.Insufficient(juneEnd.copy(unusedInsuredDays = days))

    private fun exhausted(days: Int) = SubsidyGround.Exhausted(juneEnd.lastWorked, days)

    private fun price(claim: SubsidyClaim) = (Paro2026.subsidy(claim) as ParoResult.Estimated).value

    @Test
    fun initialShortContributionDurationsAndPriorityAtBothBoundaries() {
        val thresholds = listOf(90, 120, 150, 180)
        for (days in 90..359) {
            val months = listOf(3, 4, 5, 6)[thresholds.indexOfLast { it <= days }]
            val request = reference.copy(ground = short(days))
            assertEquals(months, price(request).maximumMonths)
            assertEquals(if (days >= 180) 21 else months, price(request.copy(income = family)).maximumMonths)
        }
        assertEquals(
            ParoResult.NotMet(ParoIssue.SHORT_CONTRIBUTIONS),
            Paro2026.subsidy(reference.copy(ground = short(89))),
        )
        assertEquals(
            ParoResult.NotMet(ParoIssue.CONTRIBUTORY_FIRST),
            Paro2026.subsidy(reference.copy(ground = short(360))),
        )
    }

    @Test
    fun exactly45OnExhaustionAndNotAgeAtFilingControlsTheOrdinarySixMonths() {
        val birthday = reference.copy(ground = exhausted(120), birthDate = LocalDate.parse("1981-06-01"))
        assertEquals(6, price(birthday).maximumMonths)
        val nextDay = birthday.copy(birthDate = birthday.birthDate.plusDays(1))
        assertEquals(ParoResult.NotMet(ParoIssue.FAMILY_REQUIRED), Paro2026.subsidy(nextDay))
        assertEquals(6, price(nextDay.copy(ground = exhausted(360))).maximumMonths)
        assertEquals(24, price(nextDay.copy(income = family)).maximumMonths)
        assertEquals(30, price(nextDay.copy(ground = exhausted(180), income = family)).maximumMonths)
        assertTrue(Paro2026.subsidy(nextDay.copy(ground = exhausted(0))) is ParoResult.Review)
    }

    @Test
    fun ordinaryScheduleUsesUnadjustedIpremAndStopsAtTheLastRecognizedDay() {
        val grant = price(reference.copy(income = family))
        assertEquals(SubsidyKind.INSUFFICIENT, grant.kind)
        assertEquals(SubsidyFollowUp.QUARTERLY_RENEWAL, grant.followUp)
        assertNull(grant.monthlyGrossAt(0))
        listOf(1, 180).forEach { assertEquals(BigDecimal("570.00"), grant.monthlyGrossAt(it)) }
        listOf(181, 360).forEach { assertEquals(BigDecimal("540.00"), grant.monthlyGrossAt(it)) }
        listOf(361, 630).forEach { assertEquals(BigDecimal("480.00"), grant.monthlyGrossAt(it)) }
        assertNull(grant.monthlyGrossAt(631))
        val shortest = price(reference.copy(ground = short(90)))
        assertEquals(SubsidyFollowUp.NONE, shortest.followUp)
        assertNull(shortest.monthlyGrossAt(91))
    }

    @Test
    fun exactThresholdOrFamilyMeanCanQualifyButAOneCentHouseholdExcessFails() {
        assertEquals(BigDecimal("915.75"), Paro2026.incomeLimit)
        assertEquals(6, price(reference).maximumMonths)
        assertEquals(21, price(reference.copy(income = family)).maximumMonths)
        val over = family.copy(householdTotal = BigDecimal("2747.26"))
        val refused = ParoResult.NotMet(ParoIssue.INCOME)
        assertEquals(refused, Paro2026.subsidy(reference.copy(income = over)))
        assertEquals(refused, Paro2026.subsidy(reference.copy(income = single.copy(personal = BigDecimal("915.76")))))
        val personalOnly = over.copy(personal = BigDecimal("500"))
        assertEquals(6, price(reference.copy(income = personalOnly)).maximumMonths)
    }

    @Test
    fun fiftyTwoHasPriorityButUsesPersonalIncomeAndSixYearsNotHouseholdMean() {
        val grant = price(senior)
        assertEquals(SubsidyKind.AGE_52, grant.kind)
        assertEquals(SubsidyFollowUp.ANNUAL_INCOME_DECLARATION, grant.followUp)
        assertNull(grant.maximumMonths)
        listOf(1, 180, 181, 360, 361, 720).forEach {
            assertEquals(BigDecimal("480.00"), grant.monthlyGrossAt(it))
        }
        assertEquals(SubsidyKind.INSUFFICIENT, price(senior.copy(income = family)).kind)
        assertEquals(SubsidyKind.INSUFFICIENT, price(senior.copy(senior = SeniorRecord(5, true))).kind)
        assertEquals(SubsidyKind.INSUFFICIENT, price(senior.copy(senior = SeniorRecord(6, false))).kind)
        assertEquals(SubsidyKind.AGE_52, price(senior.copy(ground = exhausted(120))).kind)
        assertEquals(ParoResult.Review(ParoIssue.SENIOR_HISTORY), Paro2026.subsidy(senior.copy(senior = null)))
        assertEquals(SubsidyKind.AGE_52, price(senior.copy(income = single.copy(members = null))).kind)
    }

    @Test
    fun turning52AfterTheTriggerRequiresContinuityAndRestartsTheWindowFromTheBirthday() {
        val request = senior.copy(
            ground = SubsidyGround.Exhausted(LocalDate.parse("2026-01-05"), 120),
            senior = SeniorRecord(6, true, continuousRegistration = true),
        )
        assertEquals(LocalDate.parse("2026-06-02"), price(request).startsOn)
        assertEquals(SubsidyKind.AGE_52, price(request).kind)
        val lapse = request.copy(senior = SeniorRecord(6, true, continuousRegistration = false))
        assertEquals(SubsidyKind.EXHAUSTION, price(lapse).kind)
        assertEquals(filing.filedOn, price(lapse).startsOn)
        assertTrue(Paro2026.subsidy(request.copy(senior = SeniorRecord(6, true))) is ParoResult.Review)
    }

    @Test
    fun afterFifteenDaysInitialOrdinarySubsidyStartsAtFilingAndSixMonthExceptionsRequireReview() {
        val late = reference.copy(application = filing.copy(filedOn = LocalDate.parse("2026-06-23")))
        assertEquals(LocalDate.parse("2026-06-02"), price(reference).startsOn)
        assertEquals(LocalDate.parse("2026-06-23"), price(late).startsOn)
        val filed = filing.copy(filedOn = LocalDate.parse("2026-12-02"))
        val outside = reference.copy(application = filed, income = single.copy(month = YearMonth.of(2026, 11)))
        assertEquals(ParoResult.Review(ParoIssue.LATE_CLAIM), Paro2026.subsidy(outside))
        val older = senior.copy(application = filed, income = outside.income)
        assertEquals(filed.filedOn, price(older).startsOn)
    }

    @Test
    fun unknownHouseholdOrInvalidEvidenceDoesNotTurnIntoAnUnqualifiedAward() {
        val invalid = listOf(
            single.copy(month = may.minusMonths(1)),
            single.copy(personal = null),
            single.copy(personal = BigDecimal("-1")),
            single.copy(personal = BigDecimal("1E+100000000")),
            single.copy(members = null),
            single.copy(members = 0),
            family.copy(householdTotal = null),
            family.copy(householdTotal = BigDecimal("1199.99")),
            family.copy(householdTotal = BigDecimal("1E-100000000")),
        )
        invalid.forEach { assertTrue(Paro2026.subsidy(reference.copy(income = it)) is ParoResult.Review) }
        assertTrue(Paro2026.subsidy(reference.copy(birthDate = LocalDate.MAX)) is ParoResult.Review)
        val noCoverage = reference.copy(application = filing.copy(access = filing.access.copy(qualifyingEvent = false)))
        assertEquals(ParoResult.NotMet(ParoIssue.EVENT), Paro2026.subsidy(noCoverage))
    }

    @Test
    fun reproducibleMeansTestNeverRoundsBeforeComparingFamilyTotal() {
        val random = Random(530075)
        repeat(240) {
            val members = random.nextInt(2, 12)
            val delta = random.nextLong(-9, 10)
            val household = BigDecimal.valueOf(91575L * members + delta, 2)
            val request = reference.copy(income = family.copy(members = members, householdTotal = household))
            if (delta <= 0) {
                assertEquals(21, price(request).maximumMonths)
            } else {
                assertEquals(ParoResult.NotMet(ParoIssue.INCOME), Paro2026.subsidy(request))
            }
        }
    }

    @Test
    fun lateOrdinaryAwardCanActuallyStartIn2026AfterAnEarlierEvent() {
        val earlier = SubsidyGround.Exhausted(LocalDate.parse("2025-12-01"), 360)
        val application = filing.copy(
            filedOn = LocalDate.parse("2026-01-19"),
            calendar = SepeCalendar(LocalDate.parse("2025-12-01"), filing.filedOn, emptySet()),
        )
        val request = reference.copy(
            ground = earlier,
            application = application,
            income = single.copy(month = YearMonth.of(2025, 12)),
        )
        assertEquals(application.filedOn, price(request).startsOn)
    }

    @Test
    fun noNeedToAssumeHolidaysForDistantSixMonthCutoffWhenClearlyInsideIt() {
        val restricted = SepeCalendar(juneEnd.lastWorked, LocalDate.parse("2026-06-30"), emptySet())
        val filed = filing.copy(filedOn = LocalDate.parse("2026-06-24"), calendar = restricted)
        assertEquals(filed.filedOn, price(reference.copy(application = filed)).startsOn)
    }

    @Test
    fun filingOnTheActualLaterBirthdayIsAllowedButDoesNotBackdateBeforeIt() {
        val request = senior.copy(
            birthDate = LocalDate.parse("1974-06-08"),
            senior = SeniorRecord(6, true, continuousRegistration = true),
        )
        assertEquals(LocalDate.parse("2026-06-09"), price(request).startsOn)
    }

    @Test
    fun datesOutsideTheTariffNeverTryToComputeAnInvalidPreviousMonth() {
        listOf(LocalDate.MIN, LocalDate.MAX, LocalDate.parse("2027-01-01")).forEach { date ->
            val invalid = reference.copy(application = filing.copy(filedOn = date))
            assertEquals(ParoResult.Review(ParoIssue.YEAR), Paro2026.subsidy(invalid))
        }
    }
}
