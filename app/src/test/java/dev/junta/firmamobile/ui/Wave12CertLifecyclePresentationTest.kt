package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Wave12CertLifecyclePresentationTest {
    private val madrid = ZoneId.of("Europe/Madrid")

    @Test
    fun calendarBoundariesKeepDistantRenewalsQuietAndExpiredSeparateFromToday() {
        val now = LocalDate.of(2026, 3, 28).atTime(23, 55).atZone(madrid)
        val cases = listOf(
            -1L to Wave12CertLifecyclePresentation.Expired,
            0L to Wave12CertLifecyclePresentation.Today,
            1L to Wave12CertLifecyclePresentation.Countdown(1, lastWeek = true),
            7L to Wave12CertLifecyclePresentation.Countdown(7, lastWeek = true),
            8L to Wave12CertLifecyclePresentation.Countdown(8, lastWeek = false),
            30L to Wave12CertLifecyclePresentation.Countdown(30, lastWeek = false),
            31L to null,
            365L to null,
        )
        cases.forEach { (days, expected) -> assertEquals(expected, notice(now, now.plusDays(days).toInstant())) }
        assertEquals(Wave12CertLifecyclePresentation.Expired, notice(now, now.toInstant().minusNanos(1)))
        assertEquals(Wave12CertLifecyclePresentation.Today, notice(now, now.toInstant().plusNanos(1)))
        assertEquals(Wave12CertLifecyclePresentation.Today, notice(now, now.toInstant(), from = now.toInstant()))
        val notYetValid = notice(now, now.plusDays(1).toInstant(), from = now.plusNanos(1).toInstant())
        assertEquals(Wave12CertLifecyclePresentation.StartsLater, notYetValid)
    }

    @Test
    fun midnightChangesTheCountEvenWhenOnlyMinutesPassAcrossSpanishClockChanges() {
        listOf(madrid, ZoneId.of("Atlantic/Canary")).forEach { zone ->
            listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25)).forEach { day ->
                val midnight = day.atStartOfDay(zone)
                val expiry = midnight.plusHours(8).toInstant()
                val yesterday = notice(midnight.minusMinutes(1), expiry)
                assertEquals(Wave12CertLifecyclePresentation.Countdown(1, true), yesterday)
                assertEquals(Wave12CertLifecyclePresentation.Today, notice(midnight, expiry))
            }
        }
    }

    @Test
    fun seededCountdownMatchesLocalCalendarNotDurationAndNeverWarnsEarly() {
        val random = Random(121205)
        val zones = listOf(madrid, ZoneId.of("Atlantic/Canary"), ZoneId.of("UTC"))
        repeat(700) {
            val zone = zones.random(random)
            val day = LocalDate.of(2024, 1, 1).plusDays(random.nextLong(1800))
            val now = day.atStartOfDay(zone).plusMinutes(random.nextLong(1440))
            val end = day.plusDays(random.nextLong(-3, 40)).atStartOfDay(zone).plusMinutes(random.nextLong(1440))
            val days = end.toLocalDate().toEpochDay() - now.toLocalDate().toEpochDay()
            val actual = notice(now, end.toInstant())
            when {
                end.toInstant() < now.toInstant() -> assertEquals(Wave12CertLifecyclePresentation.Expired, actual)
                days == 0L -> assertEquals(Wave12CertLifecyclePresentation.Today, actual)
                days <= 30L -> assertEquals(Wave12CertLifecyclePresentation.Countdown(days.toInt(), days <= 7L), actual)
                else -> assertNull(actual)
            }
        }
    }

    private fun notice(now: ZonedDateTime, until: Instant, from: Instant = now.minusYears(1).toInstant()) =
        CertificateValidityPresentation.evaluate(from, until, now.toInstant(), now.zone).lifecycleNotice()
}
