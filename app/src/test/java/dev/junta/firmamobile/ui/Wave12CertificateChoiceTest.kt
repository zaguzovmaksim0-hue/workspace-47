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
        assertEquals(60_000L, refresh(emptyList(), start))
    }

    @Test
    fun oneForegroundClockTracksEveryBoundaryIncludingAnExpiryTiedWithAStart() {
        val expired = choice(1, start.minusSeconds(10), start.minusSeconds(5))
        val current = choice(9, start, start.plusSeconds(12))
        val upcoming = choice(3, start.plusSeconds(12), start.plusSeconds(16))
        val entries = listOf(expired, current, upcoming)
        assertEquals(12_000L, refresh(entries, start))
        assertEquals(1L, refresh(entries, start.plusSeconds(12)))
        assertEquals(4_000L, refresh(entries, start.plusSeconds(12).plusNanos(1)))
        assertEquals(1L, refresh(entries, start.plusSeconds(16)))
        assertEquals(43_000L, refresh(entries, start.plusSeconds(17)))
        val short = choice(5, start.plusNanos(1), start.plusNanos(1))
        assertEquals(1L, refresh(listOf(short), start))
        assertEquals(1L, refresh(listOf(short), start.plusNanos(1)))
    }

    @Test
    fun supportedLocaleFallbackMatchesHomeEvenWhenPrimaryIsUnsupported() {
        val unsupported = Locale.forLanguageTag("ru-RU")
        val entry = choice(2, start, end)
        val spanish = Locale.forLanguageTag("es-ES")
        assertEquals(spanish, effectiveHomeLocale(emptyList()))
        assertEquals(spanish, effectiveHomeLocale(listOf(unsupported)))
        for (tag in listOf("es-ES", "en-GB", "ca-ES", "eu-ES", "gl-ES")) {
            val supported = Locale.forLanguageTag(tag)
            val actual = effectiveHomeLocale(listOf(unsupported, supported, spanish))
            assertEquals(supported, actual)
            val row = Wave12CertificateChoicePresentation(actual, madrid).rows(listOf(entry), start).single()
            val expected = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(supported)
            assertEquals(expected.format(start.atZone(madrid).toLocalDate()), row.from)
        }
    }

    @Test
    fun midnightAndBothDstTransitionsUseInstantBoundaries() {
        val cases = listOf(
            Instant.parse("2026-03-28T22:59:59.900Z"), // local midnight, before spring change
            Instant.parse("2026-03-29T00:59:59.900Z"), // spring gap
            Instant.parse("2026-10-25T00:59:59.900Z"), // autumn overlap
        )
        for (now in cases) {
            val active = choice(1, now.minusSeconds(100), now.plusSeconds(100))
            val upcoming = choice(2, now.plusMillis(50), now.plusMillis(150))
            assertEquals(100L, refresh(listOf(active), now))
            assertEquals(50L, refresh(listOf(active, upcoming), now))
            assertEquals(1L, refresh(listOf(active, upcoming), now.plusMillis(99)))
            assertEquals(51L, refresh(listOf(active, upcoming), now.plusMillis(100)))
            assertEquals(1L, refresh(listOf(active, upcoming), now.plusMillis(150)))
        }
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
        val anchors = listOf(
            start,
            Instant.parse("2026-03-28T23:00:00Z"),
            Instant.parse("2026-03-29T01:00:00Z"),
            Instant.parse("2026-10-25T01:00:00Z"),
        )
        val supported = listOf("es-ES", "en-GB", "ca-ES", "eu-ES", "gl-ES").map(Locale::forLanguageTag)
        val unsupported = listOf("ru-RU", "ja-JP", "de-DE").map(Locale::forLanguageTag)
        repeat(300) {
            val now = anchors.random(random).plusSeconds(random.nextLong(-120, 120))
            val chosenLocale = supported.random(random)
            val locale = effectiveHomeLocale(listOf(unsupported.random(random), chosenLocale, supported.random(random)))
            assertEquals(chosenLocale, locale)
            val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(chosenLocale).withZone(madrid)
            val entries = (1..random.nextInt(0, 12)).shuffled(random).map { number ->
                val first = now.plusSeconds(random.nextLong(-60, 60))
                choice(number, first, first.plusSeconds(random.nextLong(0, 120)))
            }
            val rows = Wave12CertificateChoicePresentation(locale, madrid).rows(entries, now)
            val minuteMillis = 60_000L - Math.floorMod(now.toEpochMilli(), 60_000L)
            val expectedRefresh = if (entries.isEmpty()) 60_000L else entries.fold(minuteMillis) { delay, entry ->
                val summary = entry.summary
                val startDelay = if (summary.validFrom > now) summary.validFrom.toEpochMilli() - now.toEpochMilli()
                    else Long.MAX_VALUE
                val expiryDelay = if (summary.validUntil >= now) summary.validUntil.toEpochMilli() - now.toEpochMilli() + 1
                    else Long.MAX_VALUE
                minOf(delay, startDelay, expiryDelay)
            }
            assertEquals(expectedRefresh, refresh(entries, now))
            assertEquals(entries.size, rows.size)
            entries.zip(rows).forEach { (entry, row) ->
                val summary = entry.summary
                val expected = when {
                    now < summary.validFrom -> CertificateValidityStatus.NOT_YET_VALID
                    now > summary.validUntil -> CertificateValidityStatus.EXPIRED
                    else -> CertificateValidityStatus.VALID
                }
                assertEquals(expected, row.status)
                assertEquals(date.format(summary.validFrom), row.from)
                assertEquals(date.format(summary.validUntil), row.until)
                assertSame(entry, row.choice)
            }
        }
    }

    private fun refresh(entries: List<CertificateEntryChoice>, now: Instant): Long =
        Wave12CertificateChoicePresentation.nextRefreshMillis(entries, CertificateClockSnapshot(now, madrid))

    private fun choice(number: Int, from: Instant, until: Instant) = CertificateEntryChoice(
        number, CertificateSummary("Mar Pérez", "Emisor $number", from, until), "fingerprint-$number",
    )
}
