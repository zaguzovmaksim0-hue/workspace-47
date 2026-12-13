package dev.junta.firmamobile.dgt

import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DgtPrescriptionTest {
    private val clear = DgtHistory.VERIFIED_UNINTERRUPTED
    private val event = LocalDate.of(2024, 2, 29)

    @Test fun offenceClockStartsOnTheFactAndDoesNotAssumeNinetyOrOneHundredEightyDays() {
        val act = LocalDate.of(2023, 11, 30)
        val light = DgtClock.MINOR_OFFENCE.inspect(act, event, clear).known()
        assertEquals(act, light.startsOn)
        assertEquals(event, light.eventAnniversary)
        assertTrue(light.reviewDue)
        for (kind in listOf(DgtClock.SERIOUS_OFFENCE, DgtClock.VERY_SERIOUS_OFFENCE)) {
            val serious = kind.inspect(act, event, clear).known()
            assertEquals(act, serious.startsOn)
            assertEquals(LocalDate.of(2024, 5, 30), serious.eventAnniversary)
            assertFalse(serious.reviewDue)
        }
    }

    @Test fun finalityAndCollectionAreDifferentAnchorsEvenThoughEachFinePeriodIsFourYears() {
        val voluntaryEnd = event.plusDays(15)
        val after = event.plusYears(4)
        val fine = DgtClock.FINAL_FINE.inspect(event, after, clear).known()
        val debt = DgtClock.LGT_COLLECTION.inspect(voluntaryEnd, after, clear).known()
        assertEquals(event.plusDays(1), fine.startsOn)
        assertEquals(voluntaryEnd.plusDays(1), debt.startsOn)
        assertTrue(fine.reviewDue)
        assertFalse(debt.reviewDue)
        assertEquals(voluntaryEnd.plusYears(4), debt.eventAnniversary)
        val suspension = DgtClock.ARTICLE_80_SUSPENSION.inspect(event, after, clear).known()
        assertEquals(LocalDate.of(2025, 2, 28), suspension.eventAnniversary)
    }

    @Test fun anyMissingHistoryOrInterruptionPreventsAFalsePrescriptionDate() {
        for (clock in DgtClock.entries) {
            for (status in listOf(DgtHistory.INCOMPLETE, DgtHistory.INTERRUPTED_OR_SPECIAL)) {
                val result = clock.inspect(event, event.plusYears(10), status)
                assertEquals(DgtEstimate.Unknown(DgtIssue.CHECK_HISTORY), result)
            }
            assertEquals(DgtEstimate.Unknown(DgtIssue.EVENT_REQUIRED), clock.inspect(null, event, clear))
            assertTrue(clock.inspect(event.plusDays(1), event, clear) is DgtEstimate.Unknown)
            assertTrue(clock.inspect(LocalDate.MAX, LocalDate.MAX, clear) is DgtEstimate.Unknown)
        }
    }

    @Test fun seededAnniversariesAreNeverRoundedToFixedDayCountsOrNextMonday() {
        val random = Random(35003L)
        val months = mapOf(
            DgtClock.MINOR_OFFENCE to 3L,
            DgtClock.SERIOUS_OFFENCE to 6L,
            DgtClock.VERY_SERIOUS_OFFENCE to 6L,
            DgtClock.ARTICLE_80_SUSPENSION to 12L,
            DgtClock.FINAL_FINE to 48L,
            DgtClock.LGT_COLLECTION to 48L,
        )
        repeat(1_500) {
            val day = event.plusDays(random.nextInt(5_000).toLong())
            val kind = DgtClock.entries[random.nextInt(DgtClock.entries.size)]
            val mark = day.plusMonths(months.getValue(kind))
            assertFalse(kind.inspect(day, mark.minusDays(1), clear).known().reviewDue)
            assertTrue(kind.inspect(day, mark, clear).known().reviewDue)
        }
    }

    @Test fun unknownCalendarAlwaysClosedAndOverflowingDatesFailClosed() {
        for (period in DgtPeriod.entries) {
            for (calendar in listOf(DgtCalendar { null }, DgtCalendar { false })) {
                val unknown = period.deadline(event, event, calendar)
                assertEquals(DgtEstimate.Unknown(DgtIssue.CALENDAR_REQUIRED), unknown)
            }
            for (extreme in listOf(LocalDate.MIN, LocalDate.MAX)) {
                val unknown = period.deadline(extreme, extreme, weekdays)
                assertEquals(DgtEstimate.Unknown(DgtIssue.CHECK_DATES), unknown)
            }
        }
    }
}
