package dev.junta.firmamobile.aeatmodelos

import org.junit.Assert.assertEquals
import org.junit.Test

class Modelo130Test {
    @Test fun fourthQuarterUsesRevisedAnnualAllowanceAndPriorPositiveBox07NotCashPaid() {
        val q1 = prior(1, "1900", "1800")
        val q2 = prior(2, "1900", "1800")
        val q3 = prior(3, "1900", "1800")
        val third = Modelo130.estimate(incomeExample(3, "30000", listOf(q1, q2))) as Calculation.Estimate
        assertEquals(eur("1500"), third.allowance)
        assertEquals(eur("3800"), third.boxes["05"])
        assertEquals(eur("1800"), third.toPay)
        val fourth = Modelo130.estimate(incomeExample(4, "40000", listOf(q1, q2, q3))) as Calculation.Estimate
        assertEquals(eur("3000"), fourth.allowance)
        assertEquals(eur("7400"), fourth.boxes["04"])
        assertEquals(eur("5700"), fourth.boxes["05"])
        assertEquals(eur("1600"), fourth.toPay)
    }
    @Test fun allowanceIsYtdNotPerQuarterAndOnlyAppliesOnPositiveSimplifiedIncome() {
        val first = incomeExample(1, "49999.99")
        val capped = Modelo130.estimate(first) as Calculation.Estimate
        assertEquals(eur("2000"), capped.allowance)
        val loss = first.copy(ytd = YearToDate(eur("152.10"), eur("250"), eur("0")))
        val lossResult = Modelo130.estimate(loss) as Calculation.Estimate
        assertEquals(eur("0"), lossResult.allowance)
        assertEquals(eur("-97.90"), lossResult.boxes["03"])
        assertEquals(eur("0"), lossResult.boxes["04"])
        assertEquals(eur("-100"), lossResult.boxes["19"])
        assertEquals(eur("100"), lossResult.pendingCredit)

        val positive = first.copy(ytd = YearToDate(eur("250.10"), eur("100"), eur("2")))
        val simplified = Modelo130.estimate(positive) as Calculation.Estimate
        assertEquals(eur("7.51"), simplified.allowance)
        assertEquals(eur("142.59"), simplified.boxes["03"])
        val normal = Modelo130.estimate(positive.copy(method = IncomeMethod.Normal)) as Calculation.Estimate
        assertEquals(eur("0"), normal.allowance)
        assertEquals(eur("150.10"), normal.boxes["03"])
        assertEquals(eur("30.02"), normal.boxes["04"])
        listOf(simplifiedMethod().copy(status = IncomeMethod.Status.ART_26_REDUCTION), IncomeMethod.OtherOrUnknown).forEach {
            assertEquals(Calculation.Rejected(Problem.UNSUPPORTED_METHOD), Modelo130.estimate(positive.copy(method = it)))
        }
    }

    @Test fun simplifiedRequiresConfirmedEligibilityIncludingAnnualisedPriorTurnover() {
        val request = incomeExample(1, "10000")
        val eligible = request.copy(method = simplifiedMethod("600000"))
        assertEquals(eur("500"), (Modelo130.estimate(eligible) as Calculation.Estimate).allowance)
        val rejected = Calculation.Rejected(Problem.UNSUPPORTED_METHOD)
        val over = request.copy(method = simplifiedMethod("600000.01"))
        assertEquals(rejected, Modelo130.estimate(over))
        for (status in IncomeMethod.Status.entries.filterNot { it == IncomeMethod.Status.CONFIRMED_ELIGIBLE }) {
            assertEquals(rejected, Modelo130.estimate(request.copy(method = simplifiedMethod().copy(status = status))))
        }
        val newProfessional = Activity.Professional(
            Activity.Reference.START_YEAR_CURRENT_QUARTER, eur("10000"), eur("4000"),
        )
        val first = request.copy(activity = newProfessional, previous = PreviousIncome(eur("0"), emptyList()))
        assertEquals(rejected, Modelo130.estimate(first))
        val confirmed = first.copy(method = simplifiedMethod("0"))
        assertEquals(eur("500"), (Modelo130.estimate(confirmed) as Calculation.Estimate).allowance)
    }

