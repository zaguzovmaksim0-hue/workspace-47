package dev.junta.firmamobile.dgt

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

internal val weekdays = DgtCalendar { true }

internal fun <T> DgtEstimate<T>.known(): T = (this as DgtEstimate.Calculated).value

class DgtNoticeTest {
    private val day = LocalDate.of(2026, 3, 4)
    private val serious = DgtFine(BigDecimal("200"), DgtSeverity.SERIOUS)

    private fun notice(
        fine: DgtFine = serious,
        at: LocalDate = day,
        choice: DgtChoice = DgtChoice.UNDECIDED,
        calendar: DgtCalendar = weekdays,
    ) = assessDgtNotice(fine, day, at, choice, calendar).known()

    @Test fun dayZeroAndDayTwentyAreIncludedButDayTwentyOneDoesNotMeanEnforcement() {
        val first = notice()
        assertEquals(day.plusDays(20), first.deadline.lastDay)
        assertEquals(BigDecimal("100.00"), first.reducedPayment)
        assertEquals(first, notice(at = day.plusDays(20)))
        val after = notice(at = day.plusDays(21))
        assertEquals(NoticePath.CHECK_RESOLUTION, after.path)
        assertNull(after.reducedPayment)
    }

    @Test fun allegationsAndReducedPaymentAreAlternativePathsNotTwoFollowUpPrompts() {
        val filed = notice(choice = DgtChoice.ALLEGATIONS_FILED)
        assertEquals(NoticePath.ORDINARY_PROCEDURE, filed.path)
        assertNull(filed.reducedPayment)
        val accepted = notice(choice = DgtChoice.REDUCED_PAYMENT_ACCEPTED)
        assertEquals(NoticePath.PAID_ALLEGATIONS_WAIVED, accepted.path)
        assertNull(accepted.reducedPayment)
        assertEquals(accepted, notice(choice = DgtChoice.REDUCED_PAYMENT_ACCEPTED, at = day.plusMonths(1)))
    }

    @Test fun everyArticle77ClauseIncludingEnyeAndDoubleLUsesTheStatutoryList() {
        val excluded = setOf("h", "j", "n", "ñ", "o", "p", "q", "r", "s", "t")
        for (clause in ('a'..'x').map { it.toString() } + listOf("ñ", "ll")) {
            val fine = DgtFine(BigDecimal("500"), DgtSeverity.VERY_SERIOUS, clause)
            val options = notice(fine)
            if (clause in excluded) {
                assertEquals(NoticePath.ALLEGATIONS_WITHOUT_DISCOUNT, options.path)
                assertNull(options.reducedPayment)
                val conflict = assessDgtNotice(fine, day, day, DgtChoice.REDUCED_PAYMENT_ACCEPTED, weekdays)
                assertEquals(DgtEstimate.Unknown(DgtIssue.CONFLICTING_RECORD), conflict)
            } else {
                assertEquals(NoticePath.REDUCTION_OR_ALLEGATIONS, options.path)
                assertEquals(BigDecimal("250.00"), options.reducedPayment)
            }
        }
    }

    @Test fun missingUnrecognizedAndInconsistentClausesNeverDefaultToDiscount() {
        for (clause in listOf(null, "ñ)", "H", "y", "", "77j")) {
            val fine = DgtFine(BigDecimal("600"), DgtSeverity.VERY_SERIOUS, clause)
            val result = assessDgtNotice(fine, day, day, DgtChoice.UNDECIDED, weekdays)
            assertEquals(DgtEstimate.Unknown(DgtIssue.CHECK_OFFENCE), result)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DgtFine(BigDecimal.TEN, DgtSeverity.MINOR, "n")
        }
    }

    @Test fun holidaysOnlyMoveTheLastDayAndAnIncompleteCalendarCannotInventAnExtension() {
        val calendar = DgtCalendar { it != day.plusDays(20) && it != day.plusDays(1) }
        val result = notice(at = day.plusDays(21), calendar = calendar)
        assertEquals(day.plusDays(20), result.deadline.nominal)
        assertEquals(day.plusDays(21), result.deadline.lastDay)
        assertEquals(BigDecimal("100.00"), result.reducedPayment)
        val missing = DgtCalendar { if (it == day.plusDays(20)) false else null }
        assertEquals(
            DgtEstimate.Unknown(DgtIssue.CALENDAR_REQUIRED),
            assessDgtNotice(serious, day, day, DgtChoice.UNDECIDED, missing),
        )
    }

