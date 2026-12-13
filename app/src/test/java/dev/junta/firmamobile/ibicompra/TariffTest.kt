package dev.junta.firmamobile.ibicompra

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class TariffTest {
    @Test
    fun stepsAreMarginalInAragonCastillaYLeonAndExtremadura() {
        fun verify(region: Territory, rows: Map<String, String>) {
            rows.forEach { (price, expected) ->
                val charge = purchase(region, price).estimate().ready().purchaseDuty
                assertEquals("$region $price", expected.bd().setScale(2), charge.net)
                assertEquals(Method.MARGINAL, charge.method)
            }
        }
        verify(
            Territory.ARAGON,
            mapOf("400000" to "32000", "450000" to "36250", "500000" to "40750", "800000" to "69500"),
        )
        verify(Territory.CASTILLA_Y_LEON, mapOf("250000" to "20000", "250100" to "20010"))
        verify(Territory.EXTREMADURA, mapOf("360000" to "28800", "600000" to "52800", "700000" to "63800"))
    }

    @Test
    fun wholeValueRatesDoNotProduceAnExcessiveTaxJump() {
        fun verify(price: String, amount: String) {
            val duty = purchase(Territory.ASTURIAS, price).estimate().ready().purchaseDuty
            assertEquals(Method.WHOLE_VALUE, duty.method)
            assertEquals(amount.bd(), duty.net)
        }
        verify("300000", "24000.00")
        verify("300000.01", "24000.01")
        verify("350000", "31500.00")
        verify("500000", "45000.00")
        verify("500001", "45001.00")
        verify("600000", "60000.00")
    }

    @Test
    fun valencianRatesChangeOnJuneFirstButLuxuryBracketAlreadyApplies() {
        val june = purchase(Territory.VALENCIA, "1000000").copy(on = LocalDate.of(2026, 6, 1))
        val may = june.copy(on = june.on.minusDays(1))
        assertEquals("100000.00".bd(), may.estimate().ready().totalTax)
        assertEquals("90000.00".bd(), june.estimate().ready().totalTax)
        assertEquals("15000.00".bd(), may.copy(sale = Sale.FIRST_DELIVERY).estimate().ready().deedDuty?.net)
        assertEquals("14000.00".bd(), june.copy(sale = Sale.FIRST_DELIVERY).estimate().ready().deedDuty?.net)
        val over = june.copy(price = "1000001".bd()).estimate().ready().purchaseDuty
        assertEquals("110000.11".bd(), over.gross)
        assertEquals("90001.00".bd(), over.net)
        for (deal in listOf(may, june)) {
            assertEquals("121000.00".bd(), deal.copy(price = "1100000".bd()).estimate().ready().totalTax)
        }
    }

    @Test
    fun catalanAtcWorkedExampleAndTopBracket() {
        val example = purchase(Territory.CATALUNA, "700000").estimate().ready().purchaseDuty
        // ATC example: two buyers each pay €35,500.50 at the mean rate for the whole property.
        assertEquals("10.143".bd(), example.ratePercent)
        assertEquals("71001.00".bd(), example.net)
        assertEquals("165000.00".bd(), purchase(Territory.CATALUNA, "1500000").estimate().ready().totalTax)
        assertEquals("230000.00".bd(), purchase(Territory.CATALUNA, "2000000").estimate().ready().totalTax)
    }

    @Test
    fun balearicMeanRoundsThirdDecimalFiveDownAndSixUp() {
        val five = purchase(Territory.BALEARES, "419000").estimate().ready().purchaseDuty
        assertEquals("8.04".bd(), five.ratePercent)
        assertEquals("33687.60".bd(), five.net)
        val six = purchase(Territory.BALEARES, "411000").estimate().ready().purchaseDuty
        assertEquals("8.03".bd(), six.ratePercent)
        assertEquals("33003.30".bd(), six.net)
        assertEquals("210000.00".bd(), purchase(Territory.BALEARES, "2000000").estimate().ready().totalTax)
        assertEquals("339900.00".bd(), purchase(Territory.BALEARES, "3000000").estimate().ready().totalTax)
    }

    @Test
    fun variableStampRatesApplyToTheDeedAndNotTheDevelopersTax() {
        fun stamp(region: Territory, value: String) =
            requireNotNull(purchase(region, value, Sale.FIRST_DELIVERY).estimate().ready().deedDuty)
        assertEquals("480.00".bd(), stamp(Territory.MADRID, "120000").net)
        assertEquals("750.00".bd(), stamp(Territory.MADRID, "150000").net)
        assertEquals("900.00".bd(), stamp(Territory.MADRID, "180000").net)
        assertEquals("1500.00".bd(), stamp(Territory.MADRID, "200000").net)
        assertEquals("14850.00".bd(), stamp(Territory.BALEARES, "990000").net)
        assertEquals("20000.00".bd(), stamp(Territory.BALEARES, "1000000").gross)
        assertEquals("22000.00".bd(), stamp(Territory.BALEARES, "1100000").net)
    }
}
