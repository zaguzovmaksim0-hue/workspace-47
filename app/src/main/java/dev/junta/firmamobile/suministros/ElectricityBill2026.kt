package dev.junta.firmamobile.suministros

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

private const val CENTS = 2
private const val MAX_SCALE = 9
private const val MAX_BITS = 63
private val maxPower = BigDecimal("15")
private val domesticThreshold = BigDecimal.TEN

private fun BigDecimal.checkQuantity() {
    require(scale() in -MAX_SCALE..MAX_SCALE && unscaledValue().bitLength() <= MAX_BITS && signum() >= 0)
}

private fun BigDecimal.euros(): BigDecimal = setScale(CENTS, RoundingMode.HALF_UP)

/** Standard 2.0TD household, pre-tax amounts in EUR before social discounts; kWh is the full consumption. */
internal data class SupplyCharges(
    val power: BigDecimal,
    val energy: BigDecimal,
    val kwh: BigDecimal,
    val meterRent: BigDecimal = BigDecimal.ZERO
) {
    init {
        listOf(power, energy, kwh, meterRent).forEach { it.checkQuantity() }
        require(kwh.signum() > 0 || energy.signum() == 0)
    }
}

// RDL 7/2026 art. 1, applicable to the whole year including corrected invoices.
internal enum class BonoCategory(val percent: BigDecimal) {
    VULNERABLE(BigDecimal("42.5")),
    SEVERE(BigDecimal("57.5"))
}

/**
 * Only for a recognised beneficiary. Supply the retailer's kWh allowance for this period
 * (including any carryover), NOT an annual or assumed monthly cap. RD 897/2017 art. 6.3 and Annex I.
 */
internal data class BonoSocial(val category: BonoCategory, val limitKwh: BigDecimal) {
    init {
        limitKwh.checkQuantity()
    }

    internal fun discountFor(charges: SupplyCharges): BigDecimal {
        val factor = category.percent.movePointLeft(CENTS)
        val used = charges.kwh
        val fixed = charges.power.euros()
        if (used.signum() == 0) return (fixed * factor).euros()
        // Keep the prorated energy share exact until the single discount line is rounded.
        val weighted = fixed * used + charges.energy.euros() * used.min(limitKwh)
        return (weighted * factor).divide(used, CENTS, RoundingMode.HALF_UP)
    }
}

/**
 * A regular domestic 2026 bill for a private individual at their home. [taxPoint] is the local
 * date payment becomes due (Ley 38/1992 art. 95), not the reading date. Use the highest contracted kW.
 * Excludes industrial relief, self-consumption offsets, arrears and unrelated services.
 * The electricity excise applies nationwide, before meter rent, with a €1/MWh household floor
 * on all consumption even if the social discount applies (arts. 91, 97, 99; RDL 7/2026 art. 40).
 */
internal class ElectricityBill2026(
    taxPoint: LocalDate,
    area: SupplyArea,
    contractedKw: BigDecimal,
    charges: SupplyCharges,
    bono: BonoSocial? = null
) {
    init {
        contractedKw.checkQuantity()
        require(contractedKw.signum() > 0 && contractedKw <= maxPower)
        require(bono == null || contractedKw <= domesticThreshold)
    }

    private val relief = ElectricityTaxes.reliefApplies(taxPoint)
    val power = charges.power.euros()
    val energy = charges.energy.euros()
    val meterRent = charges.meterRent.euros()
    val discount: BigDecimal = bono?.discountFor(charges) ?: BigDecimal.ZERO.euros()
    val supplyBase: BigDecimal = power + energy - discount
    val ieePercent = if (relief) BigDecimal("0.5") else BigDecimal("5.11269632")
    val iee: BigDecimal = (supplyBase * ieePercent.movePointLeft(CENTS))
        .max(charges.kwh.movePointLeft(KWH_PER_MWH_DECIMALS)).euros()
    val tax = ElectricityTaxes.rates(area, contractedKw <= domesticThreshold, relief)
    val indirectTax: BigDecimal = tax.amount(supplyBase + iee, meterRent)
    val total: BigDecimal = supplyBase + iee + meterRent + indirectTax

    private companion object {
        const val KWH_PER_MWH_DECIMALS = 3
    }
}
