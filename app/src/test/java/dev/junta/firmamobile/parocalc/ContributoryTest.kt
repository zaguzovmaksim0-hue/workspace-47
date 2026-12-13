package dev.junta.firmamobile.parocalc

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal val filing = SepeApplication(
    filedOn = LocalDate.parse("2026-06-08"),
    calendar = SepeCalendar(
        LocalDate.parse("2026-01-01"),
        LocalDate.parse("2026-12-31"),
        setOf(LocalDate.parse("2026-10-12"), LocalDate.parse("2026-12-08"), LocalDate.parse("2026-12-25")),
    ),
    access = SepeAccess(qualifyingEvent = true, registeredWithAgreement = true, ordinaryCaseConfirmed = true),
)
internal val juneEnd = EmploymentEnd(LocalDate.parse("2026-06-01"), paidLeaveDays = 0, unusedInsuredDays = 720)

internal class ContributoryTest {
    private val regular = ContributoryClaim(
        application = filing,
        employmentEnd = juneEnd,
        dependentChildren = 0,
        periods = listOf(ContributionPeriod(180, BigDecimal("9000.00"), BigDecimal.ONE)),
        monthlySsFloor = BigDecimal("1424.40"),
    )

    private fun estimate(claim: ContributoryClaim = regular) =
        (Paro2026.contributory(claim) as ParoResult.Estimated).value

    @Test
    fun durationBracketsUseUnusedContributionsAndNeverExceedTwoYears() {
        val expected = listOf(0, 120, 180, 240, 300, 360, 420, 480, 540, 600, 660, 720)
        val thresholds = listOf(0, 360, 540, 720, 900, 1080, 1260, 1440, 1620, 1800, 1980, 2160)
        for (days in 0..2200) {
            val index = thresholds.indexOfLast { it <= days }
            assertEquals("days=$days", expected[index], Paro2026.durationDays(days))
        }
        assertEquals(720, Paro2026.durationDays(Int.MAX_VALUE))
        assertEquals(
            ParoResult.NotMet(ParoIssue.SHORT_CONTRIBUTIONS),
            Paro2026.contributory(regular.copy(employmentEnd = juneEnd.copy(unusedInsuredDays = 359))),
        )
    }

    @Test
    fun fullTimeThirtyDayMonthlyChangesOnlyAfterDay180AndStopsAfterTheAward() {
        val quote = estimate()
        assertEquals(BigDecimal("50.00"), quote.dailyBasis)
        assertEquals(BigDecimal("1500.00"), quote.monthlyBasis)
        assertEquals(BigDecimal("1050.00"), quote.monthAt(1)?.gross)
        assertEquals(BigDecimal("1050.00"), quote.monthAt(180)?.gross)
        assertEquals(BigDecimal("900.00"), quote.monthAt(181)?.gross)
        assertEquals(BigDecimal("827.25"), quote.monthAt(240)?.afterSsBeforeIrpf)
        assertNull(quote.monthAt(241))
        assertNull(quote.monthAt(0))
        val short = estimate(regular.copy(employmentEnd = juneEnd.copy(unusedInsuredDays = 360)))
        assertNull(short.monthAt(121))
    }

    @Test
    fun childrenAffectBothLimitsButNotThePreCapWorkerContribution() {
        val high = regular.copy(periods = listOf(ContributionPeriod(180, BigDecimal("24000"), BigDecimal.ONE)))
        val ceilings = listOf("1225.00", "1400.00", "1575.00", "1575.00")
        val floors = listOf("560.00", "749.00", "749.00", "749.00")
        ceilings.indices.forEach { children ->
            val quote = estimate(high.copy(dependentChildren = children))
            assertEquals(BigDecimal(floors[children]), quote.floor)
            assertEquals(BigDecimal(ceilings[children]), quote.ceiling)
            assertEquals(quote.ceiling, quote.monthAt(180)?.gross)
            assertEquals(quote.ceiling, quote.monthAt(181)?.gross)
            assertEquals(BigDecimal("4000.00"), quote.worker.ssBasis)
            assertEquals(BigDecimal("188.00"), quote.worker.commonContingencies)
            assertEquals(BigDecimal("6.00"), quote.worker.mei)
            assertEquals(BigDecimal("194.00"), quote.worker.total)
            assertEquals(quote.ceiling - BigDecimal("194.00"), quote.monthAt(181)?.afterSsBeforeIrpf)
        }
    }

