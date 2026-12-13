package dev.junta.firmamobile.parocalc

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * Income already assessed as countable under art. 275, not bank movements or take-home pay.
 * Members are the legally qualifying unit INCLUDING the applicant. Use one for a lone
 * applicant, null if undetermined. For two or more include the applicant in the total too.
 */
internal data class PriorIncome(
    val month: YearMonth,
    val personal: BigDecimal?,
    val members: Int?,
    val householdTotal: BigDecimal? = null,
) {
    fun personalTest(filedOn: LocalDate): Boolean? = when {
        filedOn.year != SEPE_YEAR -> null
        month != YearMonth.from(filedOn).minusMonths(1) -> null
        personal == null || !personal.isAmount() -> null
        else -> personal <= Paro2026.incomeLimit
    }

    /** Compare unrounded totals so an excess of one cent is visible even in a large family. */
    fun familyTest(): Boolean? = when {
        members == null || members < 1 || personal == null || !personal.isAmount() -> null
        members == 1 && householdTotal == null -> false
        householdTotal == null || !householdTotal.isAmount() || householdTotal < personal -> null
        members == 1 -> false.takeIf { householdTotal.compareTo(personal) == 0 }
        else -> householdTotal <= Paro2026.incomeLimit * members.toBigDecimal()
    }
}

/**
 * At the original qualifying event: effective Spanish unemployment years, and all pension
 * conditions except age (not just total years). When turning 52 later, confirm continuous
 * registration under art. 280, including the statutory interruptions and last exit rules.
 */
internal data class SeniorRecord(
    val spanishUnemploymentYears: Int?,
    val pensionConditionsExceptAge: Boolean?,
    val continuousRegistration: Boolean? = null,
)

internal sealed interface SubsidyGround {
    data class Insufficient(val employment: EmploymentEnd) : SubsidyGround

    /** Original recognized duration; not the days actually paid after late filing. */
    data class Exhausted(val lastEntitledDay: LocalDate, val awardDays: Int) : SubsidyGround
}

internal data class SubsidyClaim(
    val application: SepeApplication,
    val ground: SubsidyGround,
    val birthDate: LocalDate,
    val income: PriorIncome,
    val senior: SeniorRecord? = null,
)

internal enum class SubsidyKind { INSUFFICIENT, EXHAUSTION, AGE_52 }

internal enum class SubsidyFollowUp { NONE, QUARTERLY_RENEWAL, ANNUAL_INCOME_DECLARATION }

/**
 * Gross schedules using the 2026 IPREM. Maximum duration assumes continued eligibility.
 * AGE_52 has no fixed month count: it ends at ordinary retirement age and requires
 * personal means throughout, plus an annual declaration. No future IPREM is forecast.
 */
internal data class SubsidyAward(
    val kind: SubsidyKind,
    val window: FilingWindow,
    val startsOn: LocalDate,
    val maximumMonths: Int?,
) {
    val followUp: SubsidyFollowUp = when {
        kind == SubsidyKind.AGE_52 -> SubsidyFollowUp.ANNUAL_INCOME_DECLARATION
        maximumMonths == QUARTER -> SubsidyFollowUp.NONE
        else -> SubsidyFollowUp.QUARTERLY_RENEWAL
    }

    /** One-based day of receipt, while still entitled. This amount is not prorated by prior CTP. */
    fun monthlyGrossAt(day: Int): BigDecimal? {
        val rate = when {
            day < 1 -> null
            maximumMonths != null && day > maximumMonths * DAYS_PER_MONTH -> null
            kind == SubsidyKind.AGE_52 -> STANDARD
            day <= BAND_DAYS -> INITIAL
            day <= SECOND_END -> INTERMEDIATE
            else -> STANDARD
        }
        return rate?.let { (Paro2026.iprem * it).euros() }
    }
}

private const val QUARTER = 3
private const val SECOND_END = 360
private val INITIAL = BigDecimal("0.95")
private val INTERMEDIATE = BigDecimal("0.90")
private val STANDARD = BigDecimal("0.80")
