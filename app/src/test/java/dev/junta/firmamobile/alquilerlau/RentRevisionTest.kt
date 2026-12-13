package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RentRevisionTest {
    private val anniversary = day("2025-01-01")
    private val values = PublishedRates(anniversary, ipc = BigDecimal("3.2"), irav = BigDecimal("2.05"))
    private val revision = Revision(anniversary, BigDecimal("1000"), RentPact.Ipc, values)

    @Test fun ipcIsNotAutomaticallyTheRentIncreaseAndIravIsACeiling() {
        val old = home("2023-01-01").reviewRent(revision) as RentResult.Estimate
        assertEquals(RentIndex.IPC, old.limitIndex)
        assertEquals(BigDecimal("1032.00"), old.nextRent)
        val newer = home().reviewRent(revision) as RentResult.Estimate
        assertEquals(RentIndex.IRAV, newer.limitIndex)
        assertEquals(BigDecimal("1020.50"), newer.nextRent)
        assertNull(newer.payableFrom)
        val fixed = revision.copy(pact = RentPact.Fixed(BigDecimal("1.5")), writtenNotice = day("2025-02-04"))
        val low = home().reviewRent(fixed) as RentResult.Estimate
        assertEquals(BigDecimal("1015.00"), low.nextRent)
        assertEquals(YearMonth.of(2025, 3), low.payableFrom)
    }

    @Test fun noExpressPactOrUnspecifiedMethodNeverInventsAnIncrease() {
        val plain = revision.copy(pact = RentPact.None, rates = null)
        assertEquals(RentResult.NoPact, home().reviewRent(plain))
        val unclear = revision.copy(pact = RentPact.Unspecified)
        assertEquals(RentResult.NeedIndex(RentIndex.IGC), home().reviewRent(unclear))
        val published = unclear.copy(rates = values.copy(igc = BigDecimal("0.5")))
        assertEquals(BigDecimal("1005.00"), (home().reviewRent(published) as RentResult.Estimate).nextRent)
    }

    @Test fun requiresBothMatchingPeriodAndEvidenceForEachAppliedIndex() {
        assertEquals(RentResult.NeedIndex(RentIndex.IRAV), home().reviewRent(revision.copy(rates = null)))
        val missing = revision.copy(rates = values.copy(ipc = null))
        assertEquals(RentResult.NeedIndex(RentIndex.IPC), home().reviewRent(missing))
        val stale = revision.copy(rates = values.copy(asOf = day("2024-12-31")))
        assertEquals(RentResult.Review(ReviewReason.WRONG_PUBLICATION_DATE), home().reviewRent(stale))
        val excluded = home().copy(use = Use.NON_RESIDENTIAL)
        assertEquals(RentResult.Review(ReviewReason.NOT_COVERED), excluded.reviewRent(revision))
    }

    @Test fun notAnAnniversaryOrPaidUpTermCannotTriggerAnUpdate() {
        val bad = RentResult.Review(ReviewReason.NOT_AN_ACTIVE_ANNIVERSARY)
        assertEquals(bad, home().reviewRent(revision.copy(anniversary = day("2025-01-02"))))
        assertEquals(bad, home().reviewRent(revision.copy(anniversary = day("2024-01-01"))))
        assertEquals(bad, home().reviewRent(revision.copy(anniversary = day("2032-01-01"))))
        assertEquals(bad, home().copy(availableOn = day("2024-02-01")).reviewRent(revision))
        val leap = day("2025-02-28")
        val valid = revision.copy(anniversary = leap, rates = values.copy(asOf = leap))
        assertTrue(home("2024-02-29").reviewRent(valid) is RentResult.Estimate)
    }

    @Test fun noUnqualifiedAnswerDuringHistoricalExceptionsOrAmbiguousSigningCutover() {
        val exceptional = RentResult.Review(ReviewReason.HISTORICAL_MEASURE)
        for (date in listOf("2024-04-01", "2026-03-22", "2026-04-29", "2026-10-01")) {
            val on = day(date)
            val lease = home().copy(signedOn = on.minusYears(1))
            assertEquals(exceptional, lease.reviewRent(revision.copy(anniversary = on)))
        }
        val border = day("2025-05-26")
        val check = revision.copy(anniversary = border, rates = values.copy(asOf = border))
        assertEquals(
            RentResult.Review(ReviewReason.SIGNING_CUTOVER),
            home("2023-05-26").reviewRent(check),
        )
    }

    @Test fun beforeAndAfterTheMayBoundaryUseDifferentIndices() {
        for (date in listOf("2023-05-25", "2023-05-27")) {
            val review = day(date).plusYears(2)
            val input = revision.copy(anniversary = review, rates = values.copy(asOf = review))
            val expected = if (date.endsWith("25")) RentIndex.IPC else RentIndex.IRAV
            assertEquals(expected, (home(date).reviewRent(input) as RentResult.Estimate).limitIndex)
        }
    }

    @Test fun octoberReformAlsoCoversOldHousingAndNeedsEvidenceOfPriceReference() {
        val lease = home("2022-10-08")
        val on = day("2026-10-08")
        val rev = revision.copy(anniversary = on, rates = values.copy(asOf = on, irav = BigDecimal("2.9")))
        assertEquals(RentResult.Review(ReviewReason.CHECK_REFERENCE_PRICE), lease.reviewRent(rev))
        val frozen = rev.copy(extraordinary = PriceContext(aboveApplicableLimit = true))
        val result = lease.reviewRent(frozen) as RentResult.Estimate
        assertEquals(RentIndex.IRAV, result.limitIndex)
        assertEquals(BigDecimal("1000.00"), result.nextRent)
        val noDeal = rev.copy(extraordinary = PriceContext(aboveApplicableLimit = false))
        assertEquals(BigDecimal("1020.00"), (lease.reviewRent(noDeal) as RentResult.Estimate).nextRent)
        val withDeal = rev.copy(extraordinary = PriceContext(false, BigDecimal("2.7")))
        assertEquals(BigDecimal("1027.00"), (lease.reviewRent(withDeal) as RentResult.Estimate).nextRent)
        val tooMuch = rev.copy(extraordinary = PriceContext(false, BigDecimal("4.0")))
        assertEquals(BigDecimal("1029.00"), (lease.reviewRent(tooMuch) as RentResult.Estimate).nextRent)
    }

    @Test fun finalExtraordinaryDayAndNewDefaultMethodUseIravNotAssumedIpc() {
        val lease = home("2026-12-31")
        val on = day("2027-12-31")
        val rev = Revision(on, BigDecimal("500"), RentPact.Unspecified, PublishedRates(on, irav = BigDecimal("2.4")))
        val evidenced = rev.copy(extraordinary = PriceContext(aboveApplicableLimit = false))
        assertEquals(BigDecimal("510.00"), (lease.reviewRent(evidenced) as RentResult.Estimate).nextRent)
        val later = day("2028-12-31")
        val ordinary = rev.copy(anniversary = later, rates = PublishedRates(later, irav = BigDecimal("2.4")))
        val forecast = lease.reviewRent(ordinary) as RentResult.Estimate
        assertEquals(BigDecimal("512.00"), forecast.nextRent)
        assertTrue(forecast.projection)
    }

    @Test fun negativeClauseAndCentRoundingDoNotInventAnIncreaseOrRoundPercentEarly() {
        val reduction = revision.copy(pact = RentPact.Fixed(BigDecimal("-1.501")))
        assertEquals(BigDecimal("984.99"), (home().reviewRent(reduction) as RentResult.Estimate).nextRent)
        val half = revision.copy(currentRent = BigDecimal("10.00"), pact = RentPact.Fixed(BigDecimal("0.05")))
        assertEquals(BigDecimal("10.01"), (home().reviewRent(half) as RentResult.Estimate).nextRent)
    }

    @Test fun malformedPricesAndNoticesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { RentPact.Fixed(BigDecimal("1E-999999")) }
        assertThrows(IllegalArgumentException::class.java) { values.copy(irav = BigDecimal("-100")) }
        assertThrows(IllegalArgumentException::class.java) { revision.copy(writtenNotice = day("2024-12-01")) }
        assertThrows(IllegalArgumentException::class.java) { revision.copy(currentRent = BigDecimal.ZERO) }
    }

    @Test fun seededCapsNeverApplyMoreThanTheAgreedOrVerifiedPercentage() {
        val random = Random(5618)
        repeat(300) {
            val ipc = random.nextLong(0, 1001)
            val irav = random.nextLong(0, ipc + 1)
            val fixed = random.nextLong(0, 1001)
            val rates = values.copy(ipc = BigDecimal.valueOf(ipc, 2), irav = BigDecimal.valueOf(irav, 2))
            val request = revision.copy(rates = rates, pact = RentPact.Fixed(BigDecimal.valueOf(fixed, 2)))
            val result = home().reviewRent(request) as RentResult.Estimate
            assertEquals(BigDecimal.valueOf(100_000L + 10L * minOf(irav, fixed), 2), result.nextRent)
        }
    }

    @Test fun noPayableDateFromAnOldIndexOrAfterTheProjectedEnd() {
        val stale = revision.copy(writtenNotice = day("2026-01-01"))
        val manual = RentResult.Review(ReviewReason.NOTICE_OUTSIDE_PERIOD)
        assertEquals(manual, home().reviewRent(stale))
        val last = day("2031-01-01")
        val expired = revision.copy(anniversary = last, writtenNotice = day("2031-12-26"))
        assertEquals(manual, home().reviewRent(expired))
    }
}
