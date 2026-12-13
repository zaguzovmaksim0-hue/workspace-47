package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun day(iso: String): LocalDate = LocalDate.parse(iso)

internal fun home(
    signed: String = "2024-01-01",
    months: Int? = 12,
    landlord: Landlord = Landlord.PERSON,
): Lease = Lease(day(signed), Use.PRIMARY_HOME, landlord, BigDecimal("900"), months)

class LeaseAuditTest {
    private val quote = EntryCharges(BigDecimal("900"), BigDecimal("1800"), BigDecimal.ZERO)

    @Test fun separatesDepositAdditionalSecurityAndAgencyWithoutCountingFirstRent() {
        val result = home().audit(quote)
        assertEquals(BigDecimal("900.00"), result.requiredDeposit)
        assertEquals(BigDecimal("1800.00"), result.guaranteeLimit)
        assertEquals(BigDecimal("2700.00"), result.securityLimit)
        assertEquals(BigDecimal("0.00"), result.agencyLimit)
        assertTrue(result.flags.isEmpty())
        val excess = home().audit(EntryCharges(BigDecimal("901"), BigDecimal("1800.01"), BigDecimal("0.01")))
        assertEquals(
            setOf(Flag.DEPOSIT_HIGH, Flag.GUARANTEE_HIGH, Flag.TOTAL_SECURITY_HIGH, Flag.AGENCY_FEE),
            excess.flags,
        )
        assertEquals(BigDecimal("2701.02"), excess.quotedTotal)
        assertEquals(setOf(Flag.DEPOSIT_LOW), home().audit(quote.copy(deposit = BigDecimal.ZERO)).flags)
    }

    @Test fun lowerDepositDoesNotHideAnExcessiveGuarantee() {
        val result = home().audit(quote.copy(deposit = BigDecimal("700"), guarantee = BigDecimal("2000")))
        assertEquals(setOf(Flag.DEPOSIT_LOW, Flag.GUARANTEE_HIGH), result.flags)
    }

    @Test fun fiveOrSevenYearsIncludeEqualityButNotOneMoreMonth() {
        for ((party, months) in mapOf(Landlord.PERSON to 60, Landlord.COMPANY to 84)) {
            assertEquals(BigDecimal("1800.00"), home(months = months, landlord = party).audit(quote).guaranteeLimit)
            val longer = home(months = months + 1, landlord = party).audit(quote)
            assertNull(longer.guaranteeLimit)
            assertNull(longer.securityLimit)
            assertEquals(BigDecimal("0.00"), longer.agencyLimit)
        }
    }

    @Test fun signingDateNotKeyHandoverSelectsTheFeeRule() {
        val paidFee = quote.copy(agency = BigDecimal("500"))
        val old = home("2023-05-25").copy(availableOn = day("2023-06-03"))
        assertNull(old.audit(paidFee).agencyLimit)
        assertEquals(setOf(Flag.AGENCY_FEE), old.copy(landlord = Landlord.COMPANY).audit(paidFee).flags)
        assertEquals(setOf(Flag.AGENCY_FEE), home("2023-05-26").audit(paidFee).flags)
    }

    @Test fun formerSeasonalUseAndBusinessHaveTwoMonthsWithoutHomeProtections() {
        val seasonal = home("2026-10-07", 9).copy(use = Use.TEMPORARY_HOME)
        val shop = home("2026-12-01").copy(use = Use.NON_RESIDENTIAL)
        for (lease in listOf(seasonal, shop)) {
            val report = lease.audit(quote)
            assertEquals(Regime.OTHER_USE, report.regime)
            assertEquals(BigDecimal("1800.00"), report.requiredDeposit)
            assertNull(report.guaranteeLimit)
            assertNull(report.agencyLimit)
            assertNull(lease.renewals())
        }
    }

    @Test fun documentedTemporaryHomeUsesNewDepositAndGuaranteeRulesNotFiveYears() {
        val lease = home("2026-10-08", 10).copy(use = Use.TEMPORARY_HOME)
        val report = lease.audit(quote)
        assertEquals(Regime.TEMPORARY, report.regime)
        assertEquals(BigDecimal("900.00"), report.requiredDeposit)
        assertEquals(BigDecimal("900.00"), report.guaranteeLimit)
        assertEquals(BigDecimal("0.00"), report.agencyLimit)
        assertEquals(setOf(Flag.GUARANTEE_HIGH, Flag.TOTAL_SECURITY_HIGH), report.flags)
        assertNull(lease.renewals())
        for (duration in listOf(1, 13, null)) {
            assertEquals(Regime.REVIEW, lease.copy(termMonths = duration).regime)
        }
    }

    @Test fun unverifiedExcludedAndTransitionalCasesNeverProduceFalsePasses() {
        val cases = listOf(
            home("2019-03-05"), home("2026-10-01"), home().copy(use = Use.OUTSIDE_OR_UNCLEAR),
        )
        for (lease in cases) {
            val assessment = lease.audit(quote)
            assertEquals(setOf(Flag.MANUAL_REVIEW), assessment.flags)
            assertNull(assessment.requiredDeposit)
            assertNull(lease.renewals())
        }
        assertEquals(Regime.HOME_2019, home("2019-03-06").regime)
        assertEquals(Regime.HOME_2023, home("2026-10-02").regime)
        assertEquals(Regime.HOME_2026, home("2026-10-08").regime)
    }

    @Test fun boundedDateTermAndMoneyFailBeforeDangerousScaleExpansion() {
        for (bad in listOf("0", "-1", "1.001", "1E+10000000", "1E-99999999", "99999999999999999999999")) {
            assertThrows(IllegalArgumentException::class.java) { home().copy(monthlyRent = BigDecimal(bad)) }
        }
        assertThrows(IllegalArgumentException::class.java) { quote.copy(agency = BigDecimal("-0.01")) }
        assertThrows(IllegalArgumentException::class.java) { home(months = Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { home(months = 0) }
        assertThrows(IllegalArgumentException::class.java) { home().copy(signedOn = LocalDate.MAX) }
        assertThrows(IllegalArgumentException::class.java) { home().copy(availableOn = LocalDate.MAX) }
    }

    @Test fun seededCentsAndThresholdsPreserveIndependentOverchargeChecks() {
        val random = Random(5601)
        repeat(450) {
            val party = if (random.nextBoolean()) Landlord.COMPANY else Landlord.PERSON
            val months = random.nextInt(1, 110)
            val cents = random.nextLong(100, 4_000_000)
            val delta = random.nextLong(-20, 21)
            val rent = BigDecimal.valueOf(cents, 2)
            val bundle = EntryCharges(rent, BigDecimal.valueOf(2 * cents + delta, 2), BigDecimal.ZERO)
            val audit = home(months = months, landlord = party).copy(monthlyRent = rent).audit(bundle)
            val capped = months <= if (party == Landlord.PERSON) 60 else 84
            assertEquals(if (capped) BigDecimal.valueOf(3 * cents, 2) else null, audit.securityLimit)
            assertEquals(capped && delta > 0, Flag.GUARANTEE_HIGH in audit.flags)
            assertEquals(capped && delta > 0, Flag.TOTAL_SECURITY_HIGH in audit.flags)
            assertEquals(BigDecimal.valueOf(3 * cents + delta, 2), audit.quotedTotal)
        }
    }
}
