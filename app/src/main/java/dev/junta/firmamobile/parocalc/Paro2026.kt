package dev.junta.firmamobile.parocalc

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

internal sealed interface ParoResult<out T> {
    data class Estimated<T>(val value: T) : ParoResult<T>
    sealed interface Unpriced : ParoResult<Nothing>
    data class Review(val issue: ParoIssue) : Unpriced
    data class NotMet(val issue: ParoIssue) : Unpriced
}

internal enum class ParoIssue {
    EVENT, REGISTRATION, SCOPE, YEAR, DATES_OR_CALENDAR, SHORT_CONTRIBUTIONS, LATE_CLAIM, CHILDREN,
    BASES, SS_FLOOR, INCOME, HOUSEHOLD, AGE, SENIOR_HISTORY, CONTRIBUTORY_FIRST, FAMILY_REQUIRED,
}

/**
 * Qualifying event: insured legal unemployment or exhaustion of an eligible contributory award.
 * Ordinary case: initial claim, total unemployment under the general regime, no incompatible
 * work, retirement or other entitlement. No CAE, ERTE, special agrarian bases or resumptions.
 * A missing fact must not silently become permission, or a definitive refusal.
 */
internal data class SepeAccess(
    val qualifyingEvent: Boolean?,
    val registeredWithAgreement: Boolean?,
    val ordinaryCaseConfirmed: Boolean?,
)

internal data class SepeApplication(
    val filedOn: LocalDate,
    val calendar: SepeCalendar,
    val access: SepeAccess,
) {
    internal fun problem(window: FilingWindow?, birthdayClaim: Boolean = false): ParoResult.Unpriced? = when {
        access.qualifyingEvent == false -> ParoResult.NotMet(ParoIssue.EVENT)
        access.registeredWithAgreement == false -> ParoResult.NotMet(ParoIssue.REGISTRATION)
        access.qualifyingEvent == null -> ParoResult.Review(ParoIssue.EVENT)
        access.registeredWithAgreement == null -> ParoResult.Review(ParoIssue.REGISTRATION)
        access.ordinaryCaseConfirmed != true -> ParoResult.Review(ParoIssue.SCOPE)
        window == null -> ParoResult.Review(ParoIssue.DATES_OR_CALENDAR)
        filedOn < window.firstDay && !birthdayClaim -> ParoResult.Review(ParoIssue.DATES_OR_CALENDAR)
        window.startsFor(filedOn).year != SEPE_YEAR || filedOn.year != SEPE_YEAR -> ParoResult.Review(ParoIssue.YEAR)
        else -> null
    }
}

/**
 * Initial awards only. Amounts describe a 30-day month at 2026 rates, not future rate
 * guarantees or payment instructions. The statutory extra sixth applies ONLY to limits.
 * https://sepe.es/HomeSepe/prestaciones-desempleo/Cuantias-anuales.html
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a269
 */
internal object Paro2026 {
    val iprem = BigDecimal("600.00")
    val incomeLimit = (BigDecimal("1221.00") * BigDecimal("0.75")).euros()
    internal val ipremForLimits = iprem + iprem.divide(BigDecimal("6"))

    /** Only unused, non-overlapping insured days in the six-year window, not hours or lifetime totals. */
    fun durationDays(unusedDays: Int): Int {
        require(unusedDays >= 0)
        return if (unusedDays < MIN_INSURED) 0 else minOf(unusedDays, MAX_INSURED) / BAND_DAYS * AWARD_STEP
    }

    fun subsidy(claim: SubsidyClaim): ParoResult<SubsidyAward> = claim.estimate()

    fun contributory(claim: ContributoryClaim): ParoResult<ContributoryAward> = claim.estimate()
}

internal const val MIN_INSURED = 360
internal const val BAND_DAYS = 180
internal const val AWARD_STEP = 60
internal const val DAYS_PER_MONTH = 30
private const val MAX_INSURED = 2160
internal const val SEPE_YEAR = 2026
private const val MAX_DIGITS = 16
private const val CENTS = 2

internal fun BigDecimal.isAmount() = scale() in 0..CENTS && precision() <= MAX_DIGITS && signum() >= 0
internal fun BigDecimal.euros(): BigDecimal = setScale(CENTS, RoundingMode.HALF_UP)
internal fun BigDecimal.perWindow(): BigDecimal = divide(BAND_DAYS.toBigDecimal(), CENTS, RoundingMode.HALF_UP)
