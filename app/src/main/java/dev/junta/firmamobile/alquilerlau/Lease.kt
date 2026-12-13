package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** Use actual purpose, not a listing's label. Tourist lets and unclear or special cases go to review. */
internal enum class Use {
    PRIMARY_HOME,

    /** A documented temporary displacement, not an unproved cause or a succession of short lets. */
    TEMPORARY_HOME,
    NON_RESIDENTIAL,
    OUTSIDE_OR_UNCLEAR,
}

internal enum class Landlord(val minimumYears: Long) {
    PERSON(INDIVIDUAL_MINIMUM),
    COMPANY(CORPORATE_MINIMUM),
}

internal enum class Regime {
    HOME_2019, HOME_2023, HOME_2026, TEMPORARY, OTHER_USE, REVIEW;

    val primary: Boolean get() = this == HOME_2019 || this == HOME_2023 || this == HOME_2026
}

/**
 * National LAU, ordinary non-exempt private leases only. Initial charges use the signing date; the
 * art. 9 clock starts on later delivery. A replacement contract must be evaluated with its own date.
 * Check local rules, subsidised / special housing, contractual improvements and exceptions separately.
 *
 * BOE-A-1994-26003 arts. 2–5, 9, 9 bis, DT 8; BOE-A-2019-3108; BOE-A-2023-12203, DT 4;
 * BOE-A-2026-20823 arts. 3–4 (ratification BOE-A-2026-23755). Refer the one-day RDL 26/2026
 * transition to review rather than projecting a repealed decree. All dates use the civil calendar.
 */
internal data class Lease(
    val signedOn: LocalDate,
    val use: Use,
    val landlord: Landlord,
    val monthlyRent: BigDecimal,
    val termMonths: Int? = null,
    val availableOn: LocalDate? = null,
) {
    val startsOn: LocalDate = maxOf(signedOn, availableOn ?: signedOn)

    init {
        signedOn.checkBounds()
        availableOn?.checkBounds()
        require(termMonths == null || termMonths in 1..MAX_MONTHS)
        monthlyRent.requireAmount(positive = true)
    }

    val regime: Regime = when {
        signedOn < Lau.minimumCovered || signedOn == Lau.repealedTransition -> Regime.REVIEW
        use == Use.OUTSIDE_OR_UNCLEAR -> Regime.REVIEW
        use == Use.NON_RESIDENTIAL -> Regime.OTHER_USE
        use == Use.TEMPORARY_HOME -> temporaryRegime()
        signedOn >= Lau.reform -> Regime.HOME_2026
        signedOn >= Lau.housingLaw -> Regime.HOME_2023
        else -> Regime.HOME_2019
    }

    internal val firstTermMonths: Long get() = termMonths?.toLong() ?: MONTHS_PER_YEAR

    private fun temporaryRegime(): Regime = when {
        signedOn < Lau.reform -> Regime.OTHER_USE
        termMonths != null && termMonths in 2..MAX_TEMPORARY_MONTHS -> Regime.TEMPORARY
        else -> Regime.REVIEW
    }
}

internal object Lau {
    val minimumCovered: LocalDate = LocalDate.parse("2019-03-06")
    val housingLaw: LocalDate = LocalDate.parse("2023-05-26")
    val repealedTransition: LocalDate = LocalDate.parse("2026-10-01")
    val reform: LocalDate = LocalDate.parse("2026-10-08")
    val checkedThrough: LocalDate = LocalDate.parse("2026-12-13")
}

internal const val MONTHS_PER_YEAR = 12L
private const val INDIVIDUAL_MINIMUM = 5L
private const val CORPORATE_MINIMUM = 7L
private const val MAX_TEMPORARY_MONTHS = 12
private const val MAX_MONTHS = 1_200
private const val MAX_DIGITS = 14
private const val MIN_DATE_YEAR = 1900
private const val MAX_DATE_YEAR = 2300

internal fun LocalDate.checkBounds() {
    require(year in MIN_DATE_YEAR..MAX_DATE_YEAR)
}

internal fun BigDecimal.requireAmount(positive: Boolean = false) {
    require(scale() in 0..2 && precision() <= MAX_DIGITS)
    require(signum() >= 0 && (!positive || signum() > 0))
}

internal fun BigDecimal.euros(): BigDecimal = setScale(2, RoundingMode.HALF_UP)
