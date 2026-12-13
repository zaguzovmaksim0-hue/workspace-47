package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun purchase(
    territory: Territory,
    price: String = "300000",
    sale: Sale = Sale.RESALE,
): HomePurchase {
    val valuation = when (territory) {
        Territory.NAVARRA, Territory.PAIS_VASCO -> Valuation.Foral(price.bd())
        else -> Valuation.Reference(price.bd())
    }
    return HomePurchase(territory, LocalDate.of(2026, 12, 12), sale, price.bd(), valuation)
}

class PurchaseTaxTest {
    @Test
    fun ordinaryWholeHomeGoldenTableIncludesAllSeventeenCommunitiesAndBothCities() {
        // Independent quotas on €300k: ITP, variable AJD on first delivery, VAT/IGIC/IPSI.
        val expected = mapOf(
            Territory.ANDALUCIA to listOf("21000", "3600", "30000"),
            Territory.ARAGON to listOf("24000", "4500", "30000"),
            Territory.ASTURIAS to listOf("24000", "3600", "30000"),
            Territory.BALEARES to listOf("24000", "4500", "30000"),
            Territory.CANARIAS to listOf("19500", "3000", "21000"),
            Territory.CANTABRIA to listOf("27000", "4500", "30000"),
            Territory.CASTILLA_LA_MANCHA to listOf("27000", "4500", "30000"),
            Territory.CASTILLA_Y_LEON to listOf("25000", "4500", "30000"),
            Territory.CATALUNA to listOf("30000", "4500", "30000"),
            Territory.EXTREMADURA to listOf("24000", "4500", "30000"),
            Territory.GALICIA to listOf("24000", "4500", "30000"),
            Territory.LA_RIOJA to listOf("21000", "3000", "30000"),
            Territory.MADRID to listOf("18000", "2250", "30000"),
            Territory.MURCIA to listOf("23250", "4500", "30000"),
            Territory.NAVARRA to listOf("18000", "1500", "30000"),
            Territory.PAIS_VASCO to listOf("12000", "0", "30000"),
            Territory.VALENCIA to listOf("27000", "4200", "30000"),
            Territory.CEUTA to listOf("9000", "750", "1500"),
            Territory.MELILLA to listOf("9000", "750", "12000"),
        )
        assertEquals(Territory.entries.toSet(), expected.keys)
        for ((region, amounts) in expected) {
            val resale = purchase(region).estimate().ready()
            val new = purchase(region, sale = Sale.FIRST_DELIVERY).estimate().ready()
            assertNull(resale.deedDuty)
            assertEquals(Tax.ITP, resale.purchaseDuty.tax)
            val actual = listOf(resale.totalTax, new.deedDuty?.net, new.purchaseDuty.net)
            assertEquals(region.name, amounts.map { it.bd().setScale(2) }, actual)
        }
    }

    @Test
    fun referenceIsAFloorForTransferAndStampNotForThePromotersVat() {
        val used = purchase(Territory.ANDALUCIA).copy(price = "250000".bd(), declaredValue = "270000".bd())
        assertEquals("21000.00".bd(), used.estimate().ready().totalTax)
        val new = used.copy(sale = Sale.FIRST_DELIVERY).estimate().ready()
        assertEquals("25000.00".bd(), new.purchaseDuty.net)
        assertEquals("3600.00".bd(), new.deedDuty?.net)
        assertEquals("278600.00".bd(), new.priceWithTax)
        assertEquals(Source.REFERENCE, new.baseSource)
        val larger = used.copy(declaredValue = "320000".bd()).estimate().ready()
        assertEquals("22400.00".bd(), larger.totalTax)
        assertEquals(Source.DECLARED, larger.baseSource)
        assertEquals(Source.PRICE, used.copy(price = "390000".bd()).estimate().ready().baseSource)
    }

    @Test
    fun absentReferenceIsNotEquivalentToUnknownOrToAForalAssessment() {
        val deal = purchase(Territory.NAVARRA)
        assertEquals(Review.FORAL_VALUE_REQUIRED, deal.copy(valuation = Valuation.Reference("310000".bd())).estimate())
        val other = deal.copy(territory = Territory.MURCIA)
        assertEquals(Review.COMMON_VALUE_REQUIRED, other.estimate())
        assertEquals(Review.COMMON_VALUE_REQUIRED, other.copy(valuation = null).estimate())
        val sale = other.copy(valuation = Valuation.MarketWithoutReference("310000".bd()))
        assertEquals("310000.00".bd(), sale.estimate().ready().purchaseDuty.base)
        assertEquals("24025.00".bd(), sale.estimate().ready().totalTax)
        assertEquals(Review.FORAL_VALUE_REQUIRED, deal.copy(valuation = null).estimate())
    }

    @Test
    fun unsupportedTermsAndDatesRequireReviewRatherThanInventedRates() {
        val sale = purchase(Territory.LA_RIOJA)
        for (year in listOf(2025, 2027)) {
            assertEquals(Review.YEAR_NOT_COVERED, sale.copy(on = sale.on.withYear(year)).estimate())
        }
        assertEquals(Review.CHECK_SALE, sale.copy(sale = Sale.UNVERIFIED).estimate())
        assertEquals(Review.CHECK_RELIEF, sale.copy(terms = Terms.Other).estimate())
        assertEquals(Review.CHECK_RELIEF, sale.copy(terms = Terms.AndalusiaUnder35).estimate())
    }

    @Test
    fun rejectsMalformedMoneyAndScaleBombsBeforeComputing() {
        val sale = purchase(Territory.ARAGON)
        val invalid = listOf("-0.01", "0", "0.001", "1E+1000000", "1E-1000000", "99999999999999999999")
        for (raw in invalid) {
            assertThrows(IllegalArgumentException::class.java) { sale.copy(price = raw.bd()).estimate() }
            assertThrows(IllegalArgumentException::class.java) { sale.copy(declaredValue = raw.bd()).estimate() }
            assertThrows(IllegalArgumentException::class.java) {
                sale.copy(valuation = Valuation.Reference(raw.bd())).estimate()
            }
        }
    }

    @Test
    fun fixedSeedPricesReconcileWithRoundedTaxesInEveryTerritory() {
        val random = Random(590901)
        repeat(1200) {
            val place = Territory.entries[random.nextInt(Territory.entries.size)]
            val price = BigDecimal.valueOf(1 + random.nextInt(300_000_000).toLong(), 2)
            val kind = if (random.nextBoolean()) Sale.RESALE else Sale.FIRST_DELIVERY
            val result = purchase(place, price.toPlainString(), kind).estimate().ready()
            val lines = listOfNotNull(result.purchaseDuty, result.deedDuty)
            assertEquals(kind == Sale.RESALE, result.deedDuty == null)
            assertEquals(lines.sumOf { it.net }, result.totalTax)
            assertEquals(price + result.totalTax, result.priceWithTax)
            lines.forEach {
                assertEquals(2, it.net.scale())
                assertEquals(it.gross, it.net + it.relief)
                assertTrue(it.net.signum() >= 0 && it.relief.signum() >= 0)
                assertTrue(it.gross <= price)
                it.ratePercent?.let { rate ->
                    assertEquals((price * rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP), it.gross)
                }
            }
        }
    }
}
