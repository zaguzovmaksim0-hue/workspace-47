package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Standard art. 11 compensation clause only. Other negotiated terms require individual review. */
internal data class Withdrawal(
    val leavingOn: LocalDate,
    val noticeReceived: LocalDate,
    val currentRent: BigDecimal,
    val standardClause: Boolean,
) {
    init {
        leavingOn.checkBounds()
        noticeReceived.checkBounds()
        require(noticeReceived <= leavingOn)
        currentRent.requireAmount(positive = true)
    }
}

internal enum class ExitStatus { REVIEW, NON_RENEWAL, BEFORE_MINIMUM, SHORT_NOTICE, MEETS_CONDITIONS }

internal data class ExitCheck(
    val status: ExitStatus,
    val earliestExit: LocalDate? = null,
    val noticeBy: LocalDate? = null,
    val estimatedCompensation: BigDecimal? = null,
    val clauseDisplaced: Boolean = false,
)

/**
 * LAU art. 11 [BOE-A-1994-26003, redacción 25/05/2023] vs RDL 29/2026 art. 3.9.
 * Assumes the corresponding ordinary term is still in force. A term boundary is a non-renewal,
 * not an early exit. No extrapolation after the projected schedule, or fee for optional future years.
 */
internal fun Lease.withdrawal(request: Withdrawal): ExitCheck {
    require(request.noticeReceived >= signedOn)
    val temporary = regime == Regime.TEMPORARY
    val boundary = renewals()?.notices?.firstOrNull { it.expiresOn >= request.leavingOn }
    val end = if (temporary) startsOn.plusMonths(firstTermMonths) else boundary?.expiresOn
    return when {
        end == null || request.leavingOn !in startsOn..end -> ExitCheck(ExitStatus.REVIEW)
        request.leavingOn == end -> ExitCheck(ExitStatus.NON_RENEWAL, noticeBy = boundary?.tenantBy)
        else -> assessEarlyExit(request, end, temporary)
    }
}

private fun Lease.assessEarlyExit(request: Withdrawal, end: LocalDate, temporary: Boolean): ExitCheck {
    val days = if (temporary) TEMPORARY_NOTICE_DAYS else TENANT_NOTICE_DAYS
    val minimum = if (temporary) maxOf(startsOn, signedOn.plusMonths(1)) else startsOn.plusMonths(MIN_MONTHS)
    val earliest = maxOf(minimum, request.noticeReceived.plusDays(days))
    val status = when {
        request.leavingOn < minimum -> ExitStatus.BEFORE_MINIMUM
        request.leavingOn < earliest -> ExitStatus.SHORT_NOTICE
        else -> ExitStatus.MEETS_CONDITIONS
    }
    val displaced = request.standardClause && signedOn >= Lau.reform
    val fee = when {
        status != ExitStatus.MEETS_CONDITIONS -> null
        !request.standardClause || displaced -> BigDecimal.ZERO.euros()
        else -> proratedCompensation(request, end)
    }
    return ExitCheck(status, earliest, request.leavingOn.minusDays(days), fee, displaced)
}

/** One month of current rent per remaining year; fractional months use actual contractual month days. */
private fun Lease.proratedCompensation(request: Withdrawal, end: LocalDate): BigDecimal {
    val exit = request.leavingOn
    val elapsed = ChronoUnit.MONTHS.between(YearMonth.from(startsOn), YearMonth.from(exit))
    val month = if (startsOn.plusMonths(elapsed) > exit) elapsed - 1 else elapsed
    val monthStart = startsOn.plusMonths(month)
    val next = startsOn.plusMonths(month + 1)
    val days = ChronoUnit.DAYS.between(monthStart, next)
    val whole = ChronoUnit.MONTHS.between(YearMonth.from(next), YearMonth.from(end))
    val numerator = whole * days + ChronoUnit.DAYS.between(exit, next)
    return request.currentRent.multiply(BigDecimal.valueOf(numerator))
        .divide(BigDecimal.valueOf(MONTHS_PER_YEAR * days), 2, RoundingMode.HALF_UP)
}

private const val MIN_MONTHS = 6L
private const val TEMPORARY_NOTICE_DAYS = 10L
