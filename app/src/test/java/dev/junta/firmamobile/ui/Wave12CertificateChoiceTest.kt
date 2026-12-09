package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class Wave12CertificateChoiceTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val start = Instant.parse("2026-12-08T23:05:00Z")
    private val end = start.plusSeconds(60)
    private val presentation = Wave12CertificateChoicePresentation(Locale.forLanguageTag("es-ES"), madrid)

    @Test
    fun bothEndpointsAreInclusiveEvenForAZeroLengthInterval() {
        val expected = listOf(
            start.minusNanos(1) to CertificateValidityStatus.NOT_YET_VALID,
            start to CertificateValidityStatus.VALID,
            end to CertificateValidityStatus.VALID,
            end.plusNanos(1) to CertificateValidityStatus.EXPIRED,
        )
        for ((now, status) in expected) {
            assertEquals(status, presentation.rows(listOf(choice(7, start, end)), now).single().status)
        }
        assertEquals(CertificateValidityStatus.VALID, presentation.rows(listOf(choice(7, end, end)), end).single().status)
    }

    @Test
    fun duplicateHoldersKeepTheirOriginalNumbersIssuersOrderAndCallbackTargets() {
        val entries = listOf(choice(8, start, end), choice(2, start, end), choice(5, start, end))
        val rows = presentation.rows(entries, start)
        assertEquals(listOf(8, 2, 5), rows.map { it.choice.number })
        rows.forEachIndexed { index, row -> assertSame(entries[index], row.choice) }
        assertEquals(3, rows.map { it.choice.summary.issuerName }.distinct().size)
        assertEquals(1, rows.map { it.choice.summary.ownerName }.distinct().size)
        assertEquals(emptyList<Any>(), presentation.rows(emptyList(), start))
        assertNull(Wave12CertificateChoicePresentation.clockReference(emptyList(), start))
    }

    @Test
    fun oneForegroundClockTracksTheEarliestRemainingTransitionAcrossEntries() {
        val expired = choice(1, start.minusSeconds(10), start.minusSeconds(5))
        val current = choice(9, start, end)
        val upcoming = choice(3, start.plusSeconds(12), end.plusSeconds(4))
        val entries = listOf(expired, current, upcoming)
        assertSame(upcoming.summary, Wave12CertificateChoicePresentation.clockReference(entries, start))
        assertSame(current.summary, Wave12CertificateChoicePresentation.clockReference(entries, end))
        assertSame(upcoming.summary, Wave12CertificateChoicePresentation.clockReference(entries, end.plusNanos(1)))
        assertNull(Wave12CertificateChoicePresentation.clockReference(entries, end.plusSeconds(5)))
    }

    @Test
    fun usesTheScreenLocaleAndZoneForBothDatesNotTheDeviceDefault() {
        val zones = listOf(madrid, ZoneId.of("Atlantic/Canary"))
        val entry = choice(2, start, start.plusSeconds(86400))
        for (tag in listOf("es-ES", "ca-ES", "eu-ES", "gl-ES", "en-GB")) {
            val locale = Locale.forLanguageTag(tag)
            val localDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            for (zone in zones) {
                val row = Wave12CertificateChoicePresentation(locale, zone).rows(listOf(entry), start).single()
                assertEquals(localDate.format(entry.summary.validFrom.atZone(zone).toLocalDate()), row.from)
                assertEquals(localDate.format(entry.summary.validUntil.atZone(zone).toLocalDate()), row.until)
            }
        }
    }

    @Test
    fun seededChoicesKeepEveryEntryAndOnlyDescribeItsValidity() {
        val random = Random(0x12CE)
        repeat(300) {
            val now = start.plusSeconds(random.nextLong(-5000, 5000))
            val entries = (1..random.nextInt(0, 12)).shuffled(random).map { number ->
                val first = now.plusSeconds(random.nextLong(-60, 60))
                choice(number, first, first.plusSeconds(random.nextLong(0, 120)))
            }
            val rows = presentation.rows(entries, now)
            assertEquals(entries.size, rows.size)
            entries.zip(rows).forEach { (entry, row) ->
                val summary = entry.summary
                val expected = when {
                    now < summary.validFrom -> CertificateValidityStatus.NOT_YET_VALID
                    now > summary.validUntil -> CertificateValidityStatus.EXPIRED
                    else -> CertificateValidityStatus.VALID
                }
                assertEquals(expected, row.status)
                assertSame(entry, row.choice)
            }
        }
    }

    private fun choice(number: Int, from: Instant, until: Instant) = CertificateEntryChoice(
        number, CertificateSummary("Mar Pérez", "Emisor $number", from, until), "fingerprint-$number",
    )
}