    @Test
    fun ctpUsesDaysNotPeriodCountAndNeverScalesTheActualContributionTwice() {
        val mixed = regular.copy(
            periods = listOf(
                ContributionPeriod(120, BigDecimal("3600.00"), BigDecimal("0.50")),
                ContributionPeriod(60, BigDecimal("3000.00"), BigDecimal.ONE, overtimeIncluded = BigDecimal("600")),
            ),
            monthlySsFloor = BigDecimal("900.00"),
        )
        val quote = estimate(mixed)
        assertEquals(BigDecimal("1000.00"), quote.monthlyBasis)
        assertEquals(BigDecimal("373.33"), quote.floor)
        assertEquals(BigDecimal("816.67"), quote.ceiling)
        assertEquals(BigDecimal("700.00"), quote.monthAt(1)?.gross)
        assertEquals(BigDecimal("48.50"), quote.worker.total)
    }

    @Test
    fun lowBasisUsesTheCorrectMinimumForChildrenAndTheIndependentSsFloor() {
        val quote = estimate(
            regular.copy(
                periods = listOf(ContributionPeriod(180, BigDecimal("6000"), BigDecimal.ONE)),
                dependentChildren = 1,
            ),
        )
        assertEquals(BigDecimal("749.00"), quote.monthAt(1)?.gross)
        assertEquals(BigDecimal("1424.40"), quote.worker.ssBasis)
        assertEquals(BigDecimal("66.95"), quote.worker.commonContingencies)
        assertEquals(BigDecimal("2.14"), quote.worker.mei)
    }

    @Test
    fun noPrematureRoundingOfDailyOrMonthlyBasis() {
        val days = List(179) { ContributionPeriod(1, BigDecimal("50"), BigDecimal.ONE) } +
            ContributionPeriod(1, BigDecimal("50.13"), BigDecimal.ONE)
        val quote = estimate(regular.copy(periods = days))
        assertEquals(BigDecimal("50.00"), quote.dailyBasis)
        assertEquals(BigDecimal("1500.02"), quote.monthlyBasis)
        assertEquals(BigDecimal("1050.02"), quote.monthAt(1)?.gross)
    }

    @Test
    fun malformedPeriodsAndMissingEvidenceAreNeverPriced() {
        val good = regular.periods.single()
        val bad = listOf(
            emptyList(),
            listOf(good.copy(days = 179)),
            listOf(good.copy(days = 181)),
            listOf(good.copy(days = Int.MAX_VALUE)),
            List(181) { good.copy(days = 1) },
            listOf(good.copy(ctp = BigDecimal.ZERO)),
            listOf(good.copy(ctp = BigDecimal("1.01"))),
            listOf(good.copy(ctp = BigDecimal("1E-100000000"))),
            listOf(good.copy(cpTotal = BigDecimal("1E+100000000"))),
            listOf(good.copy(cpTotal = BigDecimal("-0.01"))),
            listOf(good.copy(cpTotal = BigDecimal("100.005"))),
            listOf(good.copy(overtimeIncluded = good.cpTotal)),
            listOf(good.copy(overtimeIncluded = BigDecimal("-1"))),
        )
        bad.forEach { assertTrue(Paro2026.contributory(regular.copy(periods = it)) is ParoResult.Review) }
        assertTrue(Paro2026.contributory(regular.copy(monthlySsFloor = null)) is ParoResult.Review)
        assertTrue(Paro2026.contributory(regular.copy(dependentChildren = null)) is ParoResult.Review)
        val unknown = filing.copy(access = filing.access.copy(qualifyingEvent = null))
        assertTrue(Paro2026.contributory(regular.copy(application = unknown)) is ParoResult.Review)
        val blocked = filing.copy(access = filing.access.copy(registeredWithAgreement = false))
        assertTrue(Paro2026.contributory(regular.copy(application = blocked)) is ParoResult.NotMet)
    }

