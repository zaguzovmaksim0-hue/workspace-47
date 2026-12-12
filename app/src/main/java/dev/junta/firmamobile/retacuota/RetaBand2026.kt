package dev.junta.firmamobile.retacuota

import java.math.BigDecimal

/**
 * Orden PJC/297/2026 art. 18.1, published 31 March, in force 1 April with effect from
 * 1 January 2026 (DF 3ª). The reduced TABLE is not a tarifa plana discount.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2026-7296#a1-10
 */
internal enum class RetaBand2026(
    upper: String?,
    minimum: String,
    maximum: String,
    val inclusiveUpper: Boolean = true,
) {
    REDUCED_1("670.00", "653.59", "718.94"),
    REDUCED_2("900.00", "718.95", "900.00"),
    REDUCED_3("1166.70", "849.67", "1166.70", inclusiveUpper = false),
    GENERAL_1("1300.00", "950.98", "1300.00"),
    GENERAL_2("1500.00", "960.78", "1500.00"),
    GENERAL_3("1700.00", "960.78", "1700.00"),
    GENERAL_4("1850.00", "1143.79", "1850.00"),
    GENERAL_5("2030.00", "1209.15", "2030.00"),
    GENERAL_6("2330.00", "1274.51", "2330.00"),
    GENERAL_7("2760.00", "1356.21", "2760.00"),
    GENERAL_8("3190.00", "1437.91", "3190.00"),
    GENERAL_9("3620.00", "1519.61", "3620.00"),
    GENERAL_10("4050.00", "1601.31", "4050.00"),
    GENERAL_11("6000.00", "1732.03", "5101.20"),
    GENERAL_12(null, "1928.10", "5101.20");

    val upperMonthlyIncome = upper?.toBigDecimal()
    val publishedBases = RetaBaseRange(minimum.toBigDecimal(), maximum.toBigDecimal())

    companion object {
        // Compare the exact fraction by cross multiplication. Display rounding cannot change the band.
        fun forAverage(numerator: BigDecimal, days: Int): RetaBand2026 {
            require(days > 0 && numerator.signum() >= 0)
            return entries.first { band ->
                val limit = band.upperMonthlyIncome?.multiply(days.toBigDecimal())
                limit == null || if (band.inclusiveUpper) numerator <= limit else numerator < limit
            }
        }
    }
}

/** Same order, arts. 3, 18 and 37. The five rates sum to 31.50%, not the 31.40% FAQ headline.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2026-7296#a3-9
 * LGSS 305, 308.1.a.4ª and 308.1.c.1ª–2ª (effective 1 January 2023, consolidation 25 November 2026):
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a308
 */
internal object Reta2026 {
    const val YEAR = 2026
    const val COMPANY_DAYS = 90
    // PJC/178/2025 art. 18.4, for documented carry-over only, not a 2026 floor.
    // https://www.boe.es/buscar/act.php?id=BOE-A-2025-3780#a1-10
    val priorCompanyFloor = BigDecimal("1000.00")
    val groupSevenFloor = BigDecimal("1424.40")
    val ordinaryDeduction = BigDecimal("0.07")
    val companyDeduction = BigDecimal("0.03")
    private val common = BigDecimal("0.2830")
    private val professional = BigDecimal("0.0130")
    private val cessation = BigDecimal("0.0090")
    private val training = BigDecimal("0.0010")
    private val intergenerationalEquity = BigDecimal("0.0090")
    val standardRate = common + professional + cessation + training + intergenerationalEquity

    fun applicableBases(band: RetaBand2026, companyFloor: Boolean): RetaBaseRange {
        val range = band.publishedBases
        if (!companyFloor) return range
        // Art. 44.3.b and 46.2.4ª RD 2064/1995. A lower band cannot defeat the group 7 floor.
        return RetaBaseRange(range.minimum.max(groupSevenFloor), range.maximum.max(groupSevenFloor))
    }
}
