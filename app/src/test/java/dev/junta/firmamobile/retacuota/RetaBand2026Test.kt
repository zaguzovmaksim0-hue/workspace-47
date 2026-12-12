package dev.junta.firmamobile.retacuota

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Independent cent-edge vectors for art. 18.1 PJC/297/2026; quotas are derived at 31.50%. */
class RetaBand2026Test {
    private data class Row(
        val band: RetaBand2026,
        val upper: String?,
        val directBelow: String,
        val minimum: String,
        val maximum: String,
        val minimumQuota: String,
    )

    private val rows = listOf(
        Row(RetaBand2026.REDUCED_1, "670", "720.43", "653.59", "718.94", "205.88"),
        Row(RetaBand2026.REDUCED_2, "900", "967.74", "718.95", "900.00", "226.47"),
        Row(RetaBand2026.REDUCED_3, "1166.70", "1254.51", "849.67", "1166.70", "267.65"),
        Row(RetaBand2026.GENERAL_1, "1300", "1397.84", "950.98", "1300.00", "299.56"),
        Row(RetaBand2026.GENERAL_2, "1500", "1612.90", "960.78", "1500.00", "302.65"),
        Row(RetaBand2026.GENERAL_3, "1700", "1827.95", "960.78", "1700.00", "302.65"),
        Row(RetaBand2026.GENERAL_4, "1850", "1989.24", "1143.79", "1850.00", "360.29"),
        Row(RetaBand2026.GENERAL_5, "2030", "2182.79", "1209.15", "2030.00", "380.88"),
        Row(RetaBand2026.GENERAL_6, "2330", "2505.37", "1274.51", "2330.00", "401.47"),
        Row(RetaBand2026.GENERAL_7, "2760", "2967.74", "1356.21", "2760.00", "427.21"),
        Row(RetaBand2026.GENERAL_8, "3190", "3430.10", "1437.91", "3190.00", "452.94"),
        Row(RetaBand2026.GENERAL_9, "3620", "3892.47", "1519.61", "3620.00", "478.68"),
        Row(RetaBand2026.GENERAL_10, "4050", "4354.83", "1601.31", "4050.00", "504.41"),
        Row(RetaBand2026.GENERAL_11, "6000", "6451.61", "1732.03", "5101.20", "545.59"),
        Row(RetaBand2026.GENERAL_12, null, "1000000.00", "1928.10", "5101.20", "607.35"),
    )

    @Test
    fun exactCutoffsAndTheirNeighboursInBothTables() {
        assertEquals(rows.map { it.band }, RetaBand2026.entries.toList())
        assertEquals(null, rows.last().band.upperMonthlyIncome)
        rows.zipWithNext().forEach { (row, next) ->
            val threshold = BigDecimal(requireNotNull(row.upper))
            val onEdge = if (row.band == RetaBand2026.REDUCED_3) next.band else row.band
            for (days in listOf(1, 28, 30, 31, 89, 90, 365)) {
                val exact = threshold * days.toBigDecimal()
                assertEquals(row.band, RetaBand2026.forAverage(exact - CENT, days))
                assertEquals(onEdge, RetaBand2026.forAverage(exact, days))
                assertEquals(next.band, RetaBand2026.forAverage(exact + CENT, days))
            }
        }
    }

    @Test
    fun actualRequestPicksEveryBandAndPreservesAnObservedBaseOnEitherBoundary() {
        for ((index, row) in rows.withIndex()) {
            val input = BigDecimal(row.directBelow)
            val minimum = BigDecimal(row.minimum)
            val maximum = BigDecimal(row.maximum)
            val lower = quote(input, minimum)
            val upper = quote(input, maximum)
            assertEquals(row.band, lower.band)
            assertEquals(RetaBaseRange(minimum, maximum), lower.applicableBases)
            assertEquals(BigDecimal(row.minimumQuota), lower.reviewedTotal)
            assertEquals(BigDecimal("0.00"), lower.balance)
            assertEquals(BigDecimal("0.00"), upper.balance)
            assertEquals(maximum, upper.months.single().reviewedBase)
            if (row.upper != null) assertEquals(rows[index + 1].band, quote(input + CENT, minimum).band)
        }
    }

    @Test
    fun oneCentOutsideAValidRangeMovesTheBaseEvenWhenRoundedQuotaIsUnchanged() {
        for (row in rows) {
            val input = BigDecimal(row.directBelow)
            val minimum = BigDecimal(row.minimum)
            val maximum = BigDecimal(row.maximum)
            if (minimum > BigDecimal("653.59")) {
                assertEquals(minimum, quote(input, minimum - CENT).months.single().reviewedBase)
            }
            if (maximum < BigDecimal("5101.20")) {
                assertEquals(maximum, quote(input, maximum + CENT).months.single().reviewedBase)
            }
        }
    }

    private fun quote(net: BigDecimal, base: BigDecimal) = RetaCuota.estimate(
        RetaRequest(
            scope = RetaScope.SPAIN_COMMON_FULL_COVERAGE,
            firstDay = LocalDate.of(2026, 4, 1),
            lastDay = LocalDate.of(2026, 4, 30),
            income = RetaIncome.Direct(net, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
            observedMonthlyBases = listOf(base),
            relief = RetaRelief(RetaBenefit.NONE, 0),
        ),
    ) as RetaResult.Estimate

    private companion object {
        val CENT = BigDecimal("0.01")
    }
}
