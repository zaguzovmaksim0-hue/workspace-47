package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal

/** Rates are percentage points (0.15 means 0.15%, not 15%). */
internal data class Rate(val employee: BigDecimal, val employer: BigDecimal) {
    val total: BigDecimal = employee + employer
}

// LGSS DT 43, https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724
// The projected MEI schedule alone never extends the 2026 payroll and wage rules.
private const val MEI_START = 2023
private const val MEI_END = 2050
private val phaseIn = listOf(
    Rate(BigDecimal("0.10"), BigDecimal("0.50")),
    Rate(BigDecimal("0.12"), BigDecimal("0.58")),
    Rate(BigDecimal("0.13"), BigDecimal("0.67")),
    Rate(BigDecimal("0.15"), BigDecimal("0.75")),
    Rate(BigDecimal("0.17"), BigDecimal("0.83")),
    Rate(BigDecimal("0.18"), BigDecimal("0.92")),
)
private val finalRate = Rate(BigDecimal("0.20"), BigDecimal("1.00"))

internal fun meiRate(year: Int): Rate? =
    if (year in MEI_START..MEI_END) phaseIn.getOrElse(year - MEI_START) { finalRate } else null

/** Worker shares from Orden PJC/297/2026 arts. 4–5 and 33. Solidarity is reported separately. */
internal data class EmployeeCharges(
    val common: BigDecimal,
    val mei: BigDecimal,
    val training: BigDecimal,
    val unemployment: BigDecimal,
    val overtime: BigDecimal,
    val forceMajeure: BigDecimal,
) {
    val total = common + mei + training + unemployment + overtime + forceMajeure
}

internal fun workerCharges(job: EmploymentMonth, pay: Earnings, bases: ContributionBases): EmployeeCharges? {
    val unemploymentPercent = when (job.contract) {
        Contract.TEMPORARY -> BigDecimal("1.60")
        Contract.TEMPORARY_REDUCED_RATE, Contract.INDEFINITE -> BigDecimal("1.55")
        Contract.OTHER_OR_UNKNOWN -> null
    }
    val mei = meiRate(job.period.year)
    if (mei == null || unemploymentPercent == null) return null
    return EmployeeCharges(
        common = bases.common.atPercent(BigDecimal("4.70")),
        mei = bases.common.atPercent(mei.employee),
        training = bases.professional.atPercent(BigDecimal("0.10")),
        unemployment = bases.professional.atPercent(unemploymentPercent),
        overtime = pay.overtime.atPercent(BigDecimal("4.70")),
        forceMajeure = pay.forceMajeure.atPercent(BigDecimal("2.00")),
    )
}
