package dev.junta.firmamobile.puntosdgt

import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PuntosDgtTest {
    private val start = LocalDate.of(2025, 1, 1)
    private val full = PointOpening(start, InitialCredit.TWELVE)
    private val novice = PointOpening(start, InitialCredit.NOVICE)

    @Test
    fun noviceAndReissuedNeedTwoThenThreeThenThreeCleanYears() {
        val expected = listOf(8, 12, 14, 15)
        val milestones = listOf(0L, 2L, 5L, 8L)
        for (credit in listOf(InitialCredit.NOVICE, InitialCredit.REISSUED)) {
            val opening = PointOpening(start, credit)
            milestones.forEachIndexed { index, years ->
                val on = start.plusYears(years)
                assertEquals(expected[index], PuntosDgt.simulate(opening, on).points)
                if (index > 0) {
                    val before = PuntosDgt.simulate(opening, on.minusDays(1))
                    assertEquals(expected[index - 1], before.points)
                    assertEquals(on, before.nextAutomatic?.on)
                }
            }
            val result = PuntosDgt.simulate(opening, start.plusYears(50))
            assertEquals(listOf(12, 14, 15), result.changes.map { it.after })
            assertNull(result.nextAutomatic)
        }
    }

    @Test
    fun leapDayClampsByCalendarAndStartsANewBonusPeriod() {
        val leap = LocalDate.of(2024, 2, 29)
        val result = PuntosDgt.simulate(PointOpening(leap, InitialCredit.NOVICE), leap.plusYears(6))
        assertEquals(listOf(LocalDate.of(2026, 2, 28), LocalDate.of(2029, 2, 28)), result.changes.map { it.on })
        assertEquals(14, result.points)
        assertEquals(LocalDate.of(2032, 2, 28), result.nextAutomatic?.on)
    }

    @Test
    fun onlyFinalAndRecordedDebitsCountAndFirmezaRestartsTheClock() {
        val final = start.plusMonths(3)
        val posted = final.plusMonths(2)
        val fine = PointPenalty(start, 4, final, posted)
        val beforeFinal = PuntosDgt.simulate(full, final.minusDays(1), listOf(fine))
        assertEquals(12, beforeFinal.points)
        assertEquals(setOf(Observation.NOT_FINAL), beforeFinal.observations)
        val unposted = PuntosDgt.simulate(full, posted.minusDays(1), listOf(fine))
        assertEquals(12, unposted.points)
        assertEquals(setOf(Observation.NOT_RECORDED), unposted.observations)
        val charged = PuntosDgt.simulate(full, posted, listOf(fine))
        assertEquals(8, charged.points)
        assertEquals(final.plusYears(2), charged.nextAutomatic?.on)
        val restored = PuntosDgt.simulate(full, final.plusYears(2), listOf(fine))
        assertEquals(12, restored.points)
        assertEquals(final.plusYears(5), restored.nextAutomatic?.on)
    }

    @Test
    fun pendingAndOutOfTimeAnnotationsCannotDebitOrRemoveDailyCap() {
        val late = start.plusYears(1).plusDays(1)
        val events = listOf(
            PointPenalty(start, 6, null, null),
            PointPenalty(start, 6, start, null),
            PointPenalty(start, 6, start, late, OffenceClass.ART_77_E),
            PointPenalty(start, 6, start, start),
            PointPenalty(start, 4, start, start)
        )
        val result = PuntosDgt.simulate(full, late, events)
        assertEquals(4, result.points)
        assertTrue(Observation.RECORDING_EXPIRED in result.observations)
        assertTrue(Observation.NOT_FINAL in result.observations)
        assertTrue(Observation.DAILY_CAP in result.observations)
    }

    @Test
    fun dayCapUsesOffenceNotPostingDateAndLateExceptionReleasesWithheldPoints() {
        val seasoned = full.copy(on = start.minusYears(2))
        val day = start.plusYears(4)
        val later = day.plusDays(10)
        val events = listOf(
            PointPenalty(day, 6, day, day),
            PointPenalty(day, 4, day, later),
            PointPenalty(day, 4, day, later.plusDays(1), OffenceClass.ART_77_C)
        )
        assertEquals(7, PuntosDgt.simulate(seasoned, later, events).points)
        val result = PuntosDgt.simulate(seasoned, later.plusDays(1), events.reversed())
        assertEquals(1, result.points)
        assertEquals(listOf(9, 7, 1), result.changes.takeLast(3).map { it.after })
        val separate = events.take(2).mapIndexed { i, e -> e.copy(offenceOn = day.minusDays(i.toLong())) }
        assertEquals(5, PuntosDgt.simulate(seasoned, later, separate.map { it.copy(recordedOn = later) }).points)
    }

    @Test
    fun onlyTheEightArticle77ExceptionsCanLiftTheDailyCap() {
        val exceptions = setOf("ART_77_A", "ART_77_C", "ART_77_D", "ART_77_E", "ART_77_F",
            "ART_77_G", "ART_77_H", "ART_77_I")
        assertEquals(exceptions, OffenceClass.entries.filter { it.muyGraveUnbounded }.map { it.name }.toSet())
        for (category in OffenceClass.entries) {
            val events = listOf(PointPenalty(start, 6, start, start), PointPenalty(start, 6, start, start, category))
            val result = PuntosDgt.simulate(full, start, events)
            assertEquals(if (category.muyGraveUnbounded) 0 else 4, result.points)
        }
    }

    @Test
    fun partialCourseNeverAwardsUnusedStartingCreditOrBonusPoints() {
        val course = PartialCourse(start.plusDays(10))
        val untouched = PuntosDgt.simulate(novice, course.completedOn, listOf(course))
        assertEquals(8, untouched.points)
        assertTrue(Observation.NOTHING_TO_RECOVER in untouched.observations)
        val fine = PointPenalty(start, 3, start, start)
        val capped = PuntosDgt.simulate(novice, start.plusMonths(2), listOf(course, fine))
        assertEquals(8, capped.points)
        assertEquals(start.plusYears(2), capped.nextAutomatic?.on)
        val experienced = PuntosDgt.simulate(full, course.completedOn, listOf(fine, course))
        assertEquals(12, experienced.points)
        assertEquals(course.completedOn.plusYears(3), experienced.nextAutomatic?.on)
        val bonus = start.plusYears(7)
        val extra = PointPenalty(bonus, 2, bonus, bonus)
        val above = PuntosDgt.simulate(full, bonus, listOf(extra, PartialCourse(bonus)))
        assertEquals(13, above.points)
        assertNull(above.partial)
        assertEquals(13, PuntosDgt.simulate(full, bonus.plusYears(2), listOf(extra)).points)
    }

    @Test
    fun fourPointsFromFavourableCompletionAndNoEarlySecondCourse() {
        for (professional in listOf(false, true)) {
            val opening = full.copy(professional = professional)
            val done = start.plusDays(10)
            val due = done.plusYears(if (professional) 1 else 2)
            val events = listOf(
                PointPenalty(start, 6, start, start),
                PartialCourse(done, start.plusDays(7)),
                PointPenalty(done.plusMonths(2), 4, done.plusMonths(2), done.plusMonths(2))
            )
            assertEquals(10, PuntosDgt.simulate(opening, done, events).points)
            val early = PuntosDgt.simulate(opening, due, events + PartialCourse(due.minusDays(1)))
            assertEquals(6, early.points)
            assertEquals(PartialOption(due, 4), early.partial)
            assertTrue(Observation.COURSE_COOLDOWN in early.observations)
            assertEquals(10, PuntosDgt.simulate(opening, due, events + PartialCourse(due)).points)
        }
    }

    @Test
    fun autoRecoveryDoesNotWaitForPartialCourseCooldown() {
        val events = listOf(PointPenalty(start, 6, start, start), PartialCourse(start.plusDays(3)))
        val before = PuntosDgt.simulate(full, start.plusYears(2).minusDays(1), events)
        assertEquals(10, before.points)
        assertNull(before.partial)
        val after = PuntosDgt.simulate(full, start.plusYears(2), events)
        assertEquals(12, after.points)
        assertNull(after.partial)
    }

    @Test
    fun invalidScaleImpossibleDatesAndExcessiveInputAreRejected() {
        for (points in listOf(-6, 0, 1, 5, 7, 8, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { PointPenalty(start, points, start, start) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PointPenalty(start, 4, start, start, OffenceClass.ART_77_E)
        }
        assertThrows(IllegalArgumentException::class.java) { PointPenalty(start, 4, null, start) }
        assertThrows(IllegalArgumentException::class.java) { PointPenalty(start, 4, start.minusDays(1), null) }
        assertThrows(IllegalArgumentException::class.java) { PointPenalty(start, 4, start.plusDays(1), start) }
        assertThrows(IllegalArgumentException::class.java) { PuntosDgt.simulate(full, start.minusDays(1)) }
        assertThrows(IllegalArgumentException::class.java) { PuntosDgt.simulate(full, LocalDate.MAX) }
        assertThrows(IllegalArgumentException::class.java) {
            PuntosDgt.simulate(full, start, List(10_001) { PointPenalty(start, 2, start, start) })
        }
    }

    @Test
    fun aPendingOrFutureOffenceCannotBlockTheCleanPeriodOrLeakItsOutcome() {
        val future = start.plusYears(5)
        val asOf = start.plusYears(2)
        val history = listOf(PointPenalty(start, 6, null, null), PointPenalty(future, 6, future, future))
        val result = PuntosDgt.simulate(novice, asOf, history)
        assertEquals(12, result.points)
        assertEquals(setOf(Observation.NOT_FINAL), result.observations)
        assertEquals(result, PuntosDgt.simulate(novice, asOf, history.take(1)))
        val confirmed = PointPenalty(start.plusYears(1), 2, asOf.minusDays(1), asOf)
        val debited = PuntosDgt.simulate(novice, asOf, history + confirmed)
        assertEquals(6, debited.points)
        assertEquals(asOf.minusDays(1).plusYears(2), debited.nextAutomatic?.on)
    }

    @Test
    fun priorCourseRestrictsANewOpeningAndRecoveryIsLimitedToTheShortfall() {
        val before = start.minusMonths(1)
        val opening = full.copy(priorPartialCourseOn = before)
        val events = listOf(PointPenalty(start, 2, start, start))
        val qualified = before.plusYears(2)
        val result = PuntosDgt.simulate(opening, start, events)
        assertEquals(PartialOption(qualified, 2), result.partial)
        val tooEarly = PuntosDgt.simulate(opening, start, events + PartialCourse(start))
        assertEquals(10, tooEarly.points)
        assertTrue(Observation.COURSE_COOLDOWN in tooEarly.observations)
        assertEquals(12, PuntosDgt.simulate(opening, qualified, events + PartialCourse(qualified)).points)
    }

    @Test
    fun eventBoundAndCourseRegimeHaveExplicitInclusiveEdges() {
        val overdue = start.plusYears(1).plusDays(1)
        val lastDay = PointPenalty(start, 2, start, start.plusYears(1))
        assertEquals(10, PuntosDgt.simulate(full, overdue, listOf(lastDay)).points)
        assertEquals(12, PuntosDgt.simulate(full, overdue, listOf(lastDay.copy(recordedOn = overdue))).points)
        val repeated = List(10_000) { lastDay }
        assertEquals(4, PuntosDgt.simulate(full, overdue, repeated).points)
        val effective = LocalDate.of(2024, 11, 4)
        assertEquals(effective, PartialCourse(effective).startedOn)
        assertThrows(IllegalArgumentException::class.java) { PartialCourse(effective, effective.minusDays(1)) }
    }

    @Test
    fun aCourseBeforeADelayedPostingDoesNotMoveTheLatestFirmeza() {
        val final = start.plusDays(7)
        val posted = start.plusMonths(3)
        val events = listOf(
            PointPenalty(start, 4, start, start),
            PointPenalty(start.plusDays(2), 2, final, posted),
            PartialCourse(start.plusMonths(1))
        )
        val forecast = PuntosDgt.simulate(full, posted, events)
        assertEquals(listOf(8, 12, 10), forecast.changes.map { it.after })
        assertEquals(final.plusYears(2), forecast.nextAutomatic?.on)
        assertEquals(12, PuntosDgt.simulate(full, final.plusYears(2), events).points)
    }

    @Test
    fun seededRandomPenaltiesRespectIndependentDayTotalsAndNeverGoNegative() {
        val random = Random(610661L)
        val day = start.plusYears(6)
        repeat(500) {
            val penalties = List(1 + random.nextInt(10)) {
                val offence = day.plusDays(random.nextInt(3).toLong())
                val category = if (random.nextInt(6) == 0) OffenceClass.ART_77_A else OffenceClass.OTHER
                val cost = if (category == OffenceClass.OTHER) listOf(2, 3, 4, 6)[random.nextInt(4)] else 6
                PointPenalty(offence, cost, offence.plusDays(1), day.plusDays(3L + random.nextInt(40)), category)
            }
            val debit = penalties.groupBy { it.offenceOn }.values.sumOf { sameDay ->
                val points = sameDay.sumOf { it.points }
                if (sameDay.any { it.category == OffenceClass.ART_77_A }) points else minOf(points, 8)
            }
            val asOf = day.plusDays(50)
            val result = PuntosDgt.simulate(full, asOf, penalties)
            assertEquals(maxOf(15 - debit, 0), result.points)
            assertEquals(result, PuntosDgt.simulate(full, asOf, penalties.reversed()))
            assertTrue(result.changes.all { it.after in 0..15 && it.on <= asOf })
            assertTrue(result.changes.zipWithNext().all { (a, b) -> a.on <= b.on && a.after == b.before })
        }
    }
}
