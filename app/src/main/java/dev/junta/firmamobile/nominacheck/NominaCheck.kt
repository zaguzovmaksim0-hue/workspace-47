package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal

/** Compare like for like: SOCIAL_SECURITY excludes solidarity; IRPF itself is supplied, not inferred. */
internal enum class PayLine(val reference: Payroll.() -> BigDecimal) {
    GROSS({ gross }),
    CC_BASE({ bases.common }),
    PROFESSIONAL_BASE({ bases.professional }),
    COMMON({ worker.common }),
    UNEMPLOYMENT({ worker.unemployment }),
    TRAINING({ worker.training }),
    MEI({ worker.mei }),
    OVERTIME({ worker.overtime }),
    FORCE_MAJEURE({ worker.forceMajeure }),
    SOCIAL_SECURITY({ worker.total }),
    SOLIDARITY({ solidarity.employee }),
    NET({ net }),
}

internal class Payroll(
    val gross: BigDecimal,
    val irpf: BigDecimal,
    val bases: ContributionBases,
    val worker: EmployeeCharges,
    val solidarity: Solidarity,
) {
    val net: BigDecimal = gross - worker.total - irpf - solidarity.employee

    fun compare(line: PayLine, observed: BigDecimal): Audit<Comparison> =
        if (!observed.isAmount()) {
            Audit.Unknown(Problem.AMOUNT)
        } else {
            Audit.Checked(Comparison(line.reference(this), observed.euros()))
        }
}

/**
 * Offline arithmetic cross-check for one ordinary 2026 payslip. Not a filing or an eligibility
 * decision. For the SMI compare compensable wages separately via [MinimumWage], never take-home pay.
 */
internal object NominaCheck {
    fun audit(job: EmploymentMonth, pay: Earnings): Audit<Payroll> {
        job.problem(pay)?.let { return Audit.Unknown(it) }
        return GeneralBases.calculate(job, pay)?.let { reconcile(job, pay, it) }
            ?: Audit.Unknown(Problem.HOURS)
    }

    private fun reconcile(job: EmploymentMonth, pay: Earnings, bases: ContributionBases): Audit<Payroll> {
        val worker = workerCharges(job, pay, bases) ?: return Audit.Unknown(Problem.SCOPE)
        val gross = (pay.ordinary + pay.extraPaid + pay.overtime + pay.forceMajeure).euros()
        val payroll = Payroll(gross, pay.irpf.euros(), bases, worker, Solidarity.assess(bases))
        return if (payroll.net.signum() < 0) {
            Audit.Unknown(Problem.DEDUCTIONS_EXCEED_GROSS)
        } else {
            Audit.Checked(payroll)
        }
    }
}
