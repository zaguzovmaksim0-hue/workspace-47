package dev.junta.firmamobile.ibicompra

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DeliveryTest {
    @Test
    fun vatNotEveryProtectedHomeGetsFourPercent() {
        val ordinary = purchase(Territory.MADRID, sale = Sale.VPO_GENERAL)
        val special = ordinary.copy(sale = Sale.VPO_SPECIAL_OR_PUBLIC)
        assertEquals("30000.00".bd(), ordinary.estimate().ready().totalTax)
        assertEquals("12000.00".bd(), special.estimate().ready().totalTax)
        assertEquals(Method.EXEMPT, special.estimate().ready().deedDuty?.method)
        val permanent = ordinary.copy(sale = Sale.VPO_PERMANENT, on = LocalDate.of(2026, 12, 1))
        val before = permanent.copy(on = permanent.on.minusDays(1))
        assertEquals("30000.00".bd(), before.estimate().ready().totalTax)
        assertEquals("12000.00".bd(), permanent.estimate().ready().totalTax)
    }

    @Test
    fun canaryIgicIsNotTheResaleRateOrTheGenericNotarialRate() {
        val sale = purchase(Territory.CANARIAS, "200000")
        assertEquals("13000.00".bd(), sale.estimate().ready().totalTax)
        val build = sale.copy(sale = Sale.FIRST_DELIVERY).estimate().ready()
        assertEquals(Tax.IGIC, build.purchaseDuty.tax)
        assertEquals("14000.00".bd(), build.purchaseDuty.net)
        assertEquals("2000.00".bd(), build.deedDuty?.net)
        assertEquals("0.00".bd(), sale.copy(sale = Sale.VPO_GENERAL).estimate().ready().totalTax)
        val uncertain = sale.copy(sale = Sale.FIRST_DELIVERY, terms = Terms.Other)
        assertEquals(Review.CHECK_RELIEF, uncertain.estimate())
    }

    @Test
    fun canaryMainHomeUsesSeparateEligibilityAndBasesForIgicAndAjd() {
        val deal = purchase(Territory.CANARIAS, "200000", Sale.FIRST_DELIVERY)
            .copy(valuation = Valuation.Reference("230000".bd()))
        val terms = Terms.CanaryMainHome(CanaryQualification.HABITUAL_ONLY, CanaryStamp.ORDINARY)
        val basic = deal.copy(terms = terms).estimate().ready()
        assertEquals("10000.00".bd(), basic.purchaseDuty.net)
        assertEquals("2300.00".bd(), basic.deedDuty?.net)
        val special = terms.copy(qualification = CanaryQualification.ARTICLE_38_DOS)
        val reduced = deal.copy(terms = special).estimate().ready()
        assertEquals("6000.00".bd(), reduced.purchaseDuty.net)
        assertEquals("2300.00".bd(), reduced.deedDuty?.net)
        val both = deal.copy(terms = special.copy(stamp = CanaryStamp.CONFIRMED_REDUCED))
        assertEquals("920.00".bd(), both.estimate().ready().deedDuty?.net)
        assertEquals(Review.CHECK_RELIEF, both.copy(price = "200000.01".bd()).estimate())
        assertEquals(Review.CHECK_RELIEF, both.copy(territory = Territory.ANDALUCIA).estimate())
    }

    @Test
    fun canaryLargeFamilyQualificationIncreasesTheCeilingButDoesNotApplyToResales() {
        for ((tier, price) in mapOf(
            CanaryQualification.LARGE_FAMILY_GENERAL to "300000",
            CanaryQualification.LARGE_FAMILY_SPECIAL to "400000",
        )) {
            val terms = Terms.CanaryMainHome(tier, CanaryStamp.ORDINARY)
            val valid = purchase(Territory.CANARIAS, price, Sale.FIRST_DELIVERY).copy(terms = terms)
            assertEquals("3".bd(), valid.estimate().ready().purchaseDuty.ratePercent)
            assertEquals(Review.CHECK_RELIEF, valid.copy(price = price.bd() + "0.01".bd()).estimate())
            assertEquals(Review.CHECK_RELIEF, valid.copy(sale = Sale.RESALE).estimate())
        }
    }

    @Test
    fun localIpsiAndStatutoryCityBonusesApplyToDifferentTaxes() {
        val ceuta = purchase(Territory.CEUTA, "200000", Sale.FIRST_DELIVERY)
        val melilla = ceuta.copy(territory = Territory.MELILLA)
        for (sale in listOf(ceuta, melilla)) {
            val new = sale.estimate().ready()
            assertEquals(Tax.IPSI, new.purchaseDuty.tax)
            assertEquals("0.00".bd(), new.purchaseDuty.relief)
            assertEquals("500.00".bd(), new.deedDuty?.net)
            assertEquals("500.00".bd(), new.deedDuty?.relief)
            val used = sale.copy(sale = Sale.RESALE).estimate().ready()
            assertEquals("6000.00".bd(), used.purchaseDuty.relief)
            assertEquals("6000.00".bd(), used.totalTax)
            assertEquals("1000.00".bd(), sale.copy(sale = Sale.VPO_GENERAL).estimate().ready().totalTax)
        }
        assertEquals("1500.00".bd(), ceuta.estimate().ready().totalTax)
        assertEquals("8500.00".bd(), melilla.estimate().ready().totalTax)
    }

    @Test
    fun confirmedAndalusianMainHomeConcessionsCheckTheTaxableValueNotJustThePrice() {
        val deal = purchase(Territory.ANDALUCIA, "150000")
        val normal = deal.copy(terms = Terms.AndalusianMainHome)
        val young = deal.copy(terms = Terms.AndalusiaUnder35)
        assertEquals("10500.00".bd(), deal.estimate().ready().totalTax)
        assertEquals("9000.00".bd(), normal.estimate().ready().totalTax)
        assertEquals("5250.00".bd(), young.estimate().ready().totalTax)
        assertEquals("16500.00".bd(), normal.copy(sale = Sale.FIRST_DELIVERY).estimate().ready().totalTax)
        assertEquals("15450.00".bd(), young.copy(sale = Sale.FIRST_DELIVERY).estimate().ready().totalTax)
        assertEquals(Review.CHECK_RELIEF, young.copy(valuation = Valuation.Reference("150000.01".bd())).estimate())
    }
}
