package dev.junta.firmamobile.aeatmodelos

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Modelo303Test {
    // Both AEAT instruction examples for 2026, section (6).
    @Test fun previousCreditIsAppliedUpToPositiveStateTaxAndOldCreditIsReportedSeparately() {
        val result = Modelo303.estimate(vatExample("1200")) as Calculation.Estimate
        assertEquals(eur("1000"), result.boxes["66"])
        assertEquals(eur("1200"), result.boxes["110"])
        assertEquals(eur("1000"), result.boxes["78"])
        assertEquals(eur("200"), result.boxes["87"])
        assertEquals(eur("0"), result.boxes["71"])
        assertEquals(eur("0"), result.boxes["72"])
        assertEquals(eur("200"), result.pendingCredit)

        val smaller = Modelo303.estimate(vatExample("200")) as Calculation.Estimate
        assertEquals(eur("200"), smaller.boxes["78"])
        assertEquals(eur("800"), smaller.toPay)
        assertEquals(eur("0"), smaller.pendingCredit)
    }
    @Test fun invoiceRateSubtotalsAreRoundedOnceThenSummedExactlyIntoSeparateBoxes() {
        val sale = VatEntry(eur("0.05"), 10, eur("0.01"))
        val input = vatExample("15").copy(
            sales = listOf(
                sale, sale,
                VatEntry(eur("100"), 4, eur("4")),
                VatEntry(eur("0.50"), 21, eur("0.11")),
            ),
            purchases = listOf(VatEntry(eur("10"), 21, eur("2.10"))),
            compensation = Compensation(LocalDate.of(2026, 7, 8), UseCredit.DEFER, emptyList()),
        )
        val result = Modelo303.estimate(input) as Calculation.Estimate
        val expected = mapOf(
            "01" to "100", "02" to "4", "03" to "4",
            "04" to "0.10", "05" to "10", "06" to "0.02",
            "07" to "0.50", "08" to "21", "09" to "0.11",
            "27" to "4.13", "28" to "10", "29" to "2.10", "45" to "2.10",
            "46" to "2.03", "64" to "2.03", "65" to "100", "66" to "2.03",
            "110" to "0", "78" to "0", "87" to "0", "69" to "2.03", "71" to "2.03", "72" to "0",
        )
        assertEquals(expected.mapValues { eur(it.value) }, result.boxes)
        assertEquals(eur("2.03"), result.toPay)
        assertEquals(Model.IVA_303, result.model)
        assertNull(result.allowance)
    }

    @Test fun negativeCurrentResultDoesNotConsumePriorCreditOrIncreaseBox87() {
        val input = vatExample("200").copy(
            period = period(4),
            purchases = listOf(VatEntry(eur("10000"), 21, eur("2100"))),
            compensation = vatExample("200").compensation.copy(asOfFiling = LocalDate.of(2027, 1, 7)),
        )
        val result = Modelo303.estimate(input) as Calculation.Estimate
        assertEquals(eur("0"), result.toPay)
        assertEquals(eur("0"), result.boxes["78"])
        assertEquals(eur("200"), result.boxes["87"])
        assertEquals(eur("-1100"), result.boxes["71"])
        assertEquals(eur("1100"), result.boxes["72"])
        assertEquals(eur("1300"), result.pendingCredit)
        assertEquals(Calculation.Rejected(Problem.UNSUPPORTED_SCOPE), Modelo303.estimate(input.copy(scope = VatScope.REFUND)))
    }

    @Test fun deferralIsExplicitAndDifferentFromMaximumUse() {
        val original = vatExample("200")
        val choice = original.compensation
        val deferred = Modelo303.estimate(original.copy(compensation = choice.copy(use = UseCredit.DEFER)))
            as Calculation.Estimate
        assertEquals(eur("1000"), deferred.toPay)
        assertEquals(eur("0"), deferred.boxes["78"])
        assertEquals(eur("200"), deferred.pendingCredit)
        assertEquals(
            Calculation.Rejected(Problem.UNVERIFIED_CREDIT),
            Modelo303.estimate(original.copy(compensation = choice.copy(use = UseCredit.UNKNOWN))),
        )
    }

    @Test fun creditAgeIsMeasuredFromFilingAndExactAnniversaryIsNotAssumedValid() {
        val input = vatExample("750")
        val original = input.compensation.prior.single()
        val filing = input.compensation.asOfFiling
        val nearExpiry = original.copy(origin = Quarter(2022, 2), filedOn = filing.minusYears(4).plusDays(1))
        fun withCredits(vararg items: VatCredit) =
            Modelo303.estimate(input.copy(compensation = input.compensation.copy(prior = items.toList())))
        val result = withCredits(original, nearExpiry) as Calculation.Estimate
        assertEquals(eur("1500"), result.boxes["110"])
        assertEquals(eur("500"), result.pendingCredit)
        listOf(
            nearExpiry.copy(filedOn = filing.minusYears(4)),
            nearExpiry.copy(filedOn = filing.minusYears(4).minusDays(1)),
            original.copy(filedOn = filing),
            original.copy(filedOn = LocalDate.of(2026, 3, 31)),
            original.copy(origin = input.period),
            original.copy(origin = Quarter(Int.MIN_VALUE, 1)),
            original.copy(state = CreditState.REFUND_REQUESTED),
            original.copy(state = CreditState.UNVERIFIED),
            original.copy(available = eur("0")),
        ).forEach { assertEquals(Calculation.Rejected(Problem.UNVERIFIED_CREDIT), withCredits(it)) }
        assertEquals(Calculation.Rejected(Problem.UNVERIFIED_CREDIT), withCredits(original, original))
        assertEquals(Calculation.Rejected(Problem.INVALID_AMOUNT), withCredits(original.copy(available = eur("-1"))))
        listOf(LocalDate.of(2026, 6, 30), LocalDate.MAX).forEach {
            val request = input.copy(compensation = input.compensation.copy(asOfFiling = it))
            assertEquals(Calculation.Rejected(Problem.PERIOD), Modelo303.estimate(request))
        }
    }

    @Test fun unsupportedRatesInEitherDirectionAndDisagreeingRecordedTaxDoNotProduceEstimates() {
        val input = vatExample("200")
        val line = input.sales.single()
        listOf(0, 5, 7, 8, -1, 20, 22, Int.MAX_VALUE).forEach { rate ->
            val lines = listOf(line.copy(percent = rate))
            val rejected = Calculation.Rejected(Problem.UNSUPPORTED_RATE)
            assertEquals(rejected, Modelo303.estimate(input.copy(sales = lines)))
            assertEquals(rejected, Modelo303.estimate(input.copy(purchases = lines)))
        }
        val mismatch = listOf(line.copy(quota = eur("1000.01")))
        val rejected = Calculation.Rejected(Problem.INVOICE_QUOTA_MISMATCH)
        assertEquals(rejected, Modelo303.estimate(input.copy(sales = mismatch)))
        assertEquals(rejected, Modelo303.estimate(input.copy(purchases = mismatch)))
        assertEquals(
            Calculation.Rejected(Problem.UNSUPPORTED_SCOPE),
            Modelo303.estimate(input.copy(sales = emptyList())),
        )
    }
}

internal fun vatExample(balance: String) = VatRequest(
    period(2),
    Jurisdiction.COMMON_MAINLAND_OR_BALEARICS,
    VatScope.ORDINARY_DOMESTIC_NO_REFUND,
    sales = listOf(VatEntry(eur("10000"), 10, eur("1000"))),
    purchases = emptyList(),
    compensation = Compensation(
        LocalDate.of(2026, 7, 15),
        UseCredit.APPLY_MAXIMUM,
        listOf(VatCredit(period(1), LocalDate.of(2026, 4, 15), eur(balance), CreditState.AVAILABLE)),
    ),
)