    @Test fun earlier07CannotExceedPossibleTaxOrAssumeWithholdingsNotInTheYtdTotals() {
        val rejected = Calculation.Rejected(Problem.INCONSISTENT_HISTORY)
        val tooHigh = listOf(prior(1, "200.01", "100.01"))
        val tooLow = listOf(prior(1, "-0.01", "-100"))
        for (returns in listOf(tooHigh, tooLow)) {
            assertEquals(rejected, Modelo130.estimate(incomeExample(2, "1000", returns)))
        }
        val first = prior(1, "1000", "500").copy(housing16 = eur("400"))
        val second = prior(2, "1000", "500").copy(housing16 = eur("400"))
        val ambiguous = incomeExample(3, "20000", listOf(first, second))
        assertEquals(Calculation.Rejected(Problem.UNSUPPORTED_SCOPE), Modelo130.estimate(ambiguous))
    }

    @Test fun priorNegative07IsIgnoredButUnusedNegative19CanBeCarriedOnlyOnce() {
        val first = prior(1, "-10", "-100")
        val second = prior(2, "160", "0").copy(applied15 = eur("60"))
        val input = incomeExample(3, "1700", listOf(first, second)).copy(
            method = IncomeMethod.Normal,
            ytd = YearToDate(eur("1700"), eur("0"), eur("10")),
        )
        val estimate = Modelo130.estimate(input) as Calculation.Estimate
        val expected = mapOf(
            "01" to "1700", "02" to "0", "03" to "1700", "04" to "340", "05" to "160", "06" to "10",
            "07" to "170", "12" to "170", "13" to "100", "14" to "70", "15" to "40", "16" to "0",
            "17" to "30", "18" to "0", "19" to "30",
        )
        assertEquals(expected.mapValues { eur(it.value) }, estimate.boxes)
        assertEquals(eur("0"), estimate.pendingCredit)
        assertEquals(eur("30"), estimate.toPay)
        val third = prior(3, "170", "30").copy(applied15 = eur("40"))
        val overdrawn = third.copy(applied15 = eur("41"), result19 = eur("29"))
        val fourth = input.copy(
            period = period(4),
            previous = input.previous.copy(returns = listOf(first, second, overdrawn)),
        )
        assertEquals(Calculation.Rejected(Problem.INCONSISTENT_HISTORY), Modelo130.estimate(fourth))
    }

    @Test fun reductionUsesPreviousYearNetBeforeReductionsAcrossAllActivities() {
        val input = incomeExample(1, "2000")
        val bands = mapOf(
            "-1" to "100", "0" to "100", "9000" to "100", "9000.01" to "75", "10000" to "75",
            "10000.01" to "50", "11000" to "50", "11000.01" to "25", "12000" to "25", "12000.01" to "0",
        )
        for ((net, expected) in bands) {
            val previous = PreviousIncome(eur(net), emptyList())
            val result = Modelo130.estimate(input.copy(previous = previous)) as Calculation.Estimate
            assertEquals(eur(expected), result.boxes["13"])
        }
    }

    @Test fun priorFiledHousingChanges05ButCurrentHousingIsNotEstimated() {
        val first = prior(1, "1200", "980").copy(housing16 = eur("120"))
        val input = incomeExample(2, "10000", listOf(first)).copy(method = IncomeMethod.Normal)
        val outcome = Modelo130.estimate(input) as Calculation.Estimate
        assertEquals(eur("1080"), outcome.boxes["05"])
        assertEquals(eur("820"), outcome.toPay)
        val current = input.copy(scope = IncomeScope.HOUSING_DEDUCTION)
        assertEquals(Calculation.Rejected(Problem.UNSUPPORTED_SCOPE), Modelo130.estimate(current))
    }

