package dev.junta.firmamobile.finiquito

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal sealed interface Exit {
    /** Art. 56 ET: compensation elected instead of reinstatement. */
    data object Unfair : Exit
    data class Objective(val daysOfNotice: Int) : Exit {
        init {
            require(daysOfNotice >= 0)
        }
    }

    data class FixedTerm(val kind: Term) : Exit
    data object Resignation : Exit
}

internal enum class Term { ORDINARY, SUBSTITUTION, TRAINING }

internal sealed class Compensation(val gross: BigDecimal) {
    class Unfair(
        val priorMonths: Long,
        val subsequentMonths: Long,
        val creditedDays: BigDecimal,
        amount: BigDecimal,
    ) : Compensation(amount)

    class Objective(val months: Long, val capped: Boolean, amount: BigDecimal) : Compensation(amount)
    class FixedTerm(val serviceDays: Long, val daysPerYear: Int, amount: BigDecimal) : Compensation(amount)
    data object None : Compensation(ZERO_EUROS)
}

internal sealed class Notice(val gross: BigDecimal) {
    class Objective(val missingDays: Int, amount: BigDecimal) : Notice(amount)
    data object CheckResignationTerms : Notice(ZERO_EUROS)
    data object CheckLongTermNotice : Notice(ZERO_EUROS)
    data object NotApplicable : Notice(ZERO_EUROS)
}

/**
 * Statutory amounts only: ET arts. 49, 53, 56 and transitional provisions 8 and 11.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11430
 * CGPJ, Guía legal y jurisprudencial de la herramienta de cálculo, §§ 4, 5, 7, 9.
 */
internal object Severance {
    private const val NOTICE_DAYS = 15
    private val monthsPerYear = BigDecimal("12")
    private val objectiveDays = BigDecimal("20")
    private val objectiveLimit = BigDecimal("360")
    private val priorMonthlyDays = BigDecimal("3.75") // 45 / 12
    private val laterMonthlyDays = BigDecimal("2.75") // 33 / 12
    private val standardLimit = BigDecimal("720")
    private val historicalLimit = BigDecimal("1260")

    fun calculate(job: Employment, exit: Exit): Compensation = when (exit) {
        Exit.Unfair -> unfair(job)
        is Exit.Objective -> objective(job)
        is Exit.FixedTerm -> if (exit.kind == Term.ORDINARY) temporary(job) else Compensation.None
        Exit.Resignation -> Compensation.None
    }

    // Missing objective notice is salary (art. 53.4), not tax-exempt compensation.
    fun notice(job: Employment, exit: Exit): Notice = when (exit) {
        is Exit.Objective -> {
            val missing = maxOf(0, NOTICE_DAYS - exit.daysOfNotice)
            Notice.Objective(missing, job.salaryFor(missing.toBigDecimal()))
        }
        is Exit.FixedTerm -> if (job.lastDay >= job.firstDay.plusYears(1)) {
            Notice.CheckLongTermNotice
        } else {
            Notice.NotApplicable
        }
        Exit.Resignation -> Notice.CheckResignationTerms
        Exit.Unfair -> Notice.NotApplicable
    }

    // Inclusive last day: 1 January to 1 April credits FOUR months (STS 20-07-2009, rec. 2398/2008).
    private fun months(start: LocalDate, end: LocalDate) = ChronoUnit.MONTHS.between(start, end) + 1

    private fun objective(job: Employment): Compensation.Objective {
        val count = months(job.firstDay, job.lastDay)
        val numerator = count.toBigDecimal() * objectiveDays
        val limit = objectiveLimit * monthsPerYear
        return Compensation.Objective(count, numerator > limit, job.salaryFor(minOf(numerator, limit), monthsPerYear))
    }

    // STS 18-02-2016, rec. 3257/2014: round each tranche independently; an old
    // entitlement over 720 is itself the ceiling, not room for further accrual up to 1260.
    private fun unfair(job: Employment): Compensation.Unfair {
        val prior = if (job.firstDay < REFORM_DATE) months(job.firstDay, REFORM_DATE.minusDays(1)) else 0L
        val subsequent = months(maxOf(job.firstDay, REFORM_DATE), job.lastDay)
        val oldDays = prior.toBigDecimal() * priorMonthlyDays
        val ceiling = oldDays.coerceIn(standardLimit, historicalLimit)
        val credited = minOf(oldDays + subsequent.toBigDecimal() * laterMonthlyDays, ceiling)
        return Compensation.Unfair(prior, subsequent, credited, job.salaryFor(credited))
    }

    // Unlike dismissals, ordinary expiry is proportional to actual days of service, not rounded months.
    private fun temporary(job: Employment): Compensation.FixedTerm {
        val days = ChronoUnit.DAYS.between(job.firstDay, job.lastDay) + 1
        val year = job.firstDay.year.coerceIn(INITIAL_YEAR, FULL_RATE_YEAR)
        val rate = FIRST_RATE + (year - INITIAL_YEAR)
        val amount = job.salaryFor(days.toBigDecimal() * rate.toBigDecimal(), SALARY_YEAR_DAYS)
        return Compensation.FixedTerm(days, rate, amount)
    }

    private const val INITIAL_YEAR = 2011 // DT 8: 8 up to 2011; 9, 10, 11; 12 from 2015.
    private const val FIRST_RATE = 8
    private const val FULL_RATE_YEAR = 2015
}
