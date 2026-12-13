package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.time.YearMonth

internal val fullMonth = EmploymentMonth(
    period = YearMonth.of(2026, 2),
    group = 5,
    mode = PayMode.MONTHLY,
    contract = Contract.INDEFINITE,
)

internal fun BigDecimal.asPay(): Earnings = Earnings(this, BigDecimal.ZERO)

internal fun <T> Audit<T>.value(): T = when (this) {
    is Audit.Checked -> value
    is Audit.Unknown -> error("Expected a verified calculation, not $reason")
}