    @Test fun allEarlierQuartersMustBeSameYearOrderedUniqueAndInternallyConsistent() {
        val first = prior(1, "200", "100")
        val second = prior(2, "180", "80")
        val empty = emptyList<Filed130>()
        for (history in listOf(
            empty, listOf(second), listOf(second, first), listOf(first, first), listOf(first, second, second),
            listOf(first.copy(period = Quarter(2025, 1)), second),
            listOf(first.copy(result19 = eur("-1")), second),
            listOf(first.copy(applied15 = eur("100"), result19 = eur("0")), second),
            listOf(prior(1, "1000", "200").copy(housing16 = eur("700")), second),
        )) {
            assertEquals(
                Calculation.Rejected(Problem.INCONSISTENT_HISTORY),
                Modelo130.estimate(incomeExample(3, "5000", history)),
            )
        }
    }

    @Test fun noFourthQuarterRefundAndNoCarryIntoANewTaxYear() {
        val first = prior(1, "0", "-100")
        val second = prior(2, "0", "-100")
        val third = prior(3, "0", "-100")
        val q3 = Modelo130.estimate(incomeExample(3, "0", listOf(first, second))) as Calculation.Estimate
        val q4 = Modelo130.estimate(incomeExample(4, "0", listOf(first, second, third))) as Calculation.Estimate
        assertEquals(eur("300"), q3.pendingCredit)
        assertEquals(eur("-100"), q4.boxes["19"])
        assertEquals(eur("0"), q4.toPay)
        assertEquals(eur("0"), q4.pendingCredit)
    }

    @Test fun professionalThresholdUsesGrossReceiptsNotAmountWithheldAndDoesNotRoundToSeventy() {
        val previous = Activity.Reference.PREVIOUS_YEAR
        val income = incomeExample(1, "18000")
        val reference = Activity.Professional(previous, eur("15000"), eur("10500"))
        val rejection = Calculation.Rejected(Problem.PROFESSIONAL_70_PERCENT)
        assertEquals(rejection, Modelo130.estimate(income.copy(activity = reference)))
        val justBelow = reference.copy(receiptsSubjectToWithholding = eur("10499.99"))
        val result = Modelo130.estimate(income.copy(activity = justBelow)) as Calculation.Estimate
        assertEquals(eur("0"), result.boxes["06"])
        val beginner = income.copy(previous = PreviousIncome(eur("0"), emptyList()), method = simplifiedMethod("0"))
        val current = reference.copy(
            reference = Activity.Reference.START_YEAR_CURRENT_QUARTER,
            grossReceipts = eur("18000"),
            receiptsSubjectToWithholding = eur("12600"),
        )
        assertEquals(rejection, Modelo130.estimate(beginner.copy(activity = current)))
        listOf(
            reference.copy(reference = Activity.Reference.UNKNOWN), reference.copy(grossReceipts = eur("0")),
            reference.copy(receiptsSubjectToWithholding = eur("15000.01")),
            current.copy(grossReceipts = eur("17999.99")),
        ).forEach {
            assertEquals(Calculation.Rejected(Problem.UNVERIFIED_RETENTION), Modelo130.estimate(beginner.copy(activity = it)))
        }
        assertEquals(Calculation.Rejected(Problem.UNVERIFIED_RETENTION), Modelo130.estimate(income.copy(activity = current)))
    }
}

internal fun simplifiedMethod(turnover: String = "20000") =
    IncomeMethod.Simplified(eur(turnover), IncomeMethod.Status.CONFIRMED_ELIGIBLE)

internal fun prior(quarter: Int, payment07: String, result19: String) =
    Filed130(period(quarter), eur(payment07), eur("0"), eur("0"), eur(result19))

internal fun incomeExample(quarter: Int, gross: String, history: List<Filed130> = emptyList()) = IncomeRequest(
    period(quarter),
    Jurisdiction.COMMON_MAINLAND_OR_BALEARICS,
    IncomeScope.SINGLE_SECTION_I_STANDARD,
    simplifiedMethod(),
    Activity.Business,
    YearToDate(eur(gross), eur("0"), eur("0")),
    PreviousIncome(eur("9000"), history),
)
