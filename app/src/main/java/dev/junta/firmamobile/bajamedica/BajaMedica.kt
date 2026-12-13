package dev.junta.firmamobile.bajamedica

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Collections

/** Use the certified contingency, including AT/EP for a work-related interruption of pregnancy. */
enum class Cause {
    COMMON_ILLNESS,
    NON_WORK_ACCIDENT,
    WORK_ACCIDENT,
    OCCUPATIONAL_DISEASE,
    SECONDARY_MENSTRUATION,
    PREGNANCY_INTERRUPTION,
    WEEK_39,
    OTHER
}

/** Inclusive certified IT interval. No diagnosis, identity or text from a medical report is needed. */
class Baja(
    val cause: Cause,
    val from: LocalDate,
    val through: LocalDate,
    val previous: PriorLeave? = null,
    val gestation: Gestation? = null
) {
    init {
        require(through >= from)
        require(previous == null || previous.effectiveDischarge < from)
        require(gestation == null || cause == Cause.WEEK_39)
    }
}

enum class Review { COVERAGE, CAUSE, DATES, RELAPSE, GESTATION, CONTRIBUTIONS, PERMANENT_ASSESSMENT }

sealed interface Estimate {
    class Unknown(val reason: Review) : Estimate
    class NotMet(val missing: Carencia) : Estimate

    /** Gross daily amounts. The entity bearing the expense is not necessarily the payroll intermediary. */
    class Calculated internal constructor(
        val days: List<Payment>,
        val milestones: Milestones,
        val requirement: Carencia,
        val projectsBeyondReview: Boolean
    ) : Estimate {
        val employerSalary = days.sumOf { if (it.rule == Rule.FULL_SALARY) it.amount else ZERO_EUR }
        val employerBenefit = days.sumOf { if (it.payer == Payer.EMPLOYER) it.amount else ZERO_EUR } - employerSalary
        val insurerBenefit = days.sumOf { if (it.payer.isInsurer) it.amount else ZERO_EUR }
        val topUp = days.sumOf { it.topUp }
        val total = employerSalary + employerBenefit + insurerBenefit + topUp
    }
}

/**
 * Offline estimate for one covered, employed Régimen General worker on an uninterrupted medical leave.
 * Not a decision on entitlement. No job loss, strike, special scheme, occupational observation,
 * suspension, competing benefit or pending permanent-disability determination. Use OTHER_OR_UNKNOWN
 * for those histories. No speculative extension or automatic benefit after cessation of IT.
 *
 * LGSS arts. 169–174, 178: https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a169
 * LO 1/2023 DF 3 and 17: https://www.boe.es/buscar/doc.php?id=BOE-A-2023-5364
 */
object BajaMedica {
    private val firstSupported = LocalDate.parse("2023-06-01")
    private val reviewedThrough = LocalDate.parse("2026-12-13")

    fun estimate(baja: Baja, pay: DailyPay, employee: Employee, convenio: Convenio? = null): Estimate {
        val issue = checkScope(baja, employee) ?: baja.historyIssue()
        val carry = baja.previousDays()
        val duration = ChronoUnit.DAYS.between(baja.from, baja.through) + 1
        val blocker = issue ?: Review.PERMANENT_ASSESSMENT.takeIf { duration + carry > LAST_IT_DAY }
        if (blocker != null) return Estimate.Unknown(blocker)

        val rule = employee.contributions.requirement(baja.cause)
        return when (rule.evaluate(employee.contributions)) {
            Evidence.MISSING -> Estimate.Unknown(Review.CONTRIBUTIONS)
            Evidence.INSUFFICIENT -> Estimate.NotMet(rule)
            Evidence.MET -> {
                val rows = List(duration.toInt()) { offset ->
                    val day = carry + offset + 1
                    val rate = baja.paymentRule(day)
                    val payer = rate.payerFor(baja.cause, day, employee.insurer)
                    val amount = rate.dailyEuros(pay)
                    val supplement = convenio?.supplement(day, pay, amount) ?: ZERO_EUR
                    Payment(baja.from.plusDays(offset.toLong()), day, rate, payer, amount, supplement)
                }
                Estimate.Calculated(
                    Collections.unmodifiableList(rows),
                    Milestones(baja.from, carry),
                    rule,
                    baja.through > reviewedThrough
                )
            }
        }
    }

    private fun checkScope(baja: Baja, employee: Employee): Review? = when {
        employee.coverage != Coverage.GENERAL_ACTIVE -> Review.COVERAGE
        baja.cause == Cause.OTHER -> Review.CAUSE
        baja.from < firstSupported || baja.from.year > LAST_SAFE_YEAR -> Review.DATES
        baja.cause == Cause.WEEK_39 && baja.gestation?.covers(baja) != true -> Review.GESTATION
        else -> null
    }
}
