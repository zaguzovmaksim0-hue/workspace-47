package dev.junta.firmamobile.aeatmodelos

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.util.Collections

/** Closed 2026 snapshot, checked 2026-12-12; never select rules by the device clock or filing year. */
internal const val TAX_YEAR = 2026
internal const val LAST_QUARTER = 4
private const val MONTHS_PER_QUARTER = 3
private const val EURO_SCALE = 2
private const val MAX_INTEGER_DIGITS = 14 // Conservative bound for amounts with sign and two decimals.
internal val ZERO_EUR: BigDecimal = BigDecimal("0.00")

internal data class Quarter(val year: Int, val number: Int) {
    internal fun end(): LocalDate {
        accept(number in 1..LAST_QUARTER, Problem.PERIOD)
        return YearMonth.of(year, number * MONTHS_PER_QUARTER).atEndOfMonth()
    }
}

/** Deliberately excludes mixed/foral liability, the Canary Islands (including La Palma), Ceuta and Melilla. */
internal enum class Jurisdiction { COMMON_MAINLAND_OR_BALEARICS, FORAL_OR_MIXED, SPECIAL_OR_OTHER, UNKNOWN }

/**
 * Layouts consulted for box semantics only. Each AUX needs authentic developer identification
 * and software version. Neither a developer identity nor validated filing vectors are supplied.
 * AEAT /static_files/Sede/Disenyo_registro/:
 * DR_100_199/archivos/DR130e15v12.xls (130, 2019 onward), DR_300_399/archivos_26/DR303e26v101.xlsx (303).
 */
internal enum class Model(val designVersion: String, val resultBox: String) {
    IRPF_130("1.2", "19"),
    IVA_303("1.01", "71");

    val officialTextExport: ExportStatus get() = ExportStatus.UNSUPPORTED
}

internal enum class ExportStatus { UNSUPPORTED }

internal enum class Problem {
    PERIOD, JURISDICTION, UNSUPPORTED_SCOPE, INVALID_AMOUNT, UNSUPPORTED_RATE, INVOICE_QUOTA_MISMATCH,
    UNVERIFIED_CREDIT, INCONSISTENT_HISTORY, UNVERIFIED_RETENTION, PROFESSIONAL_70_PERCENT, UNSUPPORTED_METHOD,
}

/** No identification, filing, refund request or determination of an obligation to file. */
internal sealed interface Calculation {
    data class Rejected(val reason: Problem) : Calculation

    /**
     * Local arithmetic only, not a declaration. Keys include leading zeros; only relevant boxes are shown.
     * pendingCredit means unused same-year deductions on 130, old plus newly generated credit on 303.
     * On 303 it is a snapshot, NOT an extension of the original credit expiry dates.
     */
    class Estimate internal constructor(
        val model: Model,
        val period: Quarter,
        boxes: Map<String, BigDecimal>,
        val pendingCredit: BigDecimal,
        val allowance: BigDecimal? = null,
    ) : Calculation {
        val boxes: Map<String, BigDecimal> = Collections.unmodifiableMap(LinkedHashMap(boxes))
        val toPay: BigDecimal = this.boxes.getValue(model.resultBox).max(ZERO_EUR)

        init {
            this.boxes.values.forEach { it.money(signed = true) }
            pendingCredit.money()
        }
    }
}

private class UnsupportedInputException(val problem: Problem) : IllegalArgumentException(problem.name)

internal fun reject(problem: Problem): Nothing = throw UnsupportedInputException(problem)

internal fun accept(condition: Boolean, problem: Problem) {
    if (!condition) reject(problem)
}

internal fun checked(period: Quarter, jurisdiction: Jurisdiction, block: () -> Calculation.Estimate): Calculation =
    try {
        accept(period.year == TAX_YEAR && period.number in 1..LAST_QUARTER, Problem.PERIOD)
        accept(jurisdiction == Jurisdiction.COMMON_MAINLAND_OR_BALEARICS, Problem.JURISDICTION)
        block()
    } catch (invalid: UnsupportedInputException) {
        Calculation.Rejected(invalid.problem)
    }

/** Reject sub-cent inputs and pathological scales BEFORE performing arithmetic; never round user data. */
internal fun BigDecimal.money(signed: Boolean = false): BigDecimal {
    accept(scale() in 0..EURO_SCALE && precision() - scale() <= MAX_INTEGER_DIGITS, Problem.INVALID_AMOUNT)
    accept(signed || signum() >= 0, Problem.INVALID_AMOUNT)
    return setScale(EURO_SCALE)
}

/**
 * Local convention for non-negative estimates: nearest cent, half up, once per calculated amount.
 * Never silently substitute a calculated VAT quota for one recorded in the books.
 */
internal fun BigDecimal.fraction(rate: BigDecimal): BigDecimal =
    multiply(rate).setScale(EURO_SCALE, RoundingMode.HALF_UP)