    @Test
    fun fixedSeedPreservesMoneyBoundsMonotonicityAndContributionWhenSlicing() {
        val random = Random(530026)
        repeat(300) {
            val ctp = BigDecimal.valueOf(random.nextLong(250, 1001), 3)
            val base = BigDecimal.valueOf(random.nextLong(2000, 16900), 2)
            val periods = listOf(ContributionPeriod(180, base * BigDecimal("180"), ctp))
            val original = regular.copy(
                periods = periods,
                dependentChildren = random.nextInt(5),
                monthlySsFloor = BigDecimal("1424.40").multiply(ctp).setScale(2, java.math.RoundingMode.HALF_UP),
            )
            val split = random.nextInt(1, 180)
            val pieces = listOf(split, 180 - split).map { ContributionPeriod(it, base * it.toBigDecimal(), ctp) }
            val quote = estimate(original)
            assertEquals(quote, estimate(original.copy(periods = pieces)))
            val first = requireNotNull(quote.monthAt(180))
            val next = requireNotNull(quote.monthAt(181))
            assertTrue(first.gross in quote.floor..quote.ceiling)
            assertTrue(next.gross in quote.floor..first.gross)
            assertEquals(next.gross, next.afterSsBeforeIrpf + quote.worker.total)
            assertEquals(2, next.afterSsBeforeIrpf.scale())
        }
    }

    @Test
    fun lateContributoryFilingCostsDaysFromAccrualWithoutRestartingTheInitialRate() {
        val claim = regular.copy(
            employmentEnd = juneEnd.copy(lastWorked = LocalDate.parse("2026-01-01")),
            application = filing.copy(filedOn = LocalDate.parse("2026-07-02")),
        )
        val award = estimate(claim)
        assertEquals(181, award.daysLost)
        assertEquals(59, award.payableDays)
        assertNull(award.monthAt(181))
        assertEquals(BigDecimal("900.00"), award.monthAt(182)?.gross)
        val tooLate = claim.copy(application = filing.copy(filedOn = LocalDate.parse("2026-12-02")))
        assertEquals(ParoResult.Review(ParoIssue.LATE_CLAIM), Paro2026.contributory(tooLate))
    }

    @Test
    fun missingYearOversizedBaseAndImpossibleSixYearHistoryAreNotPriced() {
        val future = regular.copy(application = filing.copy(filedOn = LocalDate.parse("2027-01-01")))
        val excessive = regular.copy(periods = listOf(ContributionPeriod(180, BigDecimal("30607.21"), BigDecimal.ONE)))
        val beyondWindow = regular.copy(employmentEnd = juneEnd.copy(unusedInsuredDays = 3500))
        listOf(future, excessive, beyondWindow).forEach {
            assertTrue(Paro2026.contributory(it) is ParoResult.Review)
        }
    }

    @Test
    fun paidLeaveIsCreditedExactlyOnceAndMovesTheFilingWindow() {
        val atStep = juneEnd.copy(paidLeaveDays = 4, unusedInsuredDays = 539)
        val quote = estimate(regular.copy(employmentEnd = atStep))
        assertEquals(120, quote.originalDays)
        assertEquals(LocalDate.parse("2026-06-06"), quote.window.firstDay)
        val early = regular.copy(employmentEnd = atStep.copy(paidLeaveDays = 8))
        assertEquals(ParoResult.Review(ParoIssue.DATES_OR_CALENDAR), Paro2026.contributory(early))
    }
}
