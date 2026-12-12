package dev.junta.firmamobile.apostilla

import java.time.LocalDate

/** Dates on the underlying original, not its translation, apostille, legalisation or later copy. */
internal sealed interface DocumentDates {
    data object Unchecked : DocumentDates

    /** The paper has been checked and does not specify any duration or expiry date. */
    data class NoExpiry(val issued: LocalDate) : DocumentDates

    data class Printed(val issued: LocalDate, val through: LocalDate) : DocumentDates
}

internal enum class ValidityBasis { PRINTED, NATIONALITY_RECORD, UNKNOWN, INCONSISTENT }
internal enum class Timing { BEFORE_LIMIT, AT_LIMIT, AFTER_LIMIT, UNKNOWN }

/** A factual time comparison, not acceptance. No automatic weekend/holiday extension. */
internal data class Validity(val basis: ValidityBasis, val limit: LocalDate?, val timing: Timing)

private const val NATIONALITY_RECORD_MONTHS = 6L
private val inconsistent = Validity(ValidityBasis.INCONSISTENT, null, Timing.UNKNOWN)
private val unknown = Validity(ValidityBasis.UNKNOWN, null, Timing.UNKNOWN)

/**
 * Orden JUS/1625/2016, annex §4 https://www.boe.es/eli/es/o/2016/09/30/jus1625/con
 * Código Civil art. 5 https://www.boe.es/buscar/act.php?id=BOE-A-1889-4763#a5
 * No 90-day assumption for civil certificates or diplomas. Explicit dates can still be
 * compared outside the policy snapshot but are not a guarantee of procedural freshness.
 */
internal fun documentValidity(doc: DocumentForSpain, on: LocalDate): Validity = when (val dates = doc.dates) {
    DocumentDates.Unchecked -> unknown
    is DocumentDates.Printed -> when {
        dates.issued.year < 1 || dates.issued > on || dates.through < dates.issued -> inconsistent
        else -> compare(ValidityBasis.PRINTED, dates.through, on)
    }
    is DocumentDates.NoExpiry -> when {
        dates.issued.year < 1 || dates.issued > on -> inconsistent
        on.year != DOCUMENT_RULES_REVIEWED.year || !isNationalityRecord(doc) -> unknown
        else -> compare(
            ValidityBasis.NATIONALITY_RECORD,
            dates.issued.plusMonths(NATIONALITY_RECORD_MONTHS),
            on,
        )
    }
}

private fun isNationalityRecord(doc: DocumentForSpain): Boolean =
    doc.procedure == Procedure.NATIONALITY_BY_RESIDENCE &&
        doc.subject in setOf(Subject.NO_CRIMINAL_RECORD, Subject.CRIMINAL_HISTORY) &&
        doc.form in setOf(DocumentForm.PUBLIC_ORIGINAL, DocumentForm.CERTIFIED_COPY, DocumentForm.CONSULAR)

private fun compare(basis: ValidityBasis, limit: LocalDate, on: LocalDate): Validity {
    val timing = when {
        on < limit -> Timing.BEFORE_LIMIT
        on == limit -> Timing.AT_LIMIT
        else -> Timing.AFTER_LIMIT
    }
    return Validity(basis, limit, timing)
}
