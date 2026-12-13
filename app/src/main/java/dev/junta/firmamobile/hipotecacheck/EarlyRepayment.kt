package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

private val LCCI_START = LocalDate.parse("2019-06-16")
private val SUSPENSION_START = LocalDate.parse("2022-11-24")
private val SUSPENSION_END = LocalDate.parse("2024-12-31")
private val MIXED_SWITCH_START = LocalDate.parse("2023-12-29")
private const val MIN_FIXED_MONTHS = 36
private const val THREE_YEARS = 3L
private const val FIVE_YEARS = 5L
private const val TEN_YEARS = 10L

/** Choose the contractual alternative, not whichever cap is highest today. */
internal sealed interface FeeClause {
    data object VariableThreeYears : FeeClause
    data object VariableFiveYears : FeeClause
    data class Fixed(val effectiveFrom: LocalDate) : FeeClause
    data object SwitchToFixed : FeeClause
    data class SwitchToMixed(val firstFixedMonths: Int) : FeeClause {
        init {
            require(firstFixedMonths >= MIN_FIXED_MONTHS)
        }
    }
}

/**
 * Market value is the lender's art. 23.8 PV of the whole remaining loan at the repayment date.
 * Null means missing evidence, not zero loss. No market prices are guessed.
 */
internal data class Repayment(
    val paidOn: LocalDate,
    val outstanding: BigDecimal,
    val prepaid: BigDecimal,
    val marketPresentValue: BigDecimal?,
    val chargedFee: BigDecimal
)

internal enum class FeeFinding { ABOVE_LIMIT, WITHIN_LIMIT, LOSS_EVIDENCE_REQUIRED }

internal data class FeeAudit(
    val percentageCeiling: BigDecimal,
    val proportionalLoss: BigDecimal?,
    val maximumFee: BigDecimal?,
    val finding: FeeFinding,
    /** Minimum provable excess even if the lender's present-value calculation is missing. */
    val excess: BigDecimal
)

/**
 * LCCI art. 23.5–8 and DT 1.3: https://www.boe.es/buscar/act.php?id=BOE-A-2019-3814#ar-23
 * Variable-rate suspension: https://www.boe.es/buscar/act.php?id=BOE-A-2022-19403#da
 * Use for in-scope residential loans. For a conversion, the initial rate must be variable.
 * agreedFee is the applicable contractual fee in euros for this payment (zero if not agreed).
 */
internal class EarlyRepaymentTerms(
    private val signedOn: LocalDate,
    private val clause: FeeClause,
    agreedFee: BigDecimal
) {
    private val contractualLimit = agreedFee.checkedEuros()

    fun audit(payment: Repayment): FeeAudit {
        val balance = payment.outstanding.checkedEuros()
        val prepaid = payment.prepaid.checkedEuros()
        val charged = payment.chargedFee.checkedEuros()
        require(balance.signum() > 0 && prepaid <= balance)
        val statutoryLimit = (prepaid * rate(payment.paidOn)).euros()
        val knownLimit = contractualLimit.min(statutoryLimit)
        val loss = payment.marketPresentValue?.let { value ->
            val wholeLoss = (value.checkedEuros() - balance).max(ZERO_EUROS)
            (wholeLoss * prepaid).divide(balance, MathContext.DECIMAL128).euros()
        }
        val limit = if (knownLimit.signum() == 0) ZERO_EUROS else loss?.min(knownLimit)
        val excess = (charged - (limit ?: knownLimit)).max(ZERO_EUROS)
        val finding = when {
            excess.signum() > 0 -> FeeFinding.ABOVE_LIMIT
            limit == null && charged.signum() > 0 -> FeeFinding.LOSS_EVIDENCE_REQUIRED
            else -> FeeFinding.WITHIN_LIMIT
        }
        return FeeAudit(statutoryLimit, loss, limit, finding, excess)
    }

    private fun rate(on: LocalDate): BigDecimal {
        val conversion = clause is FeeClause.SwitchToFixed || clause is FeeClause.SwitchToMixed
        require(on >= signedOn && on >= LCCI_START && (signedOn >= LCCI_START || conversion))
        require(clause !is FeeClause.SwitchToMixed || on >= MIXED_SWITCH_START)
        if (clause !is FeeClause.Fixed && on in SUSPENSION_START..SUSPENSION_END) return BigDecimal.ZERO
        return when (clause) {
            FeeClause.VariableThreeYears -> beforeAnniversary(on, THREE_YEARS, "0.0025")
            FeeClause.VariableFiveYears -> beforeAnniversary(on, FIVE_YEARS, "0.0015")
            FeeClause.SwitchToFixed, is FeeClause.SwitchToMixed ->
                beforeAnniversary(on, THREE_YEARS, if (on < SUSPENSION_START) "0.0015" else "0.0005")
            is FeeClause.Fixed -> {
                require(clause.effectiveFrom in signedOn..on)
                if (on < clause.effectiveFrom.plusYears(TEN_YEARS)) BigDecimal("0.02") else BigDecimal("0.015")
            }
        }
    }

    private fun beforeAnniversary(on: LocalDate, years: Long, fraction: String): BigDecimal =
        if (on < signedOn.plusYears(years)) BigDecimal(fraction) else BigDecimal.ZERO
}
