package dev.junta.firmamobile.suministros

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

internal enum class TaxKind { IVA, IGIC, IPSI }

internal class BillTax(val kind: TaxKind, val supplyPercent: BigDecimal, val meterPercent: BigDecimal) {
    /** One rounded line per rate, including the IEE in the electricity base. */
    internal fun amount(supplyWithExcise: BigDecimal, rent: BigDecimal): BigDecimal =
        if (supplyPercent.compareTo(meterPercent) == 0) {
            tax(supplyWithExcise + rent, supplyPercent)
        } else {
            tax(supplyWithExcise, supplyPercent) + tax(rent, meterPercent)
        }

    private fun tax(amount: BigDecimal, percent: BigDecimal): BigDecimal =
        (amount * percent.movePointLeft(2)).setScale(2, RoundingMode.HALF_UP)
}

internal object ElectricityTaxes {
    private const val YEAR = 2026
    private val relief = LocalDate.parse("2026-03-22")..LocalDate.parse("2026-05-31")

    /**
     * RDL 7/2026 arts. 40, 42 (as amended by RDL 10/2026); RDL 18/2026 arts. 10–13;
     * RDL 25/2026 arts. 18–21. Annual changes in INE series IPC291482 in Apr, Jun, Jul,
     * Sep and Oct were -4.3, 6.0, 8.4, 11.4 and 11.1%: none crossed the >15% trigger
     * for Jun, Aug, Sep, Nov or Dec. No projections into other tax years.
     */
    fun reliefApplies(taxPoint: LocalDate): Boolean {
        require(taxPoint.year == YEAR) { "Missing electricity tax calendar for this year" }
        return taxPoint in relief
    }

    fun rates(area: SupplyArea, atMostTenKw: Boolean, relief: Boolean): BillTax = when (area) {
        // VAT on a bundled domestic meter follows the supply (DGT V2006-21).
        SupplyArea.PENINSULA_BALEARES -> {
            val vat = if (atMostTenKw && relief) BigDecimal.TEN else BigDecimal("21")
            BillTax(TaxKind.IVA, vat, vat)
        }
        // Canarias DL 1/2025 arts. 33.Uno.22 and 34.Uno.a: electricity vs general meter service.
        SupplyArea.CANARIAS -> BillTax(
            TaxKind.IGIC,
            if (atMostTenKw) BigDecimal.ZERO else BigDecimal("3"),
            BigDecimal("7")
        )
        // Ceuta art. 33.Dos/Cuatro, Melilla IPSI: electricity vs ordinary meter rental service.
        SupplyArea.CEUTA, SupplyArea.MELILLA -> BillTax(TaxKind.IPSI, BigDecimal.ONE, BigDecimal("4"))
    }
}
