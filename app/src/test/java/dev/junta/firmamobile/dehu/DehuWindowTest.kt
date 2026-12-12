package dev.junta.firmamobile.dehu

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DehuWindowTest {
    // TEAC RG 00/08341/2021: synthetic times; the later DEHú mirror does not restart the first AEAT notice.
    @Test
    fun saturdayCountsAndSundayMidnightClosesTheWindowNotMonday() {
        val notice = DehuNotice(
            route = DehuRoute.MANDATORY,
            dehuAvailableAt = Instant.parse("2021-09-12T08:00:00Z"),
            issuerClock = DehuClock.MADRID,
            sedeAvailableAt = Instant.parse("2021-09-01T14:58:00Z"),
        )
        val cutoff = Instant.parse("2021-09-11T22:00:00Z")
        val before = DehuTimeline.evaluate(notice, cutoff.minusNanos(1)) as DehuState.Available

        assertEquals(LocalDate.of(2021, 9, 11), before.window.lastDay)
        assertEquals(DehuBasis.TEN_CALENDAR_DAYS, before.window.basis)
        assertEquals(cutoff, before.window.expiresAt)
        assertEquals(DehuState.PresumedRejection(before.window), DehuTimeline.evaluate(notice, cutoff))
        assertTrue(DehuTimeline.evaluate(notice, cutoff.plusSeconds(86400)) is DehuState.PresumedRejection)
    }

    @Test
    fun bothClocksCountCalendarDatesAcrossBothDstTransitions() {
        for (clock in DehuClock.entries) {
            val spring = LocalDate.of(2026, 3, 20)
            val autumn = LocalDate.of(2026, 10, 16)
            for ((start, elapsed) in listOf(spring to 239L, autumn to 241L)) {
                val available = start.minusDays(1).atTime(23, 59).atZone(clock.zone).toInstant()
                val notice = DehuNotice(DehuRoute.EXPRESSLY_CHOSEN, available, clock)
                val window = (DehuTimeline.evaluate(notice, available) as DehuState.Available).window

                val firstDay = start.atStartOfDay(clock.zone).toInstant()
                assertEquals(Duration.ofHours(elapsed), Duration.between(firstDay, window.expiresAt))
                assertEquals(start.plusDays(9), window.lastDay)
            }
        }
    }

    @Test
    fun issuerClockIsNotTheReadersZoneAndDateCanChangeNearMidnight() {
        val stamp = Instant.parse("2026-02-25T23:30:00Z")
        val peninsular = DehuNotice(DehuRoute.MANDATORY, stamp, DehuClock.MADRID)
        val madrid = (DehuTimeline.evaluate(peninsular, stamp) as DehuState.Available).window
        val islands = peninsular.copy(issuerClock = DehuClock.CANARY)
        val canary = (DehuTimeline.evaluate(islands, stamp) as DehuState.Available).window

        assertEquals(LocalDate.of(2026, 3, 8), madrid.lastDay)
        assertEquals(Instant.parse("2026-03-08T23:00:00Z"), madrid.expiresAt)
        assertEquals(23, madrid.expiresAt.atZone(DehuClock.CANARY.zone).hour)
        assertEquals(Instant.parse("2026-03-08T00:00:00Z"), canary.expiresAt)
    }

    @Test
    fun leapDayYearEndAndOfficialExtensionUseExclusiveCutoff() {
        val stamp = Instant.parse("2024-02-19T12:30:00Z")
        val notice = DehuNotice(DehuRoute.EXPRESSLY_CHOSEN, stamp, DehuClock.MADRID)
        val cutoff = Instant.parse("2024-02-29T23:00:00Z")

        assertTrue(DehuTimeline.evaluate(notice, cutoff) is DehuState.PresumedRejection)
        val extension = notice.copy(issuerLastDay = LocalDate.of(2024, 3, 4))
        val revised = DehuTimeline.evaluate(extension, cutoff) as DehuState.Available
        assertEquals(DehuBasis.ISSUER_DATE, revised.window.basis)
        assertEquals(Instant.parse("2024-03-04T23:00:00Z"), revised.window.expiresAt)
        val newYear = notice.copy(dehuAvailableAt = null, sedeAvailableAt = Instant.parse("2025-12-22T19:00:00Z"))
        val deadline = Instant.parse("2026-01-01T23:00:00Z")
        assertTrue(DehuTimeline.evaluate(newYear, deadline) is DehuState.PresumedRejection)
    }

    @Test
    fun unknownOrContradictoryInputsNeverInventADeadline() {
        val now = Instant.parse("2026-12-10T10:00:00Z")
        val valid = DehuNotice(DehuRoute.MANDATORY, now, DehuClock.MADRID)
        val cases = listOf(
            valid.copy(route = DehuRoute.UNKNOWN) to DehuIssue.UNKNOWN_ROUTE,
            valid.copy(dehuAvailableAt = null) to DehuIssue.UNKNOWN_AVAILABILITY,
            valid.copy(issuerClock = null) to DehuIssue.UNKNOWN_CLOCK,
            valid.copy(dehuAvailableAt = now.plusNanos(1)) to DehuIssue.FUTURE_TIMESTAMP,
            valid.copy(unresolvedIncident = true) to DehuIssue.CHECK_EXTENSION,
            valid.copy(issuerLastDay = LocalDate.of(2026, 12, 19)) to DehuIssue.CONFLICTING_DATE,
            valid.copy(issuerLastDay = LocalDate.MAX) to DehuIssue.OUT_OF_RANGE,
            valid.copy(dehuAvailableAt = Instant.MIN) to DehuIssue.OUT_OF_RANGE,
        )

        for ((notice, issue) in cases) {
            assertEquals(DehuState.Review(issue), DehuTimeline.evaluate(notice, now))
        }
    }

    @Test
    fun nonElectronicCopiesAndCommunicationsNeverAcquireAPresumedRejection() {
        val start = Instant.parse("2025-06-01T12:00:00Z")
        for (route in listOf(DehuRoute.COMMUNICATION, DehuRoute.NOT_CHOSEN, DehuRoute.POSTAL_COPY)) {
            val notice = DehuNotice(route, start, DehuClock.CANARY)
            assertEquals(DehuState.NoAutomaticDeadline, DehuTimeline.evaluate(notice, start))
            assertEquals(DehuState.NoAutomaticDeadline, DehuTimeline.evaluate(notice, Instant.MAX))
        }
    }

    @Test
    fun seededWindowsAlwaysContainTenCompleteDatesAndAUniqueMonotoneBoundary() {
        val random = Random(39004302L)
        val base = Instant.parse("2016-10-02T00:00:00Z")
        repeat(2048) { index ->
            val start = base.plusSeconds(random.nextInt(900_000_000).toLong())
            val clock = DehuClock.entries[index % 2]
            val route = if (random.nextBoolean()) DehuRoute.MANDATORY else DehuRoute.EXPRESSLY_CHOSEN
            val notice = DehuNotice(route, start, clock, sedeAvailableAt = start.plusSeconds(172800))
            val initial = DehuTimeline.evaluate(notice, start) as DehuState.Available
            val end = initial.window.expiresAt
            val issuerEnd = end.atZone(clock.zone)

            assertEquals(0L, issuerEnd.toLocalTime().toNanoOfDay())
            val days = ChronoUnit.DAYS.between(start.atZone(clock.zone).toLocalDate(), issuerEnd.toLocalDate())
            assertEquals(11L, days)
            assertEquals(initial, DehuTimeline.evaluate(notice, end.minusNanos(1)))
            val expired = DehuState.PresumedRejection(initial.window)
            assertEquals(expired, DehuTimeline.evaluate(notice, end))
            assertEquals(expired, DehuTimeline.evaluate(notice, end.plusSeconds(random.nextInt(1_000_000).toLong())))
        }
    }
}
