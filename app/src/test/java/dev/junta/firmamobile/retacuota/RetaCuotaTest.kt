package dev.junta.firmamobile.retacuota

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetaCuotaTest {
    private val none = RetaRelief(RetaBenefit.NONE, 0)
    private val april = RetaRequest(
        scope = RetaScope.SPAIN_COMMON_FULL_COVERAGE,
        firstDay = LocalDate.of(2026, 4, 1),
        lastDay = LocalDate.of(2026, 4, 30),
        income = direct("1000"),
        observedMonthlyBases = listOf(money("1000")),
        relief = none,
    )

    @Test
    fun orderArticle18ReducedBandOneAndStandardRates() {
        val request = april.copy(income = direct("700"), observedMonthlyBases = listOf(money("653.59")))
        val quote = estimate(request)
        assertEquals(RetaBand2026.REDUCED_1, quote.band)
        assertEquals(money("653.59"), quote.applicableBases.minimum)
        assertEquals(money("718.94"), quote.applicableBases.maximum)
        // Order PJC/297/2026 arts. 18 + 37: apply the five statutory rates, not the FAQ headline.
        assertEquals(money("0.3150"), quote.rate)
        assertEquals(money("205.88"), quote.provisionalTotal)
        assertEquals(money("205.88"), quote.reviewedTotal)
        assertEquals(money("0.00"), quote.balance)
    }

    @Test
    fun directEstimationAddsBackContributionsAndPreviousSettlementExactlyOnce() {
        val income = RetaIncome.Direct(money("1000"), money("250"), money("30"), money("10"))
        val result = estimate(april.copy(income = income))
        assertEquals(money("1270.00"), result.income.computable)
        assertEquals(money("0.07"), result.income.deductionRate)
        assertEquals(money("1181.10"), result.income.afterDeduction)
        assertEquals(RetaBand2026.GENERAL_1, result.band)
        assertEquals(money("315.00"), result.provisionalTotal)
        assertEquals(money("0.00"), result.balance)
    }

    @Test
    fun fullYearUsesCalendarDaysForBothAveragesButBillsTwelveMonths() {
        val quote = estimate(
            april.copy(
                firstDay = LocalDate.of(2026, 1, 1),
                lastDay = LocalDate.of(2026, 12, 31),
                income = direct("36000"),
                observedMonthlyBases = List(12) { money("1000") },
            ),
        )
        // Dividing 33,480 by 12 would give 2,790 and incorrectly move the estimate into G8.
        assertEquals(365, quote.daysOfAlta)
        assertEquals(money("2751.780822"), quote.income.monthlyAverage)
        assertEquals(money("986.301370"), quote.averageProvisionalBase)
        assertEquals(RetaBand2026.GENERAL_7, quote.band)
        assertEquals(12, quote.months.size)
        assertTrue(quote.months.all { it.reviewedQuota == money("427.21") })
        assertEquals(money("3780.00"), quote.provisionalTotal)
        assertEquals(money("5126.52"), quote.reviewedTotal)
        assertEquals(money("1346.52"), quote.balance)
    }

    @Test
    fun twelveWholeBillsAt960CannotCreateARefundBelowTheBandFloor() {
        val quote = estimate(
            april.copy(
                firstDay = LocalDate.of(2026, 1, 1),
                lastDay = LocalDate.of(2026, 12, 31),
                income = direct("15600"),
                observedMonthlyBases = List(12) { money("960") },
            ),
        )
        assertEquals(RetaBand2026.GENERAL_1, quote.band)
        assertEquals(money("3628.80"), quote.provisionalTotal)
        assertEquals(money("946.849315"), quote.averageProvisionalBase)
        assertEquals(money("960.000000"), quote.averageBilledBase)
        assertEquals(money("0.00"), quote.balance)
        assertTrue(quote.months.all { it.reviewedBase == money("960.00") })
    }

    @Test
    fun fullFebruaryAt1250CannotCreateAnExtraChargeAboveTheBandCeiling() {
        val quote = estimate(
            april.copy(
                firstDay = LocalDate.of(2026, 2, 1),
                lastDay = LocalDate.of(2026, 2, 28),
                income = direct("1200"),
                observedMonthlyBases = listOf(money("1250")),
            ),
        )
        assertEquals(RetaBand2026.GENERAL_1, quote.band)
        assertEquals(money("393.75"), quote.provisionalTotal)
        assertEquals(money("1339.285714"), quote.averageProvisionalBase)
        assertEquals(money("1250.000000"), quote.averageBilledBase)
        assertEquals(money("0.00"), quote.balance)
        assertEquals(money("1250.00"), quote.months.single().reviewedBase)
    }

    @Test
    fun everyMonthLengthPreservesTheSameInclusiveBandAndClampsOneCentOutsideIt() {
        for (month in 1..12) {
            val start = LocalDate.of(2026, month, 1)
            val request = april.copy(
                firstDay = start,
                lastDay = start.withDayOfMonth(start.lengthOfMonth()),
                income = direct((44 * start.lengthOfMonth()).toString()),
            )
            for (base in listOf("950.97", "950.98", "1300.00", "1300.01")) {
                val quote = estimate(request.copy(observedMonthlyBases = listOf(money(base))))
                assertEquals(RetaBand2026.GENERAL_1, quote.band)
                assertEquals(money("1227.600000"), quote.income.monthlyAverage)
                assertEquals(money(base).setScale(6), quote.averageBilledBase)
                val expected = money(base).coerceIn(money("950.98"), money("1300.00"))
                assertEquals("month $month, base $base", expected, quote.months.single().reviewedBase)
            }
        }
    }

    @Test
    fun twoHalfMonthsAndOneWholeBillUseTheSameWeightsForBothBandEdges() {
        val request = april.copy(
            firstDay = LocalDate.of(2026, 1, 17),
            lastDay = LocalDate.of(2026, 3, 15),
            income = direct("2552"),
        )
        // 15 + 30 + 15 charge days, but only 58 calendar days. The exact weighted ceiling is 1,300.
        fun quote(middle: String) = estimate(
            request.copy(observedMonthlyBases = listOf(money("800"), money(middle), money("800"))),
        )
        val upper = quote("1800")
        assertEquals(RetaBand2026.GENERAL_1, upper.band)
        assertEquals(money("1300.000000"), upper.averageBilledBase)
        assertEquals(money("0.00"), upper.balance)
        assertTrue(upper.months.all { it.reviewedBase == it.provisionalBase })
        assertTrue(quote("1800.01").months.all { it.reviewedBase == money("1300.00") })
        assertTrue(quote("1101.96").months.all { it.reviewedBase == it.provisionalBase })
        assertTrue(quote("1101.95").months.all { it.reviewedBase == money("950.98") })
    }

    @Test
    fun variableMonthlyBasesArePreservedWhenTheAverageIsInRange() {
        val request = april.copy(
            lastDay = LocalDate.of(2026, 5, 31),
            income = direct("2000"),
            observedMonthlyBases = listOf(money("700"), money("1500")),
        )
        val quote = estimate(request)
        assertEquals(61, quote.daysOfAlta)
        assertEquals(RetaBand2026.REDUCED_3, quote.band)
        assertEquals(money("1081.967213"), quote.averageProvisionalBase)
        assertEquals(RetaBaseRange(money("700.00"), money("1500.00")), quote.observedBases)
        assertEquals(listOf(money("700.00"), money("1500.00")), quote.months.map { it.reviewedBase })
        assertEquals(money("0.00"), quote.balance)

        val refund = estimate(request.copy(income = direct("1000")))
        assertTrue(refund.months.all { it.reviewedBase == money("718.94") })
        assertEquals(money("693.00"), refund.provisionalTotal)
        assertEquals(money("452.94"), refund.reviewedTotal)
        assertEquals(money("-240.06"), refund.balance)
    }

    @Test
    fun partMonthsCountInclusiveEffectiveDaysAtBothEndsAndNeverProrateFullFebruary() {
        val quote = estimate(
            april.copy(
                firstDay = LocalDate.of(2026, 1, 17),
                lastDay = LocalDate.of(2026, 3, 15),
                income = direct("1500"),
                observedMonthlyBases = List(3) { money("1000") },
            ),
        )
        assertEquals(58, quote.daysOfAlta)
        assertEquals(listOf(15, 28, 15), quote.months.map { it.daysOfAlta })
        assertEquals(listOf("157.50", "315.00", "157.50"), quote.months.map { it.provisionalQuota.toPlainString() })
        assertEquals(RetaBand2026.REDUCED_2, quote.band)
        assertEquals(money("630.00"), quote.provisionalTotal)
        assertEquals(money("567.00"), quote.reviewedTotal)
        assertEquals(money("-63.00"), quote.balance)
    }

    @Test
    fun everyPossibleStartDayThroughDecemberPreservesCalendarDaysAndBillingFractions() {
        val end = LocalDate.of(2026, 12, 31)
        for (day in 1..365) {
            val start = LocalDate.ofYearDay(2026, day)
            val months = 13 - start.monthValue
            val quote = estimate(
                april.copy(
                    firstDay = start,
                    lastDay = end,
                    observedMonthlyBases = List(months) { money("1000") },
                ),
            )
            val initialBillable = if (start.dayOfMonth == 1) 30 else start.lengthOfMonth() - start.dayOfMonth + 1
            val billedDays = initialBillable + 30 * (months - 1)
            assertEquals(366 - day, quote.daysOfAlta)
            assertEquals(months, quote.months.size)
            assertEquals(billedDays.toBigDecimal() * money("10.50"), quote.provisionalTotal)
            assertEquals(quote.reviewedTotal, quote.balance + quote.provisionalTotal)
        }
    }

    @Test
    fun oneDayAndHalfCentRoundingAreDeterministic() {
        val oneDay = estimate(april.copy(firstDay = april.lastDay, income = direct("50")))
        assertEquals(1, oneDay.daysOfAlta)
        assertEquals(money("10.50"), oneDay.provisionalTotal)
        assertEquals(money("1395.000000"), oneDay.income.monthlyAverage)
        val tie = estimate(april.copy(observedMonthlyBases = listOf(money("1001"))))
        assertEquals(money("315.32"), tie.provisionalTotal)
    }

    @Test
    fun onlyConfirmedArticle305CompaniesReachThreePercentAndGroupSevenAtNinetyDays() {
        for (category in RetaCompany.entries) {
            val request = april.copy(
                firstDay = LocalDate.of(2026, 1, 1),
                lastDay = LocalDate.of(2026, 3, 31),
                income = RetaIncome.Company(category, money("1000")),
                observedMonthlyBases = List(3) { money("1500") },
            )
            val short = estimate(request.copy(lastDay = request.lastDay.minusDays(1)))
            assertEquals(89, short.daysOfAlta)
            assertEquals(money("0.07"), short.income.deductionRate)
            assertEquals(money("653.59"), short.applicableBases.minimum)
            val full = estimate(request)
            assertEquals(90, full.daysOfAlta)
            assertEquals(money("0.03"), full.income.deductionRate)
            assertEquals(money("970.00"), full.income.afterDeduction)
            assertEquals(RetaBand2026.REDUCED_1, full.band)
            assertEquals(RetaBaseRange(money("1424.40"), money("1424.40")), full.applicableBases)
            assertEquals(money("1346.07"), full.reviewedTotal)
            val direct = estimate(request.copy(income = direct("1000")))
            assertEquals(money("0.07"), direct.income.deductionRate)
            assertEquals(money("653.59"), direct.applicableBases.minimum)
        }
    }

    @Test
    fun ordinaryCompanyFloorDoesNotReplaceAHigherPublishedMinimum() {
        val request = april.copy(
            firstDay = LocalDate.of(2026, 1, 1),
            lastDay = LocalDate.of(2026, 3, 31),
            income = RetaIncome.Company(RetaCompany.LABOUR_305_2_E, money("19000")),
            observedMonthlyBases = List(3) { money("1424.40") },
        )
        val quote = estimate(request)
        assertEquals(RetaBand2026.GENERAL_12, quote.band)
        assertEquals(RetaBaseRange(money("1928.10"), money("5101.20")), quote.applicableBases)
        assertEquals(money("1822.05"), quote.reviewedTotal)
        assertEquals(money("475.98"), quote.balance)
    }

    @Test
    fun continuedCompanyBaseRequiresNinetyCalendarDaysEvenWhenEightyNineBillAsNinety() {
        for (category in RetaCompany.entries) {
            val company = RetaIncome.Company(category, money("3500"), continuedBase2025 = money("1000"))
            val request = april.copy(
                firstDay = LocalDate.of(2026, 1, 1),
                lastDay = LocalDate.of(2026, 3, 30),
                income = company,
                observedMonthlyBases = List(3) { money("1000") },
            )
            reject(request, RetaProblem.BASE_OUT_OF_RANGE)
            val ordinary = estimate(request.copy(income = company.copy(continuedBase2025 = null)))
            assertEquals(89, ordinary.daysOfAlta)
            assertEquals(money("0.07"), ordinary.income.deductionRate)
            val eligible = estimate(request.copy(lastDay = request.lastDay.plusDays(1)))
            assertEquals(90, eligible.daysOfAlta)
            assertEquals(money("0.03"), eligible.income.deductionRate)
            assertEquals(money("401.07"), eligible.balance)
        }
    }

    @Test
    fun companyCarryOverIsNeverInferredAndDoesNotLowerTheReviewedFloor() {
        val company = RetaIncome.Company(RetaCompany.CAPITAL_305_2_B, money("3500"))
        val request = april.copy(
            firstDay = LocalDate.of(2026, 1, 1),
            lastDay = LocalDate.of(2026, 3, 31),
            income = company,
            observedMonthlyBases = List(3) { money("1000") },
        )
        reject(request, RetaProblem.BASE_OUT_OF_RANGE)
        val confirmed = request.copy(income = company.copy(continuedBase2025 = money("1000")))
        val quote = estimate(confirmed)
        assertEquals(RetaBand2026.REDUCED_3, quote.band)
        assertEquals(money("401.07"), quote.balance)
        reject(confirmed.copy(firstDay = request.firstDay.plusDays(1)), RetaProblem.BASE_OUT_OF_RANGE)
        reject(confirmed.copy(observedMonthlyBases = List(3) { money("1001") }), RetaProblem.BASE_OUT_OF_RANGE)
        val tooLow = confirmed.copy(income = company.copy(continuedBase2025 = money("999.99")))
        reject(tooLow, RetaProblem.BASE_OUT_OF_RANGE)
    }

    @Test
    fun specialCasesAndInvalidPeriodsDoNotFallBackToAnOrdinaryQuota() {
        for (scope in RetaScope.entries.filterNot { it == april.scope }) {
            reject(april.copy(scope = scope), RetaProblem.SCOPE)
        }
        reject(april.copy(firstDay = april.firstDay.minusYears(1)), RetaProblem.YEAR)
        reject(april.copy(lastDay = april.lastDay.plusYears(1)), RetaProblem.YEAR)
        reject(april.copy(firstDay = april.lastDay, lastDay = april.firstDay), RetaProblem.DATES)
        reject(april.copy(income = RetaIncome.OtherOrUndeclared), RetaProblem.INCOME_CATEGORY)
        reject(april.copy(observedMonthlyBases = emptyList()), RetaProblem.BASE_COUNT)
        reject(april.copy(observedMonthlyBases = List(2) { money("1000") }), RetaProblem.BASE_COUNT)
    }

    @Test
    fun explicitBenefitMonthsAndUncertainTariffsNeverProduceAGuessedAmount() {
        for (months in listOf(-1, 1, 13)) {
            reject(april.copy(relief = none.copy(months = months)), RetaProblem.BENEFIT_MONTHS)
        }
        for (benefit in listOf(RetaBenefit.FIRST_PERIOD_CONFIRMED, RetaBenefit.EXTENSION_CONFIRMED)) {
            reject(april.copy(relief = RetaRelief(benefit, 1)), RetaProblem.UNVERIFIED_REDUCED_RATE)
            reject(april.copy(relief = RetaRelief(benefit, 0)), RetaProblem.BENEFIT_MONTHS)
        }
        reject(april.copy(relief = RetaRelief(RetaBenefit.UNKNOWN, 0)), RetaProblem.UNCONFIRMED_BENEFIT)
        reject(april.copy(relief = RetaRelief(RetaBenefit.OTHER, 1)), RetaProblem.OTHER_RELIEF)
    }

    @Test
    fun rejectMisScaledExtremeOrUnsupportedAmountsBeforeArithmetic() {
        for (bad in listOf("1.001", "1E+500000", "1E-500000", "1000000000000000000")) {
            reject(april.copy(income = direct(bad)), RetaProblem.AMOUNTS)
        }
        for (bad in listOf("0", "-1", "653.58", "5101.21", "900.001", "1E+500000")) {
            reject(april.copy(observedMonthlyBases = listOf(money(bad))), RetaProblem.BASE_OUT_OF_RANGE)
        }
        reject(april.copy(income = direct("1").copy(priorSettlementPaid = money("-1"))), RetaProblem.AMOUNTS)
        reject(april.copy(income = direct("-0.01")), RetaProblem.LOSS)
        assertEquals(RetaBand2026.REDUCED_1, estimate(april.copy(income = direct("0"))).band)
    }

    @Test
    fun outputDoesNotRetainMutableInputsOrPrintPrivateAmounts() {
        val bases = mutableListOf(money("1398.33"))
        val request = april.copy(income = direct("2345.67"), observedMonthlyBases = bases)
        val result = estimate(request)
        bases.clear()
        assertEquals(money("1398.33"), result.months.single().provisionalBase)
        val logs = listOf(request, request.income, result, result.income, result.observedBases, result.months)
        assertTrue(logs.none { "1398.33" in it.toString() || "2345.67" in it.toString() })
    }

    private fun reject(request: RetaRequest, reason: RetaProblem) {
        assertEquals(RetaResult.Unsupported(reason), RetaCuota.estimate(request))
    }

    private fun estimate(request: RetaRequest): RetaResult.Estimate {
        val result = RetaCuota.estimate(request)
        assertTrue(result.toString(), result is RetaResult.Estimate)
        return result as RetaResult.Estimate
    }

    private fun money(value: String) = BigDecimal(value)

    private fun direct(net: String) = RetaIncome.Direct(money(net), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)
}
