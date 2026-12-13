package dev.junta.firmamobile.dgt

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DgtCollectionTest {
    private val start = LocalDate.of(2026, 3, 2)
    private val service = LocalDate.of(2026, 3, 15)
    private val cutoff = LocalDate.of(2026, 3, 20)
    private val facts = DgtEnforcement(
        BigDecimal("200"), start, service, null, null, DgtHistory.VERIFIED_UNINTERRUPTED,
    )

    private fun charge(
        record: DgtEnforcement,
        day: LocalDate = cutoff,
        calendar: DgtCalendar = weekdays,
    ) = record.assess(day, calendar).known() as DgtCollection.Charge

    @Test fun noServiceAndNoSettlementIsNotYetAFivePercentCharge() {
        val noOrder = facts.copy(orderServedOn = null)
        val pending = noOrder.assess(cutoff.plusYears(1), weekdays).known() as DgtCollection.Pending
        assertNull(pending.orderDeadline)
        val paid = charge(noOrder.copy(principalSettledOn = start))
        assertEquals(DgtRate.EXECUTIVE, paid.rate)
        assertEquals(BigDecimal("10.00"), paid.surcharge)
        assertEquals(BigDecimal("210.00"), paid.subtotalBeforeInterestAndCosts)
        assertFalse(paid.interestMayApply)
    }

    @Test fun earlierFullPrincipalBeatsAReceivedOrderButDayPrecisionCannotOrderTwoEvents() {
        val early = facts.copy(principalSettledOn = service.minusDays(1))
        assertEquals(DgtRate.EXECUTIVE, charge(early).rate)
        val ambiguous = facts.copy(principalSettledOn = service)
        assertEquals(DgtEstimate.Unknown(DgtIssue.SAME_DAY_ORDER_UNKNOWN), ambiguous.assess(cutoff, weekdays))
    }

    @Test fun bothPrincipalAndReducedSurchargeMustBeSettledInFullByTheInclusiveDeadline() {
        val principalOnly = facts.copy(principalSettledOn = cutoff)
        val both = principalOnly.copy(reducedSurchargeSettledOn = cutoff)
        val assessed = charge(both)
        assertEquals(DgtRate.REDUCED, assessed.rate)
        assertEquals(BigDecimal("20.00"), assessed.surcharge)
        assertEquals(BigDecimal("220.00"), assessed.subtotalBeforeInterestAndCosts)
        assertFalse(assessed.interestMayApply)
        for (record in listOf(facts, principalOnly, facts.copy(reducedSurchargeSettledOn = cutoff))) {
            val pending = record.assess(cutoff, weekdays).known() as DgtCollection.Pending
            assertEquals(cutoff, pending.orderDeadline?.lastDay)
            val ordinary = charge(record, cutoff.plusDays(1))
            assertEquals(DgtRate.ORDINARY, ordinary.rate)
            assertEquals(BigDecimal("40.00"), ordinary.surcharge)
            assertEquals(BigDecimal("240.00"), ordinary.subtotalBeforeInterestAndCosts)
            assertTrue(ordinary.interestMayApply)
        }
    }

    @Test fun lateSettlementDoesNotEarnTheReducedRateOrStackTwoRates() {
        val late = cutoff.plusDays(1)
        for (record in listOf(
            facts.copy(principalSettledOn = late, reducedSurchargeSettledOn = cutoff),
            facts.copy(principalSettledOn = cutoff, reducedSurchargeSettledOn = late),
        )) {
            val ordinary = charge(record, late)
            assertEquals(DgtRate.ORDINARY, ordinary.rate)
            assertEquals(BigDecimal("40.00"), ordinary.surcharge)
        }
    }

    @Test fun orderOnSixteenthMovesToFifthOfNextMonthThenRollsOverClosures() {
        val last = LocalDate.of(2026, 4, 7)
        val closedMonday = DgtCalendar { it != last.minusDays(1) }
        val record = facts.copy(
            orderServedOn = service.plusDays(1),
            principalSettledOn = last,
            reducedSurchargeSettledOn = last,
        )
        assertEquals(DgtRate.REDUCED, charge(record, last, closedMonday).rate)
        assertEquals(DgtRate.ORDINARY, charge(record, last).rate)
        val unknown = record.assess(last, DgtCalendar { null })
        assertEquals(DgtEstimate.Unknown(DgtIssue.CALENDAR_REQUIRED), unknown)
    }

    @Test fun noGuessForInterruptedRecordsOrImpossibleTimelines() {
        for (record in listOf(
            facts.copy(executiveFrom = null),
            facts.copy(executiveFrom = cutoff.plusDays(1)),
            facts.copy(orderServedOn = start.minusDays(1)),
            facts.copy(orderServedOn = cutoff.plusDays(1)),
            facts.copy(principalSettledOn = start.minusDays(1)),
            facts.copy(principalSettledOn = cutoff.plusDays(1)),
            facts.copy(reducedSurchargeSettledOn = service.minusDays(1)),
            facts.copy(reducedSurchargeSettledOn = cutoff.plusDays(1)),
            facts.copy(orderServedOn = null, reducedSurchargeSettledOn = cutoff),
            facts.copy(history = DgtHistory.INTERRUPTED_OR_SPECIAL),
            facts.copy(history = DgtHistory.INCOMPLETE),
        )) {
            assertTrue(record.assess(cutoff, weekdays) is DgtEstimate.Unknown)
        }
        assertThrows(IllegalArgumentException::class.java) { facts.copy(outstandingAtStart = BigDecimal.ZERO) }
    }

    @Test fun seededDateBoundariesAndCentRoundingForThreeMutuallyExclusiveRates() {
        val random = Random(35002L)
        repeat(1_500) {
            val order = service.plusDays(random.nextInt(5_000).toLong())
            val month = if (order.dayOfMonth <= 15) order else order.plusMonths(1)
            var last = month.withDayOfMonth(if (month == order) 20 else 5)
            while (last.dayOfWeek.value > 5) last = last.plusDays(1)
            val cents = 1L + random.nextInt(2_000_000)
            val principal = BigDecimal.valueOf(cents, 2)
            val base = facts.copy(outstandingAtStart = principal, orderServedOn = order)
            val pending = base.assess(last, weekdays).known() as DgtCollection.Pending
            assertEquals(last, pending.orderDeadline?.lastDay)
            val early = base.copy(principalSettledOn = order.minusDays(1))
            val reduced = base.copy(principalSettledOn = last, reducedSurchargeSettledOn = last)
            for ((record, rate) in listOf(early to 5, reduced to 10, base to 20)) {
                val actual = charge(record, last.plusDays(1))
                val extra = BigDecimal.valueOf((cents * rate + 50) / 100, 2)
                assertEquals(extra, actual.surcharge)
                assertEquals(principal + extra, actual.subtotalBeforeInterestAndCosts)
            }
        }
    }
}
