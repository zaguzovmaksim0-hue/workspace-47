package dev.junta.firmamobile.puntosdgt

import java.time.LocalDate

internal const val BEGINNER_POINTS = 8
internal const val ORDINARY_POINTS = 12
internal const val FIRST_BONUS_BALANCE = 14
internal const val MAX_POINTS = 15
internal const val PARTIAL_GAIN = 4
internal val fourPointRegime: LocalDate = LocalDate.parse("2024-11-04")
private val unifiedRecovery = LocalDate.parse("2022-03-21")
private const val MAX_YEAR = 9999

enum class InitialCredit { NOVICE, TWELVE, REISSUED }

/**
 * Start at a known credit milestone, not the date someone looked up their balance.
 * REISSUED means a new permit after total exhaustion, not a routine renewal.
 * Professional status must be documented and constant over the simulated period.
 */
data class PointOpening(
    val on: LocalDate,
    val credit: InitialCredit,
    val professional: Boolean = false,
    val priorPartialCourseOn: LocalDate? = null
) {
    init {
        require(on >= unifiedRecovery && on.year <= MAX_YEAR)
        require(priorPartialCourseOn == null || priorPartialCourseOn <= on)
    }

    internal fun checkReferenceDate(referenceDate: LocalDate) {
        require(referenceDate >= on && referenceDate.year <= MAX_YEAR)
    }
}

sealed interface PointEvent

/**
 * Use the legal classification in the notice, not the size of the debit. For instance, a
 * six-point phone offence does not lift the cap. A means *muy grave* speeding, not merely speeding.
 * RDL 6/2015 articles 64.4, 77 and annexes II, IV: https://www.boe.es/eli/es/rdlg/2015/10/30/6/con
 */
enum class OffenceClass {
    OTHER, ART_77_A, ART_77_C, ART_77_D, ART_77_E, ART_77_F, ART_77_G, ART_77_H, ART_77_I;

    val muyGraveUnbounded: Boolean get() = this != OTHER

    internal fun accepts(points: Int): Boolean = when (this) {
        OTHER -> points in debits
        ART_77_C -> points == ALCOHOL_LOWER || points == HIGHEST
        else -> points == HIGHEST
    }

    private companion object {
        const val ALCOHOL_LOWER = 4
        const val HIGHEST = 6
        val debits = setOf(2, 3, ALCOHOL_LOWER, HIGHEST)
    }
}

/**
 * One entry per distinct point-bearing administrative offence. Null dates are unconfirmed,
 * never a request to assume finality (firmeza) or posting from the offence date.
 */
data class PointPenalty(
    val offenceOn: LocalDate,
    val points: Int,
    val finalOn: LocalDate?,
    val recordedOn: LocalDate?,
    val category: OffenceClass = OffenceClass.OTHER
) : PointEvent {
    init {
        require(category.accepts(points))
        require(finalOn == null || finalOn >= offenceOn)
        require(recordedOn == null || (finalOn != null && recordedOn >= finalOn))
    }
}

/**
 * Successfully completed partial recovery only; not a booking, failed course or optional
 * safe-driving bonus. Earlier courses have different rules: supply a later opening instead.
 * Orden INT/914/2024 arts. 3–4 and transitional provision: https://www.boe.es/eli/es/o/2024/09/02/int914/con
 */
data class PartialCourse(val completedOn: LocalDate, val startedOn: LocalDate = completedOn) : PointEvent {
    init {
        require(startedOn in fourPointRegime..completedOn)
    }
}

/** Final loss of validity only, not the notice opening the proceedings. */
data class FinalLossNotice(val decidedOn: LocalDate, val notifiedOn: LocalDate) : PointEvent {
    init {
        require(notifiedOn >= decidedOn)
    }
}

/** Actual new licence after passing the full course and the subsequent test, not a projected date. */
data class LicenceReissued(
    val coursePassedOn: LocalDate,
    val examPassedOn: LocalDate,
    val issuedOn: LocalDate
) : PointEvent {
    init {
        require(coursePassedOn <= examPassedOn && examPassedOn <= issuedOn)
    }
}
