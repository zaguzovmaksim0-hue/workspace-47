package dev.junta.firmamobile.puntosdgt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

enum class PointStatus { POSITIVE, ZERO_CHECK_WITH_DGT, LOSS_NOTIFIED }

enum class Observation {
    NOT_FINAL, NOT_RECORDED, RECORDING_EXPIRED, DAILY_CAP, ZERO_BALANCE, NOTHING_TO_RECOVER, COURSE_COOLDOWN
}

enum class Movement { REGISTERED_DEBIT, CLEAN_PERIOD, BONUS, PARTIAL_COURSE, NEW_PERMIT }

data class PointChange(val on: LocalDate, val before: Int, val after: Int, val reason: Movement)

/** First possible completion with a credit, assuming no other movements. */
data class PartialOption(val from: LocalDate, val gain: Int)

/**
 * Minimum administrative wait only. The exam, medical report, course and new issue are
 * separate requirements. Indicative DGT fee 2.3 for the exam only, not a fine or a quote:
 * https://sede.dgt.gob.es/es/asistentes/asistente-tasas/ (checked 2026-12-13).
 */
@ConsistentCopyVisibility
data class RecoveryWindow internal constructor(
    val notifiedOn: LocalDate,
    val repeated: Boolean,
    val months: Long
) {
    val earliestExamOn: LocalDate = notifiedOn.plusMonths(months)
    val examFeeCode: String = "2.3"
    val referenceFeeEur: BigDecimal = BigDecimal("28.87").setScale(2, RoundingMode.HALF_UP)
}

/**
 * Estimate from supplied history only. No status here authorises driving. Check the DGT
 * justificante and formal notifications; future dates assume the same rules remain in force.
 */
@ConsistentCopyVisibility
data class PointEstimate internal constructor(
    val referenceDate: LocalDate,
    val points: Int,
    val changes: List<PointChange>,
    val nextAutomatic: PointChange?,
    val partial: PartialOption?,
    val recovery: RecoveryWindow?,
    val observations: Set<Observation>
) {
    val status: PointStatus
        get() = when {
            recovery != null -> PointStatus.LOSS_NOTIFIED
            points == 0 -> PointStatus.ZERO_CHECK_WITH_DGT
            else -> PointStatus.POSITIVE
        }
}