    @Test fun missingNoticeFutureNoticeOrUnknownDecisionRequiresReview() {
        val decision = DgtChoice.UNDECIDED
        assertEquals(
            DgtEstimate.Unknown(DgtIssue.EVENT_REQUIRED),
            assessDgtNotice(serious, null, day, decision, weekdays),
        )
        assertEquals(
            DgtEstimate.Unknown(DgtIssue.CHECK_DATES),
            assessDgtNotice(serious, day.plusDays(1), day, decision, weekdays),
        )
        assertEquals(
            DgtEstimate.Unknown(DgtIssue.CHECK_HISTORY),
            assessDgtNotice(serious, day, day, DgtChoice.UNKNOWN, weekdays),
        )
    }

    @Test fun invalidOrUnboundedCurrencyIsRejectedWithoutRoundingTheNotice() {
        for (bad in listOf("0", "-5", "0.001", "9999999999999", "1E+10000000")) {
            assertThrows(IllegalArgumentException::class.java) { DgtFine(BigDecimal(bad), DgtSeverity.MINOR) }
        }
        val odd = DgtFine(BigDecimal("101.01"), DgtSeverity.MINOR)
        assertEquals(BigDecimal("50.51"), notice(odd).reducedPayment)
    }

    @Test fun identificationIsSeparateAndOnlyAMissedVerifiedRequirementCreatesExposure() {
        val last = day.plusDays(20)
        val next = last.plusDays(1)
        val pending = DriverDuty.MANDATORY_OUTSTANDING
        assertNull(assessDriverRequest(serious, day, last, pending, weekdays).known().potentialFine)
        for (state in listOf(DriverDuty.FULFILLED, DriverDuty.VOLUNTARY)) {
            assertNull(assessDriverRequest(serious, day, next, state, weekdays).known().potentialFine)
        }
        val result = assessDriverRequest(serious, day, next, DriverDuty.UNKNOWN, weekdays)
        assertEquals(DgtEstimate.Unknown(DgtIssue.CHECK_HISTORY), result)
    }

    @Test fun statutoryDriverFineIsTwiceOrThreeTimesTheFullOriginalAndHasNoDiscount() {
        val examples = listOf(
            DgtFine(BigDecimal("80"), DgtSeverity.MINOR) to "160.00",
            serious to "600.00",
            DgtFine(BigDecimal("500"), DgtSeverity.VERY_SERIOUS, "a") to "1500.00",
        )
        for ((original, amount) in examples) {
            val state = DriverDuty.MANDATORY_OUTSTANDING
            val result = assessDriverRequest(original, day, day.plusMonths(1), state, weekdays).known()
            val fine = requireNotNull(result.potentialFine)
            assertEquals(BigDecimal(amount), fine.amount)
            assertEquals(DgtSeverity.VERY_SERIOUS, fine.severity)
            assertEquals("j", fine.article77)
            assertNull(notice(fine).reducedPayment)
        }
    }

    @Test fun incompleteOrRecursiveIdentificationCannotProduceAnInventedPenalty() {
        for (clause in listOf(null, "j", "unknown")) {
            val original = DgtFine(BigDecimal("600"), DgtSeverity.VERY_SERIOUS, clause)
            val duty = DriverDuty.MANDATORY_OUTSTANDING
            val result = assessDriverRequest(original, day, day.plusMonths(1), duty, weekdays)
            assertEquals(DgtEstimate.Unknown(DgtIssue.CHECK_OFFENCE), result)
        }
    }

    @Test fun seededHalfCentAndFinalityWindowsAreIndependentOfComplaintDate() {
        val random = Random(35001L)
        repeat(1_500) {
            val cents = 1L + random.nextInt(1_000_000)
            val fine = DgtFine(BigDecimal.valueOf(cents, 2), DgtSeverity.SERIOUS)
            assertEquals(BigDecimal.valueOf((cents + 1) / 2, 2), notice(fine).reducedPayment)
            val finalOn = day.plusDays(random.nextInt(5000).toLong())
            val finalWindow = DgtPeriod.FINAL_PAYMENT.deadline(finalOn, finalOn, weekdays).known()
            assertEquals(finalOn.plusDays(15), finalWindow.nominal)
            var expected = finalWindow.nominal
            while (expected.dayOfWeek.value > 5) expected = expected.plusDays(1)
            assertEquals(expected, finalWindow.lastDay)
        }
    }
}
