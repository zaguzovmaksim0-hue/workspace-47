package dev.junta.firmamobile.bajamedica

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BajaTimelineTest {
    private val start = LocalDate.of(2026, 12, 1)
    private val pay = DailyPay(BigDecimal("80"), BigDecimal("100"))
    private val worker = Employee(Coverage.GENERAL_ACTIVE, Contributions(lastFive = 180))

    private fun estimate(
        gap: Int,
        used: Int,
        relation: Relation = Relation.CONFIRMED_SAME_OR_SIMILAR,
        duration: Int = 1,
        cause: Cause = Cause.COMMON_ILLNESS
    ): Estimate {
        val previous = PriorLeave(start.minusDays(gap.toLong()), used, relation)
        return BajaMedica.estimate(Baja(cause, start, start.plusDays(duration - 1L), previous), pay, worker)
    }

    @Test fun confirmedRelapseContinuesRunningDaysButNeverPaysForTheGap() {
        val result = estimate(gap = 180, used = 14, duration = 7) as Estimate.Calculated
        assertEquals((15..21).toList(), result.days.map { it.processDay })
        assertEquals(start, result.days.first().date)
        assertEquals(BigDecimal("48.00"), result.employerBenefit)
        assertEquals(BigDecimal("300.00"), result.insurerBenefit)
        assertEquals(start.plusDays(350), result.milestones.review365)
        val occupational = estimate(1, 8, cause = Cause.WORK_ACCIDENT) as Estimate.Calculated
        assertEquals(BigDecimal("60.00"), occupational.total)
        assertEquals(BigDecimal("0.00"), occupational.employerSalary)
    }

    @Test fun menstruationIsAlwaysANewProcessAndUnknownRelatednessMustNotGuess() {
        val reset = estimate(1, 21, cause = Cause.SECONDARY_MENSTRUATION) as Estimate.Calculated
        assertEquals(1, reset.days.single().processDay)
        assertEquals(BigDecimal("100.00"), reset.total)
        val uncertain = estimate(180, 10, Relation.UNKNOWN) as Estimate.Unknown
        assertEquals(Review.RELAPSE, uncertain.reason)
        assertEquals(1, (estimate(181, 10, Relation.UNKNOWN) as Estimate.Calculated).days.single().processDay)
        assertThrows(IllegalArgumentException::class.java) { estimate(0, 5) }
        assertThrows(IllegalArgumentException::class.java) { estimate(15, 0) }
    }

    @Test fun statutoryMilestonesCountOnlyItDaysAndDoNotGrant730DaysOfBenefits() {
        val full = Baja(Cause.COMMON_ILLNESS, start, start.plusDays(544))
        val result = BajaMedica.estimate(full, pay, worker) as Estimate.Calculated
        assertEquals(start.plusDays(364), result.milestones.review365)
        assertEquals(start.plusDays(544), result.milestones.lastIt545)
        assertEquals(start.plusDays(729), result.milestones.outerLimit730)
        val restarted = estimate(20, 365, duration = 180) as Estimate.Calculated
        assertNull(restarted.milestones.review365)
        assertEquals(start.plusDays(179), restarted.milestones.lastIt545)
        assertEquals(545, restarted.days.last().processDay)
        assertEquals(Review.PERMANENT_ASSESSMENT, (estimate(2, 544, duration = 2) as Estimate.Unknown).reason)
        assertEquals(Review.PERMANENT_ASSESSMENT, (estimate(200, 545) as Estimate.Unknown).reason)
        val huge = Baja(Cause.COMMON_ILLNESS, start, LocalDate.MAX)
        assertTrue(BajaMedica.estimate(huge, pay, worker) is Estimate.Unknown)
    }

    @Test fun seededReopeningsOnlyCarryConfirmedDaysAcrossGapsOfOneTo180Inclusive() {
        val random = Random(169)
        repeat(400) {
            val gap = random.nextInt(1, 365)
            val used = random.nextInt(1, 540)
            val related = random.nextBoolean()
            val relation = if (related) Relation.CONFIRMED_SAME_OR_SIMILAR else Relation.DIFFERENT
            val result = estimate(gap, used, relation) as Estimate.Calculated
            val previous = if (related && gap <= 180) used else 0
            assertEquals(previous + 1, result.days.single().processDay)
            assertEquals(start.plusDays(544L - previous), result.milestones.lastIt545)
        }
    }

    @Test fun electronicRouteUsesActualReceiptsAndDoesNotRequireAWorkerDelivery() {
        val friday = LocalDate.of(2026, 12, 4)
        val holiday = setOf(friday.plusDays(3), friday.plusDays(4))
        val report = MedicalReport(ParteKind.BAJA, friday, 1, friday.plusDays(5), friday.plusDays(6))
        val route = report.deadlines(holiday, redRequired = true)
        assertFalse(route.employeeDeliversCopy)
        assertEquals(LocalDate.of(2026, 12, 9), route.providerToInssBy)
        assertEquals(LocalDate.of(2026, 12, 10), route.inssToCompanyBy)
        assertEquals(LocalDate.of(2026, 12, 15), route.companyToRedBy)
        assertNull(report.deadlines(holiday, redRequired = false).companyToRedBy)
        val pending = MedicalReport(ParteKind.BAJA, friday, 1).deadlines(holiday, true)
        assertNull(pending.inssToCompanyBy)
        assertNull(pending.companyToRedBy)
    }

    @Test fun noEmployerReturnForConfirmationOrDischargeAndNoBackwardsTimelines() {
        for (kind in listOf(ParteKind.ALTA, ParteKind.CONFIRMACION)) {
            val report = MedicalReport(kind, start, 365, start, start)
            assertNull(report.deadlines(emptySet(), true).companyToRedBy)
        }
        assertThrows(IllegalArgumentException::class.java) { MedicalReport(ParteKind.ALTA, start, 366) }
        assertThrows(IllegalArgumentException::class.java) {
            MedicalReport(ParteKind.BAJA, start, 1, start.plusDays(1), start)
        }
    }
}
