package dev.junta.firmamobile.aeatmodelos

import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class QuarterlyEstimateTest {
    private val vat = vatExample("1")
    private val income = incomeExample(1, "200")

    @Test fun unknownAndExceptionalRegimesOrTerritoriesNeverProduceZeroTaxEstimates() {
        for (place in Jurisdiction.entries.filterNot { it == Jurisdiction.COMMON_MAINLAND_OR_BALEARICS }) {
            val rejected = Calculation.Rejected(Problem.JURISDICTION)
            assertEquals(rejected, Modelo303.estimate(vat.copy(jurisdiction = place)))
            assertEquals(rejected, Modelo130.estimate(income.copy(jurisdiction = place)))
        }
        val scope = Calculation.Rejected(Problem.UNSUPPORTED_SCOPE)
        VatScope.entries.filterNot { it == VatScope.ORDINARY_DOMESTIC_NO_REFUND }.forEach {
            assertEquals(scope, Modelo303.estimate(vat.copy(scope = it)))
        }
        IncomeScope.entries.filterNot { it == IncomeScope.SINGLE_SECTION_I_STANDARD }.forEach {
            assertEquals(scope, Modelo130.estimate(income.copy(scope = it)))
        }
        assertEquals(scope, Modelo130.estimate(income.copy(activity = Activity.Unknown)))
    }

    @Test fun noFallbackFromUnknownPeriodsOrOtherYearsEvenWhenFilingYearDiffers() {
        for (quarter in listOf(Quarter(2025, 1), Quarter(2027, 1), period(0), period(5), period(Int.MAX_VALUE))) {
            val invalid = Calculation.Rejected(Problem.PERIOD)
            assertEquals(invalid, Modelo303.estimate(vat.copy(period = quarter)))
            assertEquals(invalid, Modelo130.estimate(income.copy(period = quarter)))
        }
    }

    @Test fun rejectsInvalidMoneyBeforeRoundingAndFailsClosedWhenTotalsCannotFit() {
        val rejected = Calculation.Rejected(Problem.INVALID_AMOUNT)
        val entry = vat.sales.single()
        for (invalid in listOf(
            BigDecimal("-0.01"), BigDecimal("0.001"), BigDecimal("100000000000000.00"),
            BigDecimal(BigInteger.ONE, Int.MAX_VALUE), BigDecimal(BigInteger.ONE, Int.MIN_VALUE),
        )) {
            assertEquals(rejected, Modelo303.estimate(vat.copy(sales = listOf(entry.copy(base = invalid)))))
            assertEquals(rejected, Modelo303.estimate(vat.copy(purchases = listOf(entry.copy(quota = invalid)))))
            assertEquals(rejected, Modelo130.estimate(income.copy(ytd = income.ytd.copy(costs = invalid))))
            assertEquals(rejected, Modelo130.estimate(income.copy(ytd = income.ytd.copy(income = invalid))))
        }
        val large = VatEntry(eur("50000000000000"), 10, eur("5000000000000"))
        assertEquals(rejected, Modelo303.estimate(vat.copy(sales = listOf(large, large))))
        assertEquals(rejected, Modelo130.estimate(income.copy(ytd = income.ytd.copy(withholdings = eur("201")))))
    }

    @Test fun noOfficialTextAndNoMutableOrAccidentallyLoggedDraft() {
        assertEquals("1.01", Model.IVA_303.designVersion)
        assertEquals("1.2", Model.IRPF_130.designVersion)
        for (calculation in listOf(Modelo303.estimate(vat), Modelo130.estimate(income))) {
            val result = calculation as Calculation.Estimate
            assertEquals(ExportStatus.UNSUPPORTED, result.model.officialTextExport)
            assertFalse(result.toString().contains(result.boxes.getValue("01").toPlainString()))
            assertThrows(UnsupportedOperationException::class.java) {
                (result.boxes as MutableMap<String, BigDecimal>).clear()
            }
        }
    }
}

internal fun eur(value: String): BigDecimal = BigDecimal(value).setScale(2)

internal fun period(quarter: Int) = Quarter(2026, quarter)
