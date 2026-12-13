package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.math.RoundingMode

internal data class ContributionBases(
    val accruedExtras: BigDecimal,
    val uncappedCommon: BigDecimal,
    val common: BigDecimal,
    val professional: BigDecimal,
    val commonCeiling: BigDecimal,
)

/**
 * Orden PJC/297/2026 arts. 1–3, 33 and 38–39: https://www.boe.es/buscar/act.php?id=BOE-A-2026-7296
 * TGSS, Ajuste mensual y control de bases (SLD), §1: the AT/EP ceiling is monthly for every group;
 * only a daily CC regime uses the actual calendar-day multiplier. Overtime counts toward AT/EP, not CC.
 */
internal object GeneralBases {
    private val monthlyFloor = BigDecimal("1424.40")
    private val monthlyCap = BigDecimal("5101.20")
    private val hourlyFloor = BigDecimal("8.58")
    private val monthlyByGroup = listOf("1989.30", "1649.70", "1435.20").map(::BigDecimal)
    private val hourlyByGroup = listOf("11.98", "9.94", "8.65").map(::BigDecimal)

    /** Caller has already established a valid ordinary full month. */
    fun calculate(job: EmploymentMonth, pay: Earnings): ContributionBases? {
        val days = job.period.lengthOfMonth().toBigDecimal()
        val daily = job.mode == PayMode.DAILY
        val ceiling = if (daily) BigDecimal("170.04") * days else monthlyCap
        val commonFloor = minimum(job, days)
        val professionalFloor = job.partTime?.let {
            ((it.hours + it.forceMajeureHours) * hourlyFloor).euros()
        } ?: monthlyFloor
        if (commonFloor > ceiling || professionalFloor > monthlyCap) return null

        val accrued = if (daily) {
            (pay.annualExtras * days).divide(BigDecimal("365"), CENTS, RoundingMode.HALF_UP)
        } else {
            pay.annualExtras.divide(BigDecimal("12"), CENTS, RoundingMode.HALF_UP)
        }
        val raw = pay.ordinary + accrued
        val professional = raw + pay.overtime + pay.forceMajeure
        return ContributionBases(
            accruedExtras = accrued,
            uncappedCommon = raw,
            common = raw.coerceIn(commonFloor, ceiling),
            professional = professional.coerceIn(professionalFloor, monthlyCap),
            commonCeiling = ceiling,
        )
    }

    private fun minimum(job: EmploymentMonth, days: BigDecimal): BigDecimal {
        val index = job.group - 1
        val part = job.partTime
        return when {
            part != null -> (part.hours * hourlyByGroup.getOrElse(index) { hourlyFloor }).euros()
            job.mode == PayMode.DAILY -> BigDecimal("47.48") * days
            else -> monthlyByGroup.getOrElse(index) { monthlyFloor }
        }
    }
}
