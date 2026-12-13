package dev.junta.firmamobile.finiquito

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal val REFORM_DATE: LocalDate = LocalDate.parse("2012-02-12")
internal val ZERO_EUROS = BigDecimal("0.00")
private const val MAX_SERVICE_YEARS = 100L
private const val MAX_FINAL_YEAR = 2199
private const val MAX_EXTRA_PAYMENTS = 24
private const val MAX_ACCRUAL_UNITS = 366
private const val MAX_SCALE = 6
private const val MAX_PRECISION = 16
private val maxInput = BigDecimal("10000000000")
private val maxVacationDays = BigDecimal("3660")
internal val SALARY_YEAR_DAYS = BigDecimal("365")

/**
 * One continuous ordinary employment relationship. Both dates count as days worked;
 * the annual regulatory salary already includes extras. The daily figure is for display only.
 * STS (Social) 25-02-2020, rec. 3230/2017: divide by 365 even in a leap year.
 */
internal class Employment(
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    private val annualGross: BigDecimal,
) {
    init {
        require(lastDay >= REFORM_DATE && lastDay.year <= MAX_FINAL_YEAR)
        require(firstDay <= lastDay && ChronoUnit.YEARS.between(firstDay, lastDay) < MAX_SERVICE_YEARS)
        require(annualGross.checked().signum() > 0)
    }

    val dailySalary = salaryFor(BigDecimal.ONE)

    // Apply the entire multiplier before rounding the euro line, never the rounded daily figure.
    fun salaryFor(days: BigDecimal, divisor: BigDecimal = BigDecimal.ONE): BigDecimal {
        require(divisor.checked().signum() > 0)
        return (annualGross * days.checked()).divide(SALARY_YEAR_DAYS * divisor, 2, RoundingMode.HALF_UP)
    }
}

/**
 * Art. 31 ET. Caller supplies the convenio's units (e.g. months or days) for one unpaid accrual.
 * For a known accrued gross amount use 1/1; omit extras already paid or prorated on payroll.
 */
internal class ExtraPay(fullGross: BigDecimal, accruedUnits: Int, totalUnits: Int) {
    init {
        require(totalUnits in 1..MAX_ACCRUAL_UNITS && accruedUnits in 0..totalUnits)
    }

    val due: BigDecimal = (fullGross.checked() * accruedUnits.toBigDecimal())
        .divide(totalUnits.toBigDecimal(), 2, RoundingMode.HALF_UP)
}

/**
 * Amounts still owed, not annual entitlements. Use the applicable regular vacation rate (art. 38 ET)
 * and the same unit as the remaining leave balance; do not assume the indemnity rate or count extras twice.
 */
internal class AccruedPay(
    unpaidWages: BigDecimal,
    unusedVacationDays: BigDecimal = BigDecimal.ZERO,
    vacationDayRate: BigDecimal = BigDecimal.ZERO,
    extrasDue: List<ExtraPay> = emptyList(),
) {
    init {
        require(extrasDue.size <= MAX_EXTRA_PAYMENTS)
        require(unusedVacationDays.checked() <= maxVacationDays)
        require(vacationDayRate.checked().signum() > 0 || unusedVacationDays.signum() == 0)
    }

    val wages: BigDecimal = unpaidWages.checked().setScale(2, RoundingMode.HALF_UP)
    val vacation: BigDecimal = (unusedVacationDays * vacationDayRate).setScale(2, RoundingMode.HALF_UP)
    val extras: BigDecimal = extrasDue.fold(ZERO_EUROS) { sum, payment -> sum + payment.due }
    val gross = wages + vacation + extras
}

private fun BigDecimal.checked(): BigDecimal {
    require(scale() in -MAX_SCALE..MAX_SCALE && precision() <= MAX_PRECISION)
    require(signum() >= 0 && this <= maxInput)
    return this
}
