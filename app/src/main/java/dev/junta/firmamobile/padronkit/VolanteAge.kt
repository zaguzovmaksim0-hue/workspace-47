package dev.junta.firmamobile.padronkit

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Specific uses of a paper volante. These windows are not periods of legal residence or eligibility tests. */
internal enum class VolantePurpose(val source: PadronSource, val scopeEs: String) {
    UNKNOWN(PadronSource.VOLANTE, "Comprueba qué documento y qué antigüedad pide el trámite. No hay un plazo único."),
    CERTIFICATE_ONLY(PadronSource.NATIONAL, "Si te exigen un certificado, el volante no lo sustituye."),
    MADRID_TSI_SOCIAL_SECURITY(
        PadronSource.TSI,
        "Tarjeta sanitaria de la Comunidad de Madrid para afiliados y beneficiarios de la Seguridad Social: " +
            "90 días. En Madrid capital puedes autorizar la consulta. No aplicar a DASE ni DASPI.",
    ),
    FIRST_DNI_IN_SPAIN(
        PadronSource.DNI,
        "Primer DNI con domicilio en España: si debes aportar el volante, la antelación máxima es de tres meses. " +
            "Si el día de la cita no existe en el mes de emisión, confirma el límite con la oficina.",
    ),
}

internal enum class VolanteStatus {
    CHECK_REQUIREMENT,
    CHECK_MONTH_END,
    NEED_CERTIFICATE,
    MISSING_ISSUE,
    FUTURE_ISSUE,
    INVALID_DATE,
    WITHIN_WINDOW,
    OLDER_THAN_REQUESTED,
}

internal data class VolanteAssessment(
    val purpose: VolantePurpose,
    val status: VolanteStatus,
    val ageInDays: Long?,
    val earliestIssue: LocalDate?,
)

/**
 * Evaluate only the date of issue against the intended presentation date, both municipal calendar dates.
 * The lower bound is inclusive. Count backwards from the appointment (RD 255/2025 art. 6.2.d.2º),
 * not forwards from an issue date that may be the last day of February. No automatic clock or expiry.
 */
internal fun assessVolante(
    issuedOn: LocalDate?,
    presentedOn: LocalDate,
    purpose: VolantePurpose = VolantePurpose.UNKNOWN,
): VolanteAssessment {
    val problem = when {
        presentedOn.year !in PADRON_DOCUMENT_YEARS -> VolanteStatus.INVALID_DATE
        issuedOn == null -> VolanteStatus.MISSING_ISSUE
        issuedOn.year !in PADRON_DOCUMENT_YEARS -> VolanteStatus.INVALID_DATE
        issuedOn > presentedOn -> VolanteStatus.FUTURE_ISSUE
        else -> null
    }
    if (problem != null) return VolanteAssessment(purpose, problem, null, null)
    return compareIssueDate(requireNotNull(issuedOn), presentedOn, purpose)
}

private fun compareIssueDate(date: LocalDate, presentedOn: LocalDate, purpose: VolantePurpose): VolanteAssessment {
    val earliest = when (purpose) {
        VolantePurpose.MADRID_TSI_SOCIAL_SECURITY -> presentedOn.minusDays(MADRID_DAYS)
        VolantePurpose.FIRST_DNI_IN_SPAIN -> presentedOn.minusMonths(DNI_MONTHS)
        VolantePurpose.UNKNOWN, VolantePurpose.CERTIFICATE_ONLY -> null
    }
    // 28 Feb + 3 months != 29 May, even though 29 May - 3 months = 28 Feb.
    // Avoid promising acceptance when forward and backward counting disagree.
    val status = when {
        purpose == VolantePurpose.CERTIFICATE_ONLY -> VolanteStatus.NEED_CERTIFICATE
        earliest == null -> VolanteStatus.CHECK_REQUIREMENT
        date < earliest -> VolanteStatus.OLDER_THAN_REQUESTED
        purpose == VolantePurpose.FIRST_DNI_IN_SPAIN && date == earliest && date.plusMonths(DNI_MONTHS) < presentedOn ->
            VolanteStatus.CHECK_MONTH_END
        else -> VolanteStatus.WITHIN_WINDOW
    }
    val threshold = earliest.takeUnless { status == VolanteStatus.CHECK_MONTH_END }
    return VolanteAssessment(purpose, status, ChronoUnit.DAYS.between(date, presentedOn), threshold)
}

private const val MADRID_DAYS = 90L
private const val DNI_MONTHS = 3L
private const val FIRST_FOUR_DIGIT_YEAR = 1000
private const val LAST_FOUR_DIGIT_YEAR = 9999
internal val PADRON_DOCUMENT_YEARS = FIRST_FOUR_DIGIT_YEAR..LAST_FOUR_DIGIT_YEAR
