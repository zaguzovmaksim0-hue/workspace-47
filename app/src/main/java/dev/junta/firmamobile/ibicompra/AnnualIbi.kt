package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal

/** RDL 2/2004 art. 72.1–3 and 72.5 (BOE-A-2004-4214). Values are percentage points. */
internal enum class Property(low: String, fallback: String, high: String, reduced: String) {
    URBAN("0.40", "0.40", "1.10", "0.10"),
    RURAL("0.30", "0.30", "0.90", "0.075"),
    BICE("0.40", "0.60", "1.30", "0.40");

    val ordinaryFloor = BigDecimal(low)
    val statutoryDefault = BigDecimal(fallback)
    val ceiling = BigDecimal(high)
    val revisedFloor = BigDecimal(reduced)
}

internal enum class Uplift(urban: String, rural: String) {
    CAPITAL("0.07", "0.06"),
    PUBLIC_SURFACE_TRANSIT("0.07", "0.05"),
    ADDITIONAL_SERVICES("0.06", "0.06"),
    OVER_EIGHTY_PERCENT_RURAL("0", "0.15");

    private val urbanIncrement = BigDecimal(urban)
    private val ruralIncrement = BigDecimal(rural)

    fun increment(property: Property): BigDecimal = when (property) {
        Property.URBAN -> urbanIncrement
        Property.RURAL -> ruralIncrement
        Property.BICE -> BigDecimal.ZERO
    }
}

/**
 * Enter only uplifts and reductions adopted by the municipal ordinance. The rate is the actual
 * all-in rate, not a starting rate to which the increments will be added. A missing rate means
 * only a range can be shown. The bonus is a confirmed combined local relief, not an entitlement.
 */
internal data class Ordinance(
    val ratePercent: BigDecimal? = null,
    val bonusPercent: BigDecimal = BigDecimal.ZERO,
    val uplifts: Set<Uplift> = emptySet(),
    val collectiveRevisionYear: Int? = null,
)

internal class IbiEstimate(
    val taxableBase: BigDecimal,
    val minimum: BigDecimal,
    val statutoryDefault: BigDecimal,
    val maximum: BigDecimal,
    val atMunicipalRate: TaxLine?,
)

/**
 * Annual bill, not a pro rata settlement between buyer and seller. RDL 2/2004 arts. 65–66, 71–72
 * and 159.2. The IBI cadastral value is NOT the purchase reference value. Excludes separate
 * vacancy/tourist surcharges. The common-regime ranges do not apply to the foral territories.
 */
internal data class AnnualIbi(
    val territory: Territory,
    val year: Int,
    val property: Property,
    val cadastralValue: BigDecimal,
    val baseReduction: BigDecimal = BigDecimal.ZERO,
) {
    fun estimate(rules: Ordinance = Ordinance()): Assessment<IbiEstimate> {
        cadastralValue.checkMoney()
        baseReduction.checkMoney()
        require(baseReduction <= cadastralValue)
        rules.ratePercent?.checkPercent()
        rules.bonusPercent.checkPercent()

        val floor = if (rules.collectiveRevisionYear == null) property.ordinaryFloor else property.revisedFloor
        val ceiling = property.ceiling + Uplift.entries.filter { it in rules.uplifts }.sumOf { it.increment(property) }
        return when {
            year != TARIFF_YEAR -> Review.YEAR_NOT_COVERED
            territory.foral -> Review.FORAL_IBI
            territory.city && rules.bonusPercent.signum() != 0 -> Review.CHECK_COMBINED_RELIEF
            !permitted(rules, floor..ceiling) -> Review.CHECK_ORDINANCE
            else -> Calculated(bill(rules, floor, ceiling))
        }
    }

    private fun permitted(rules: Ordinance, band: ClosedRange<BigDecimal>): Boolean {
        val revised = rules.collectiveRevisionYear
        val specialCase = property == Property.BICE && (revised != null || rules.uplifts.isNotEmpty())
        val validRevision = revised == null || revised in (year - REVISION_YEARS + 1)..year
        return !specialCase && validRevision && (rules.ratePercent == null || rules.ratePercent in band)
    }

    private fun bill(rules: Ordinance, low: BigDecimal, high: BigDecimal): IbiEstimate {
        val base = (cadastralValue - baseReduction).euros()
        val bonus = if (territory.city) BigDecimal("50") else rules.bonusPercent
        fun at(rate: BigDecimal): TaxLine = flatDuty(Tax.IBI, base, rate, bonus)

        return IbiEstimate(
            base,
            at(low).net,
            at(property.statutoryDefault).net,
            at(high).net,
            rules.ratePercent?.let { at(it) },
        )
    }
}

private const val REVISION_YEARS = 6
