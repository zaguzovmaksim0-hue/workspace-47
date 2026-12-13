package dev.junta.firmamobile.puntosdgt

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenceRecoveryTest {
    private val start = LocalDate.of(2025, 9, 1)
    private val zeroDay = start.plusDays(10)
    private val notice = FinalLossNotice(zeroDay.plusDays(15), LocalDate.of(2025, 10, 31))
    private val beginner = PointOpening(start, InitialCredit.NOVICE)
    private val exhausted = listOf(
        PointPenalty(zeroDay, 6, zeroDay, zeroDay),
        PointPenalty(zeroDay, 2, zeroDay, zeroDay)
    )

    @Test
    fun zeroIsNotItselfFinalNoticeAndNeverRecoversByWaitingOrPartialCourse() {
        val awaiting = PuntosDgt.simulate(beginner, notice.notifiedOn.minusDays(1), exhausted + notice)
        assertEquals(0, awaiting.points)
        assertEquals(PointStatus.ZERO_CHECK_WITH_DGT, awaiting.status)
        assertNull(awaiting.recovery)
        val yearsLater = PuntosDgt.simulate(beginner, start.plusYears(9), exhausted + PartialCourse(start.plusYears(1)))
        assertEquals(0, yearsLater.points)
        assertNull(yearsLater.nextAutomatic)
        assertNull(yearsLater.partial)
        assertTrue(Observation.ZERO_BALANCE in yearsLater.observations)
    }

    @Test
    fun waitCountsFromFinalNotificationAndEndOfWaitDoesNotRestorePermission() {
        val result = PuntosDgt.simulate(beginner, start.plusYears(10), exhausted + notice)
        val window = requireNotNull(result.recovery)
        assertFalse(window.repeated)
        assertEquals(LocalDate.of(2026, 4, 30), window.earliestExamOn)
        assertEquals(6L, window.months)
        assertEquals("2.3", window.examFeeCode)
        assertEquals(BigDecimal("28.87"), window.referenceFeeEur)
        assertEquals(PointStatus.LOSS_NOTIFIED, result.status)
        assertEquals(0, result.points)
        assertNull(result.nextAutomatic)
    }

    @Test
    fun provenProfessionalHalvesTheWaitingPeriod() {
        val pro = beginner.copy(professional = true)
        val result = PuntosDgt.simulate(pro, notice.notifiedOn, exhausted + notice)
        assertEquals(3L, result.recovery?.months)
        assertEquals(LocalDate.of(2026, 1, 31), result.recovery?.earliestExamOn)
    }

    @Test
    fun courseThenExamThenActualReissueRestartsAtEight() {
        val exam = LocalDate.of(2026, 4, 30)
        val issued = exam.plusDays(4)
        val events = exhausted + notice + LicenceReissued(notice.notifiedOn.plusMonths(1), exam, issued)
        assertEquals(0, PuntosDgt.simulate(beginner, exam, events).points)
        val reset = PuntosDgt.simulate(beginner, issued, events.reversed())
        assertEquals(8, reset.points)
        assertEquals(PointStatus.POSITIVE, reset.status)
        assertNull(reset.recovery)
        assertEquals(issued.plusYears(2), reset.nextAutomatic?.on)
        assertEquals(12, PuntosDgt.simulate(beginner, issued.plusYears(2), events).points)
        assertEquals(15, PuntosDgt.simulate(beginner, issued.plusYears(8), events).points)
    }

    @Test
    fun repeatWindowUsesDecisionRelativeToReissueNotNoticeOrFirstZero() {
        val issued = LocalDate.of(2026, 4, 30)
        val reissue = LicenceReissued(issued.minusMonths(2), issued, issued)
        val cutoff = issued.plusYears(3)
        val again = listOf(
            PointPenalty(cutoff.minusDays(5), 6, cutoff.minusDays(3), cutoff.minusDays(2), OffenceClass.ART_77_F),
            PointPenalty(cutoff.minusDays(5), 6, cutoff.minusDays(3), cutoff.minusDays(2))
        )
        val history = exhausted + notice + reissue + again
        for (pro in listOf(false, true)) {
            val opening = beginner.copy(professional = pro)
            val delivered = cutoff.plusDays(9)
            val second = history + FinalLossNotice(cutoff.minusDays(1), delivered)
            val repeated = requireNotNull(PuntosDgt.simulate(opening, delivered, second).recovery)
            assertTrue(repeated.repeated)
            assertEquals(delivered.plusMonths(if (pro) 6 else 12), repeated.earliestExamOn)
            val expired = history + FinalLossNotice(cutoff.plusDays(1), delivered)
            val normal = requireNotNull(PuntosDgt.simulate(opening, delivered, expired).recovery)
            assertFalse(normal.repeated)
            assertEquals(delivered.plusMonths(if (pro) 3 else 6), normal.earliestExamOn)
        }
    }

    @Test
    fun aReissuedOpeningIsNotMistakenForAnOrdinaryNovice() {
        val recovered = beginner.copy(credit = InitialCredit.REISSUED)
        val normal = PuntosDgt.simulate(recovered, notice.notifiedOn, exhausted + notice)
        assertEquals(12L, normal.recovery?.months)
        val pro = recovered.copy(professional = true)
        assertEquals(6L, PuntosDgt.simulate(pro, notice.notifiedOn, exhausted + notice).recovery?.months)
    }

    @Test
    fun impossibleReinstatementHistoryIsRejectedRatherThanCredited() {
        val exam = LocalDate.of(2026, 4, 30)
        val recovery = LicenceReissued(notice.notifiedOn.plusMonths(1), exam, exam)
        val asOf = exam.plusYears(5)
        val early = recovery.copy(examPassedOn = exam.minusDays(1))
        val stale = recovery.copy(examPassedOn = exam.plusYears(3), issuedOn = exam.plusYears(3))
        val impossible = listOf(
            listOf(notice),
            exhausted + recovery,
            exhausted + notice + early,
            exhausted + notice + stale,
            exhausted + notice + recovery + recovery,
            exhausted + notice.copy(decidedOn = zeroDay.minusDays(1))
        )
        for (history in impossible) {
            assertThrows(IllegalArgumentException::class.java) {
                PuntosDgt.simulate(beginner, asOf, history)
            }
        }
    }
}
