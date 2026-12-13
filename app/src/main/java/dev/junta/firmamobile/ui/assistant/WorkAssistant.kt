package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.bajamedica.Baja
import dev.junta.firmamobile.bajamedica.BajaMedica
import dev.junta.firmamobile.bajamedica.Cause
import dev.junta.firmamobile.bajamedica.Contributions
import dev.junta.firmamobile.bajamedica.Coverage
import dev.junta.firmamobile.bajamedica.DailyPay
import dev.junta.firmamobile.bajamedica.Employee
import dev.junta.firmamobile.bajamedica.Estimate
import dev.junta.firmamobile.finiquito.AccruedPay
import dev.junta.firmamobile.finiquito.Employment
import dev.junta.firmamobile.finiquito.Exit
import dev.junta.firmamobile.finiquito.Finiquito
import dev.junta.firmamobile.finiquito.Term
import dev.junta.firmamobile.nominacheck.Audit
import dev.junta.firmamobile.nominacheck.Contract
import dev.junta.firmamobile.nominacheck.Earnings
import dev.junta.firmamobile.nominacheck.EmploymentMonth
import dev.junta.firmamobile.nominacheck.NominaCheck
import dev.junta.firmamobile.nominacheck.PayMode
import dev.junta.firmamobile.parocalc.Paro2026
import dev.junta.firmamobile.vidalaboral.ContributionScope
import dev.junta.firmamobile.vidalaboral.Schedule
import dev.junta.firmamobile.vidalaboral.VidaLaboral
import dev.junta.firmamobile.vidalaboral.WorkEntry
import java.time.LocalDate
import java.time.YearMonth

private const val CONTRIBUTION_PORTAL = "tgss-importass"
private const val SIX_YEAR_LIMIT = 2192

internal fun workTasks() = listOf(
    AssistantTool(
        "nominacheck", Topic.WORK, S.va_salary, CONTRIBUTION_PORTAL,
        listOf(
            count(S.va_month), count(S.va_group), choice(S.va_contract, S.va_permanent, S.va_temporary),
            money(S.va_gross), money(S.va_irpf),
        ),
        Answers::salary,
    ),
    AssistantTool(
        "finiquito", Topic.WORK, S.va_settlement, "age-ministerio-de-trabajo-y-economia-social",
        listOf(
            choice(S.va_exit, S.va_unfair, S.va_fixed, S.va_resign, S.va_objective),
            count(S.va_notice_days).copy(onlyFor = S.va_exit to S.va_objective),
            date(S.va_start), date(S.va_end), money(S.va_annual), money(S.va_accrued),
        ),
        Answers::settlement,
    ),
    AssistantTool(
        "parocalc", Topic.WORK, S.va_unemployment, "age-sepe-sede-directa", listOf(count(S.va_unused)),
    ) {
        val unused = int(S.va_unused)
        require(unused <= SIX_YEAR_LIMIT)
        Report(listOf(Line(S.va_benefit_days, Paro2026.durationDays(unused).toString())))
    },
    AssistantTool(
        "vidalaboral", Topic.WORK, S.va_history, CONTRIBUTION_PORTAL,
        listOf(date(S.va_start), date(S.va_end), date(S.va_start2), date(S.va_end2)),
        Answers::history,
    ),
    AssistantTool(
        "bajamedica", Topic.WORK, S.va_illness, "seguridad-social-sede",
        listOf(date(S.va_start), date(S.va_end), count(S.va_last5), money(S.va_base_day), money(S.va_salary_day)),
        Answers::illness,
    ),
)

private fun Answers.salary(): Report {
    val contract = if (selected(S.va_contract, S.va_permanent)) Contract.INDEFINITE else Contract.TEMPORARY
    val month = YearMonth.of(EDITION_YEAR, int(S.va_month))
    val job = EmploymentMonth(month, int(S.va_group), PayMode.MONTHLY, contract)
    val pay = NominaCheck.audit(job, Earnings(amount(S.va_gross), amount(S.va_irpf)))
    if (pay !is Audit.Checked) return review()
    return Report(
        listOf(
            euros(S.va_net, pay.value.net),
            euros(S.va_ss, pay.value.worker.total),
            euros(S.va_solidarity, pay.value.solidarity.employee),
        ),
    )
}

private fun Answers.settlement(): Report {
    val exit = when (int(S.va_exit)) {
        S.va_unfair -> Exit.Unfair
        S.va_fixed -> Exit.FixedTerm(Term.ORDINARY)
        S.va_objective -> Exit.Objective(int(S.va_notice_days))
        else -> Exit.Resignation
    }
    val job = Employment(date(S.va_start), date(S.va_end), amount(S.va_annual))
    val result = Finiquito.estimate(job, exit, AccruedPay(amount(S.va_accrued)))
    return Report(listOf(euros(S.va_total, result.grossTotal), euros(S.va_award, result.compensation.gross)))
}

private fun Answers.history(): Report {
    fun row(start: LocalDate, end: LocalDate) =
        WorkEntry(start, end, 1, 1, Schedule.FULL_TIME, ContributionScope(false, false, false, false))

    val entries = listOf(row(date(S.va_start), date(S.va_end)), row(date(S.va_start2), date(S.va_end2)))
    val summary = VidaLaboral(entries).summary(maxOf(date(S.va_end), date(S.va_end2)))
    return Report(
        listOf(
            Line(S.va_days, summary.netDays.toString()),
            Line(S.va_overlap, summary.extraRegistrationDays.toString()),
        ),
    )
}

private fun Answers.illness(): Report {
    val spell = Baja(Cause.COMMON_ILLNESS, date(S.va_start), date(S.va_end))
    val pay = DailyPay(amount(S.va_base_day), amount(S.va_salary_day))
    val person = Employee(Coverage.GENERAL_ACTIVE, Contributions(lastFive = int(S.va_last5)))
    return when (val result = BajaMedica.estimate(spell, pay, person)) {
        is Estimate.Unknown -> review()
        is Estimate.NotMet -> outcome(S.va_short)
        is Estimate.Calculated -> Report(
            listOf(euros(S.va_total, result.total)),
            S.va_projection.takeIf { result.projectsBeyondReview },
        )
    }
}
