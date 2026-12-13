package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal
import java.time.LocalDate

/** "Reference" is the certified valor de referencia on the transfer date, never the IBI value. */
internal sealed class Valuation(val amount: BigDecimal, val source: Source) {
    class Reference(amount: BigDecimal) : Valuation(amount, Source.REFERENCE)
    class MarketWithoutReference(amount: BigDecimal) : Valuation(amount, Source.MARKET_WITHOUT_REFERENCE)
    class Foral(amount: BigDecimal) : Valuation(amount, Source.FORAL_VALUE)
}

internal enum class Source { PRICE, DECLARED, REFERENCE, MARKET_WITHOUT_REFERENCE, FORAL_VALUE }

/**
 * All VPO cases mean a first delivery with final VPO qualification and confirmed AJD exemption
 * (RDL 1/1993 art. 45.I.B.12; Navarra DFL 129/1999 art. 35, including the six-year condition).
 * GENERAL means temporary. SPECIAL_OR_PUBLIC also requires full public funding for public
 * promotions in Canarias. PERMANENT is an otherwise general, permanently protected VPO.
 * Use UNVERIFIED rather than assuming that any marketed "protected" property qualifies.
 */
internal enum class Sale { RESALE, FIRST_DELIVERY, VPO_GENERAL, VPO_SPECIAL_OR_PUBLIC, VPO_PERMANENT, UNVERIFIED }

internal class PurchaseEstimate(
    val baseSource: Source,
    val purchaseDuty: TaxLine,
    val deedDuty: TaxLine?,
    price: BigDecimal,
) {
    val totalTax: BigDecimal = purchaseDuty.net + (deedDuty?.net ?: BigDecimal.ZERO)
    val priceWithTax: BigDecimal = price.euros() + totalTax
}

/**
 * Ordinary sale of one entire dwelling to an individual. No mortgage, annexes, large holders,
 * holiday businesses, linked purchases, corporate, municipal or personal concessions outside Terms.
 * Estimates buyer taxes only, not notary/registry fees, fixed paper charges or ongoing annual IBI.
 * Price = full consideration before indirect tax; declaredValue = value stated if different.
 * Missing evidence, unconfirmed rates and other years must not fall back to a price-only estimate.
 */
internal data class HomePurchase(
    val territory: Territory,
    val on: LocalDate,
    val sale: Sale,
    val price: BigDecimal,
    val valuation: Valuation?,
    val declaredValue: BigDecimal = price,
    val terms: Terms = Terms.Standard,
) {
    fun estimate(): Assessment<PurchaseEstimate> {
        validateAmounts()
        val evidence = valuation
        return when {
            on.year != TARIFF_YEAR -> Review.YEAR_NOT_COVERED
            sale == Sale.UNVERIFIED -> Review.CHECK_SALE
            territory.foral && evidence !is Valuation.Foral -> Review.FORAL_VALUE_REQUIRED
            evidence == null || (evidence is Valuation.Foral && !territory.foral) -> Review.COMMON_VALUE_REQUIRED
            else -> assess(evidence)
        }
    }

    private fun validateAmounts() {
        listOfNotNull(price, declaredValue, valuation?.amount).forEach {
            it.checkMoney()
            require(it.signum() > 0)
        }
    }

    // RDL 1/1993 arts. 10.2 and 30.1. If no certified reference exists, use market value.
    // Foral: explicit local valor real, never impute a common-regime cadastral reference.
    private fun assess(evidence: Valuation): Assessment<PurchaseEstimate> {
        val base = maxOf(price, declaredValue, evidence.amount)
        val source = when {
            evidence.amount.compareTo(base) == 0 -> evidence.source
            price.compareTo(base) == 0 -> Source.PRICE
            else -> Source.DECLARED
        }
        if (!terms.appliesTo(this, base)) return Review.CHECK_RELIEF
        val estimate = if (sale == Sale.RESALE) {
            PurchaseEstimate(source, transferDuty(base), null, price)
        } else {
            PurchaseEstimate(source, deliveryDuty(), deedDuty(base), price)
        }
        return Calculated(estimate)
    }

    private fun transferDuty(base: BigDecimal): TaxLine = when (terms) {
        Terms.AndalusianMainHome -> flatDuty(Tax.ITP, base, BigDecimal("6"))
        Terms.AndalusiaUnder35 -> flatDuty(Tax.ITP, base, BigDecimal("3.5"))
        else -> territory.resale(base, on)
    }

    private fun deedDuty(base: BigDecimal): TaxLine = when {
        sale != Sale.FIRST_DELIVERY -> exemptDeed(base)
        terms == Terms.AndalusianMainHome -> flatDuty(Tax.AJD, base, BigDecimal.ONE)
        terms == Terms.AndalusiaUnder35 -> flatDuty(Tax.AJD, base, BigDecimal("0.3"))
        terms is Terms.CanaryMainHome -> flatDuty(Tax.AJD, base, terms.stamp.percent)
        else -> territory.firstDeed(base, on)
    }

    // Consideration, not the TPO/AJD floor: LIVA art. 78, Ley 20/1991 art. 22, Ley 8/1991 art. 15.
    private fun deliveryDuty(): TaxLine = when (territory) {
        // DL 1/2025 arts. 32 and 38. The 6.5% TPO rate does not apply to developer sales.
        Territory.CANARIAS -> flatDuty(Tax.IGIC, price, igicRate())
        // BOCCE Extra 16, 08/05/2025, art. 33.Tres.a: new construction, not a refurbished building.
        Territory.CEUTA -> flatDuty(Tax.IPSI, price, BigDecimal("0.5"))
        // Ciudad de Melilla, IPSI Producción y Servicios, Tipos Impositivos (28/01/2026).
        Territory.MELILLA -> flatDuty(Tax.IPSI, price, BigDecimal(if (sale == Sale.FIRST_DELIVERY) "4" else "0.5"))
        else -> flatDuty(Tax.IVA, price, vatRate())
    }

    private fun igicRate(): BigDecimal = when {
        terms is Terms.CanaryMainHome -> terms.qualification.igicPercent
        sale != Sale.FIRST_DELIVERY -> BigDecimal.ZERO
        else -> BigDecimal("7")
    }

    // LIVA arts. 91.Uno.1.7 and 91.Dos.1.6; RDL 29/2026 art. 7, effective 1 December.
    private fun vatRate(): BigDecimal = when {
        sale == Sale.VPO_SPECIAL_OR_PUBLIC -> REDUCED_VAT
        sale == Sale.VPO_PERMANENT && on >= PERMANENT_PROTECTION -> REDUCED_VAT
        else -> BigDecimal.TEN
    }
}

private val REDUCED_VAT = BigDecimal("4")
private val PERMANENT_PROTECTION = LocalDate.parse("2026-12-01")
