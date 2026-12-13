package dev.junta.firmamobile.suministros

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ElectricityBillTest {
    private val end = LocalDate.of(2026, 12, 31)
    private val regular = SupplyCharges(eur("18.60"), eur("41.40"), eur("200"), eur("0.81"))
    private val mainland = SupplyArea.PENINSULA_BALEARES

    @Test
    fun normalVatUsesRoundedExciseAndRentButExciseNeverTaxesTheRent() {
        val bill = ElectricityBill2026(end, mainland, eur("4.6"), regular)
        assertEquals(eur("60.00"), bill.supplyBase)
        assertEquals(eur("5.11269632"), bill.ieePercent)
        assertEquals(eur("3.07"), bill.iee)
        assertEquals(TaxKind.IVA, bill.tax.kind)
        assertEquals(eur("13.41"), bill.indirectTax)
        assertEquals(eur("77.29"), bill.total)
        val ownedMeter = ElectricityBill2026(end, mainland, eur("4.6"), regular.copy(meterRent = eur("0")))
        assertEquals(ownedMeter.iee, bill.iee)
    }

    @Test
    fun temporaryRatesFollowTaxPointNotTheDeviceClockOrTheUntriggeredCpiWindows() {
        for (day in 1..365) {
            val date = LocalDate.ofYearDay(2026, day)
            val reduced = day in 81..151
            val atLimit = ElectricityBill2026(date, mainland, eur("10.00"), regular)
            val over = ElectricityBill2026(date, mainland, eur("10.01"), regular)
            assertEquals(date.toString(), eur(if (reduced) "67.22" else "77.29"), atLimit.total)
            assertEquals(date.toString(), eur(if (reduced) "73.94" else "77.29"), over.total)
            assertEquals(date.toString(), eur(if (reduced) "0.5" else "5.11269632"), over.ieePercent)
        }
    }

    @Test
    fun territorySplitsSupplyAndMeterServicesAndKeepsNationwideExcise() {
        val island = ElectricityBill2026(end, SupplyArea.CANARIAS, eur("10.0"), regular)
        val larger = ElectricityBill2026(end, SupplyArea.CANARIAS, eur("10.1"), regular)
        assertEquals(TaxKind.IGIC, island.tax.kind)
        assertEquals(eur("0.06"), island.indirectTax)
        assertEquals(eur("63.94"), island.total)
        assertEquals(eur("65.83"), larger.total)
        for (city in listOf(SupplyArea.CEUTA, SupplyArea.MELILLA)) {
            val bill = ElectricityBill2026(end, city, eur("15"), regular)
            assertEquals(TaxKind.IPSI, bill.tax.kind)
            assertEquals(eur("0.66"), bill.indirectTax)
            assertEquals(eur("64.54"), bill.total)
            assertEquals(island.iee, bill.iee)
        }
    }

    @Test
    fun discountAppliesToFullPowerButOnlyTheEligibleShareOfConsumption() {
        val capped = BonoSocial(BonoCategory.VULNERABLE, eur("100"))
        val bill = ElectricityBill2026(end, mainland, eur("3.45"), regular, capped)
        assertEquals(eur("16.70"), bill.discount)
        assertEquals(eur("43.30"), bill.supplyBase)
        assertEquals(eur("2.21"), bill.iee)
        assertEquals(eur("56.05"), bill.total)
        val exhausted = ElectricityBill2026(end, mainland, eur("10"), regular, capped.copy(limitKwh = eur("0")))
        assertEquals(eur("7.91"), exhausted.discount)
        val noConsumption = regular.copy(energy = eur("0"), kwh = eur("0"))
        assertEquals(eur("7.91"), ElectricityBill2026(end, mainland, eur("4"), noConsumption, capped).discount)
    }

    @Test
    fun severeDiscountNeverExceedsUsageAndExciseHasADomesticFloorOnTotalConsumption() {
        val severe = BonoSocial(BonoCategory.SEVERE, eur("300"))
        val date = LocalDate.of(2026, 3, 22)
        val bill = ElectricityBill2026(date, mainland, eur("10"), regular, severe)
        assertEquals(eur("34.50"), bill.discount)
        assertEquals(eur("0.20"), bill.iee)
        assertEquals(eur("29.16"), bill.total)
        val ultraLowPrice = SupplyCharges(eur("0"), eur("1"), eur("255"))
        assertEquals(eur("0.26"), ElectricityBill2026(end, mainland, eur("4"), ultraLowPrice).iee)
    }

    @Test
    fun roundOnlyAtLineBoundariesAndGroupIdenticalIndirectTaxRates() {
        val charges = SupplyCharges(eur("0.015"), eur("0.004"), eur("0.01"), eur("0.02"))
        val bill = ElectricityBill2026(end, mainland, eur("1"), charges)
        assertEquals(eur("0.02"), bill.supplyBase)
        assertEquals(eur("0.01"), bill.indirectTax)
        assertEquals(eur("0.05"), bill.total)
    }

    @Test
    fun noGuessesOutsideTheHouseholdSnapshotOrOnUnsafeInputs() {
        val social = BonoSocial(BonoCategory.SEVERE, eur("60"))
        invalid { ElectricityBill2026(end.plusDays(1), mainland, eur("5"), regular) }
        invalid { ElectricityBill2026(end.minusYears(1), mainland, eur("5"), regular) }
        invalid { ElectricityBill2026(end, mainland, eur("0"), regular) }
        invalid { ElectricityBill2026(end, mainland, eur("15.1"), regular) }
        invalid { ElectricityBill2026(end, mainland, eur("10.01"), regular, social) }
        invalid { regular.copy(kwh = eur("0")) }
        invalid { social.copy(limitKwh = eur("-0.01")) }
        listOf("-1", "1E+100000000", "1E-100000000", "9".repeat(60)).forEach {
            invalid { regular.copy(power = eur(it)) }
            invalid { regular.copy(energy = eur(it)) }
            invalid { regular.copy(kwh = eur(it)) }
            invalid { regular.copy(meterRent = eur(it)) }
            invalid { ElectricityBill2026(end, mainland, eur(it), regular) }
        }
    }

    @Test
    fun seededInvoicesReconcileToTheCentAndIgnoreThePresentationScale() {
        val random = Random(6003)
        repeat(500) {
            val area = SupplyArea.entries.random(random)
            val date = end.minusDays(random.nextLong(365))
            val consumption = BigDecimal.valueOf(random.nextLong(1, 100_001), 2)
            val power = BigDecimal.valueOf(random.nextLong(8000), 2)
            val energy = BigDecimal.valueOf(random.nextLong(12000), 2)
            val rent = BigDecimal.valueOf(random.nextLong(300), 2)
            val terms = SupplyCharges(power, energy, consumption, rent)
            val bono = BonoSocial(BonoCategory.entries.random(random), random.nextInt(700).toBigDecimal())
            val bill = ElectricityBill2026(date, area, eur("4.6"), terms, bono)
            val subtotal = power + energy - bill.discount
            assertEquals(subtotal, bill.supplyBase)
            assertEquals(subtotal + rent + bill.iee + bill.indirectTax, bill.total)
            assertTrue(bill.discount.signum() >= 0 && bill.discount <= power + energy)
            assertTrue(bill.iee >= consumption.movePointLeft(3).setScale(2, RoundingMode.HALF_UP))
            assertTrue(listOf(bill.discount, bill.iee, bill.indirectTax, bill.total).all { it.scale() == 2 })
            val expanded = terms.copy(energy = energy.setScale(6), kwh = consumption.setScale(6))
            assertEquals(bill.total, ElectricityBill2026(date, area, eur("4.60"), expanded, bono).total)
        }
    }

    private fun eur(value: String) = BigDecimal(value)

    private fun invalid(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }
}
