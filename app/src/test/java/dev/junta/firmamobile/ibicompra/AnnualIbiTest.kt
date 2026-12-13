package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun String.bd() = BigDecimal(this)

internal fun <T> Assessment<T>.ready(): T {
    assertTrue("Expected a calculation, got $this", this is Calculated)
    return (this as Calculated).value
}

class AnnualIbiTest {
    private val flat = AnnualIbi(Territory.ANDALUCIA, 2026, Property.URBAN, "100000".bd())

    @Test
    fun unknownLocalRateIsABandNotAClaimThatTheFallbackApplies() {
        val rows = listOf(
            Property.URBAN to listOf("400.00", "400.00", "1100.00"),
            Property.RURAL to listOf("300.00", "300.00", "900.00"),
            Property.BICE to listOf("400.00", "600.00", "1300.00"),
        )
        rows.forEach { (kind, expected) ->
            val bill = flat.copy(property = kind).estimate().ready()
            assertEquals(expected.map(String::bd), listOf(bill.minimum, bill.statutoryDefault, bill.maximum))
            assertNull(bill.atMunicipalRate)
        }
    }

    @Test
    fun cadastralReductionPrecedesPercentageAndConfirmedBonus() {
        val input = flat.copy(baseReduction = "25000".bd())
        val bill = input.estimate(Ordinance("0.55".bd(), "20".bd())).ready()
        assertEquals("75000.00".bd(), bill.taxableBase)
        assertEquals("412.50".bd(), bill.atMunicipalRate?.gross)
        assertEquals("330.00".bd(), bill.atMunicipalRate?.net)
        assertEquals("82.50".bd(), bill.atMunicipalRate?.relief)
    }

    @Test
    fun cityRebateIsMandatoryAndNotSilentlyStacked() {
        for (city in listOf(Territory.CEUTA, Territory.MELILLA)) {
            val cityFlat = flat.copy(territory = city)
            assertEquals("200.00".bd(), cityFlat.estimate().ready().minimum)
            assertEquals(
                Review.CHECK_COMBINED_RELIEF,
                cityFlat.estimate(Ordinance("0.4".bd(), "10".bd())),
            )
        }
    }

    @Test
    fun authorizedUpliftsWidenTheCeilingButNeverSetAnActualRate() {
        val all = Ordinance(uplifts = Uplift.entries.toSet())
        val urban = flat.estimate(all).ready()
        assertEquals("1300.00".bd(), urban.maximum)
        assertNull(urban.atMunicipalRate)
        val rural = flat.copy(property = Property.RURAL)
        assertEquals("1220.00".bd(), rural.estimate(all).ready().maximum)
        val confirmed = all.copy(ratePercent = "1.22".bd())
        assertEquals("1220.00".bd(), rural.estimate(confirmed).ready().atMunicipalRate?.net)
        assertEquals(Review.CHECK_ORDINANCE, rural.estimate(confirmed.copy(ratePercent = "1.221".bd())))
        assertEquals(Review.CHECK_ORDINANCE, flat.copy(property = Property.BICE).estimate(all))
    }

    @Test
    fun reducedFloorNeedsTheSixYearCollectiveReassessmentWindow() {
        val adjusted = Ordinance("0.10".bd(), collectiveRevisionYear = 2021)
        assertEquals("100.00".bd(), flat.estimate(adjusted).ready().minimum)
        val rural = flat.copy(property = Property.RURAL)
        val lowest = adjusted.copy(ratePercent = "0.075".bd())
        assertEquals("75.00".bd(), rural.estimate(lowest).ready().atMunicipalRate?.net)
        assertEquals(Review.CHECK_ORDINANCE, flat.estimate(lowest))
        for (year in listOf(2020, 2027, Int.MIN_VALUE)) {
            assertEquals(Review.CHECK_ORDINANCE, rural.estimate(lowest.copy(collectiveRevisionYear = year)))
        }
    }

    @Test
    fun ordinaryLawCannotQuoteForalIbiOrAnUnsupportedYear() {
        for (place in listOf(Territory.NAVARRA, Territory.PAIS_VASCO)) {
            assertEquals(Review.FORAL_IBI, flat.copy(territory = place).estimate())
        }
        assertEquals(Review.YEAR_NOT_COVERED, flat.copy(year = 2027).estimate())
        assertEquals(Review.CHECK_ORDINANCE, flat.estimate(Ordinance("1.10001".bd())))
        assertThrows(IllegalArgumentException::class.java) { flat.copy(baseReduction = "100001".bd()).estimate() }
        assertThrows(IllegalArgumentException::class.java) { flat.estimate(Ordinance(bonusPercent = "101".bd())) }
    }

    @Test
    fun deterministicMunicipalRatesStayInTheBandAndRoundHalfUp() {
        val halfCent = flat.copy(cadastralValue = "1.00".bd()).estimate(Ordinance("0.5".bd())).ready()
        assertEquals("0.01".bd(), halfCent.atMunicipalRate?.net)
        val random = Random(590001L)
        repeat(400) {
            val value = BigDecimal.valueOf(random.nextInt(100_000_000).toLong(), 2)
            val rate = BigDecimal.valueOf(400L + random.nextInt(701), 3)
            val bill = flat.copy(cadastralValue = value).estimate(Ordinance(rate, "25".bd())).ready()
            val amount = requireNotNull(bill.atMunicipalRate)
            assertEquals(amount.gross, amount.net + amount.relief)
            assertTrue(amount.net in bill.minimum..bill.maximum)
            assertEquals(2, amount.net.scale())
        }
    }
}
