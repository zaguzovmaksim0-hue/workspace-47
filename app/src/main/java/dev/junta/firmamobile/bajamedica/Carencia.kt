package dev.junta.firmamobile.bajamedica

import java.time.LocalDate

enum class Coverage { GENERAL_ACTIVE, OTHER_OR_UNKNOWN }

/** The insurer and regulatory base are those applicable to this spell, not copied from an earlier one. */
class Employee(
    val coverage: Coverage,
    val contributions: Contributions = Contributions(),
    val insurer: Payer = Payer.INSS_OR_MUTUA
) {
    init {
        require(insurer.isInsurer)
    }
}

/** A birth or competing pregnancy-risk benefit requires separate assessment, not two payments. */
class Gestation(
    val firstDayOfWeek39: LocalDate,
    val priorRiskBenefitActive: Boolean,
    val birthOn: LocalDate? = null
) {
    internal fun covers(baja: Baja): Boolean =
        !priorRiskBenefitActive && baja.from >= firstDayOfWeek39 && (birthOn == null || baja.through < birthOn)
}

/** Accredited, non-duplicated days for the applicable qualifying event. A missing record is not zero. */
class Contributions(
    val lastFive: Int? = null,
    val lastSeven: Int? = null,
    val lifetime: Int? = null,
    val ageAtBaja: Int? = null
) {
    init {
        require(lastFive == null || lastFive in 0..FIVE_YEAR_DAYS)
        require(lastSeven == null || lastSeven in 0..SEVEN_YEAR_DAYS)
        require(lifetime == null || lifetime >= 0)
        require(ageAtBaja == null || ageAtBaja in 0..MAX_AGE)
        val knownDays = listOfNotNull(lastFive, lastSeven, lifetime)
        require(knownDays == knownDays.sorted())
    }

    internal fun requirement(cause: Cause): Carencia = when {
        cause == Cause.COMMON_ILLNESS -> Carencia.ILLNESS
        cause != Cause.WEEK_39 -> Carencia.EXEMPT
        ageAtBaja == null -> Carencia.AGE_REQUIRED
        ageAtBaja < FIRST_AGE -> Carencia.EXEMPT
        ageAtBaja < SECOND_AGE -> Carencia.AGE_21_TO_25
        else -> Carencia.AGE_26_PLUS
    }
}

internal enum class Evidence { MET, MISSING, INSUFFICIENT }

/** LGSS arts. 172 and 178.1: week 39, unlike the other LO 1/2023 cases, has an age test at baja. */
enum class Carencia {
    EXEMPT,
    ILLNESS,
    AGE_21_TO_25,
    AGE_26_PLUS,
    AGE_REQUIRED;

    internal fun evaluate(record: Contributions): Evidence = when (this) {
        EXEMPT -> Evidence.MET
        AGE_REQUIRED -> Evidence.MISSING
        ILLNESS -> when {
            (record.lastSeven ?: record.lifetime ?: ILLNESS_DAYS) < ILLNESS_DAYS -> Evidence.INSUFFICIENT
            record.lastFive == null -> Evidence.MISSING
            record.lastFive >= ILLNESS_DAYS -> Evidence.MET
            else -> Evidence.INSUFFICIENT
        }
        AGE_21_TO_25 -> record.alternative(YOUNGER_DAYS, YOUNGER_LIFETIME)
        AGE_26_PLUS -> record.alternative(OLDER_DAYS, OLDER_LIFETIME)
    }

    private fun Contributions.alternative(recent: Int, career: Int): Evidence = when {
        (lastSeven ?: lastFive ?: 0) >= recent -> Evidence.MET
        (lifetime ?: 0) >= career -> Evidence.MET
        lifetime != null && lifetime < recent -> Evidence.INSUFFICIENT
        lastSeven == null || lifetime == null -> Evidence.MISSING
        else -> Evidence.INSUFFICIENT
    }
}

private const val FIRST_AGE = 21
private const val SECOND_AGE = 26
private const val MAX_AGE = 130
private const val FIVE_YEAR_DAYS = 1827
private const val SEVEN_YEAR_DAYS = 2557
private const val ILLNESS_DAYS = 180
private const val YOUNGER_DAYS = 90
private const val YOUNGER_LIFETIME = 180
private const val OLDER_DAYS = 180
private const val OLDER_LIFETIME = 360
