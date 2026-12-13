package dev.junta.firmamobile.bajamedica

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BajaMedicaTest {
    private val start = LocalDate.of(2026, 12, 1)
    private val pay = DailyPay(BigDecimal("80.00"), BigDecimal("100"))
    private val worker = Employee(Coverage.GENERAL_ACTIVE, Contributions(lastFive = 180), Payer.MUTUA)

    private fun leave(cause: Cause, days: Int = 21) = Baja(cause, start, start.plusDays(days - 1L))

    private fun calculate(
        baja: Baja,
        employee: Employee = worker,
        agreement: Convenio? = null,
        amounts: DailyPay = pay
    ) = BajaMedica.estimate(baja, amounts, employee, agreement) as Estimate.Calculated

    @Test fun commonIllnessChargesExactlyTwelveDaysToTheEmployerThenChangesRateOnDay21() {
        val result = calculate(leave(Cause.COMMON_ILLNESS))
        val days = result.days
        assertEquals((1..21).toList(), days.map { it.processDay })
        assertEquals(start.plusDays(20), days.last().date)
        assertEquals(List(3) { Payer.NONE }, days.take(3).map { it.payer })
        assertEquals(List(12) { Payer.EMPLOYER }, days.slice(3..14).map { it.payer })
        assertEquals(List(6) { Payer.MUTUA }, days.takeLast(6).map { it.payer })
        assertEquals(BigDecimal("48.00"), days[19].amount)
        assertEquals(BigDecimal("60.00"), days[20].amount)
        assertEquals(BigDecimal("576.00"), result.employerBenefit)
        assertEquals(BigDecimal("300.00"), result.insurerBenefit)
        assertEquals(BigDecimal("0.00"), result.employerSalary)
        assertEquals(BigDecimal("876.00"), result.total)
    }

    @Test fun aShorterCertifiedLifetimeAlsoProvesThereCannotBe180DaysInFiveYears() {
        val employee = Employee(Coverage.GENERAL_ACTIVE, Contributions(lifetime = 179))
        val result = BajaMedica.estimate(leave(Cause.COMMON_ILLNESS), pay, employee)
        assertEquals(Carencia.ILLNESS, (result as Estimate.NotMet).missing)
    }

    @Test fun commonIllnessRequiresEvidenceButAccidentsDoNot() {
        val common = leave(Cause.COMMON_ILLNESS)
        val short = Employee(Coverage.GENERAL_ACTIVE, Contributions(lastFive = 179))
        val missing = Employee(Coverage.GENERAL_ACTIVE)
        assertTrue(BajaMedica.estimate(common, pay, short) is Estimate.NotMet)
        assertEquals(Review.CONTRIBUTIONS, (BajaMedica.estimate(common, pay, missing) as Estimate.Unknown).reason)
        val accident = calculate(leave(Cause.NON_WORK_ACCIDENT), missing)
        assertEquals(BigDecimal("876.00"), accident.total)
        assertEquals(Payer.INSS_OR_MUTUA, accident.days.last().payer)
    }

    @Test fun occupationalCasesSeparateFullSalaryFromBenefitEvenWithNoContributions() {
        val noHistory = Employee(Coverage.GENERAL_ACTIVE, insurer = Payer.INSS)
        for (cause in listOf(Cause.WORK_ACCIDENT, Cause.OCCUPATIONAL_DISEASE)) {
            val result = calculate(leave(cause, 2), noHistory)
            assertEquals(BigDecimal("100.00"), result.employerSalary)
            assertEquals(BigDecimal("0.00"), result.employerBenefit)
            assertEquals(BigDecimal("60.00"), result.insurerBenefit)
            assertEquals(Payer.INSS, result.days.last().payer)
        }
    }

    @Test fun newSpecialLeaveLawDoesNotChangeAPreDecemberProcessRetroactively() {
        val old = Baja(Cause.SECONDARY_MENSTRUATION, start.minusDays(1), start)
        val noHistory = Employee(Coverage.GENERAL_ACTIVE)
        val prior = calculate(old, noHistory)
        assertEquals(BigDecimal("96.00"), prior.insurerBenefit)
        assertEquals(BigDecimal("0.00"), prior.employerSalary)
        for (cause in listOf(Cause.SECONDARY_MENSTRUATION, Cause.PREGNANCY_INTERRUPTION)) {
            val after = calculate(leave(cause), noHistory)
            assertEquals(BigDecimal("100.00"), after.employerSalary)
            assertEquals(BigDecimal("972.00"), after.insurerBenefit)
            assertEquals(BigDecimal("0.00"), after.employerBenefit)
        }
        val earlier = Baja(Cause.PREGNANCY_INTERRUPTION, start.minusDays(1), start)
        assertEquals(BigDecimal("148.00"), calculate(earlier, noHistory).total)
    }

    @Test fun gestationWeek39UsesAgeAtBajaAndTwoAlternativeContributionRoutes() {
        val baja = Baja(Cause.WEEK_39, start, start.plusDays(1), gestation = Gestation(start, false))
        fun check(age: Int?, recent: Int?, lifetime: Int?): Estimate {
            val history = Contributions(lastSeven = recent, lifetime = lifetime, ageAtBaja = age)
            return BajaMedica.estimate(baja, pay, Employee(Coverage.GENERAL_ACTIVE, history))
        }
        assertTrue(check(null, null, null) is Estimate.Unknown)
        assertEquals(BigDecimal("148.00"), (check(20, 0, 0) as Estimate.Calculated).total)
        assertTrue(check(21, 89, 179) is Estimate.NotMet)
        assertTrue(check(21, 90, null) is Estimate.Calculated)
        assertTrue(check(25, 0, 180) is Estimate.Calculated)
        assertTrue(check(26, 179, 359) is Estimate.NotMet)
        assertTrue(check(26, 179, null) is Estimate.Unknown)
        assertTrue(check(26, null, 179) is Estimate.NotMet)
        assertTrue(check(21, null, 89) is Estimate.NotMet)
        assertTrue(check(26, null, 360) is Estimate.Calculated)
        assertTrue(check(26, 180, 180) is Estimate.Calculated)
    }

    @Test fun noOverlappingBenefitAtBirthOrDuringPregnancyRiskLeave() {
        fun reason(info: Gestation?): Review {
            val baja = Baja(Cause.WEEK_39, start, start.plusDays(4), gestation = info)
            return (BajaMedica.estimate(baja, pay, worker) as Estimate.Unknown).reason
        }
        assertEquals(Review.GESTATION, reason(null))
        assertEquals(Review.GESTATION, reason(Gestation(start.plusDays(1), false)))
        assertEquals(Review.GESTATION, reason(Gestation(start, true)))
        assertEquals(Review.GESTATION, reason(Gestation(start, false, start.plusDays(4))))
    }

    @Test fun convenioOnlyTopsUpCoveredDaysAndNeverReducesAnExistingBenefit() {
        val common = leave(Cause.COMMON_ILLNESS, 5)
        val complete = Convenio(BigDecimal("100"), 1..5)
        assertEquals(BigDecimal("500.00"), calculate(common, agreement = complete).total)
        val partial = Convenio(BigDecimal("75.5"), 3..4)
        val calculated = calculate(common, agreement = partial)
        assertEquals(BigDecimal("103.00"), calculated.topUp)
        assertEquals(BigDecimal("199.00"), calculated.total)
        val higherBase = DailyPay(BigDecimal("200"), BigDecimal("100"))
        assertEquals(BigDecimal("0.00"), calculate(leave(Cause.WORK_ACCIDENT), worker, complete, higherBase).topUp)
        assertEquals(BigDecimal("0.00"), calculate(common).topUp)
    }

    @Test fun halfUpIsAppliedToDailyEurosBeforeAddingTheLines() {
        val amounts = DailyPay(BigDecimal("100.10"), BigDecimal("92.99"))
        val result = calculate(leave(Cause.WORK_ACCIDENT, 3), amounts = amounts)
        assertEquals(BigDecimal("75.08"), result.days.last().amount)
        assertEquals(BigDecimal("243.15"), result.total)
    }

    @Test fun estimatesBeyondReviewedRulesAreMarkedAsProjectionsAndOlderRegimesNeedReview() {
        val future = LocalDate.of(2027, 1, 1)
        val old = LocalDate.of(2023, 5, 31)
        assertTrue(calculate(Baja(Cause.COMMON_ILLNESS, future, future)).projectsBeyondReview)
        val unknown = BajaMedica.estimate(Baja(Cause.COMMON_ILLNESS, old, old), pay, worker) as Estimate.Unknown
        assertEquals(Review.DATES, unknown.reason)
    }

    @Test fun invalidInputsAndUnsupportedCoverageNeverYieldAnInventedEntitlement() {
        val common = leave(Cause.COMMON_ILLNESS)
        val other = Employee(Coverage.OTHER_OR_UNKNOWN)
        assertTrue(BajaMedica.estimate(common, pay, other) is Estimate.Unknown)
        assertTrue(BajaMedica.estimate(leave(Cause.OTHER), pay, worker) is Estimate.Unknown)
        assertThrows(IllegalArgumentException::class.java) { Baja(common.cause, start, start.minusDays(1)) }
        assertThrows(IllegalArgumentException::class.java) { Contributions(lastFive = -1) }
        assertThrows(IllegalArgumentException::class.java) { Contributions(lastFive = 5, lastSeven = 4) }
        assertThrows(IllegalArgumentException::class.java) { Employee(Coverage.GENERAL_ACTIVE, insurer = Payer.NONE) }
        assertThrows(IllegalArgumentException::class.java) { Convenio(BigDecimal("100.01"), 1..5) }
        assertThrows(IllegalArgumentException::class.java) { Convenio(BigDecimal.ONE, 4..3) }
        for (bad in listOf("0", "-0.1", "1E+1000000", "1E-1000000")) {
            assertThrows(IllegalArgumentException::class.java) { DailyPay(BigDecimal(bad), BigDecimal.ONE) }
        }
    }

    @Test fun seededSubsidiesReconcileAndHaveNoGapsOrNegativeTopUps() {
        val random = Random(552026)
        repeat(300) {
            val duration = random.nextInt(1, 546)
            val cause = if (random.nextBoolean()) Cause.WORK_ACCIDENT else Cause.COMMON_ILLNESS
            val base = BigDecimal.valueOf(random.nextLong(1, 30_001), 2)
            val salary = BigDecimal.valueOf(random.nextLong(1, 30_001), 2)
            val target = Convenio(BigDecimal("100"), 1..545)
            val result = calculate(leave(cause, duration), worker, target, DailyPay(base, salary))
            val sum = result.employerSalary + result.employerBenefit + result.insurerBenefit + result.topUp
            assertEquals(sum, result.total)
            assertEquals(duration, result.days.size)
            result.days.forEachIndexed { index, line ->
                val fraction = when {
                    cause == Cause.WORK_ACCIDENT || index >= 20 -> "0.75"
                    index < 3 -> "0"
                    else -> "0.60"
                }
                val benefit = (base * BigDecimal(fraction)).setScale(2, RoundingMode.HALF_UP)
                val expected = if (index == 0 && cause == Cause.WORK_ACCIDENT) salary else benefit
                assertEquals(expected, line.amount)
                assertEquals(start.plusDays(index.toLong()), line.date)
                assertEquals(expected.max(salary), line.amount + line.topUp)
                assertTrue(line.topUp.signum() >= 0)
                assertEquals(2, line.topUp.scale())
            }
        }
    }
}
