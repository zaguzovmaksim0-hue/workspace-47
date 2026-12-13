package dev.junta.firmamobile.exforms

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

internal enum class SexMark { H, M, X }
internal enum class CivilStatus { SINGLE, MARRIED, WIDOWED, DIVORCED, SEPARATED }
internal enum class Notices { NOT_SELECTED, ACCESS_CONFIRMED, REQUESTED_WITHOUT_CONFIRMED_ACCESS }

/** Identity document means evidence accepted for this procedure, not necessarily a passport or NIE. */
internal data class ApplicantMarks(
    val birthDate: String,
    val sex: Set<SexMark>,
    val civilStatus: Set<CivilStatus>,
    val identityDocumentPresent: Boolean,
    val xRecognised: Boolean = false,
    val notices: Notices = Notices.NOT_SELECTED,
) {
    override fun toString() = "ApplicantMarks(redacted)"
}

/** A typed transcription, preserving ambiguous selections. No OCR, document numbers or original form required. */
internal sealed interface ExRequest

internal sealed interface FeeAdvice {
    val hintEs: String
}

/**
 * Orden PJC/617/2025, annex (not the position of the radio button):
 * https://www.boe.es/buscar/act.php?id=BOE-A-2025-12056
 * https://sede.policia.gob.es/Tasa790_012/ImpresoRellenar
 * The Police form combines 4.1 and 4.6 in one option. Row hints only; never a bill or payment instruction.
 */
internal enum class PoliceItem(val annex: String, override val hintEs: String) : FeeAdvice {
    SPANISH_FAMILY("4.1", "TIE temporal de familiar de una persona española."),
    INITIAL("4.2", "Primera TIE por residencia temporal, estancia o trabajo transfronterizo."),
    RENEWED("4.3", "TIE por renovación temporal o prórroga de estancia o de trabajo transfronterizo."),
    SPECIAL("4.4", "TIE por residencia y trabajo en los supuestos de violencia o trata del apartado 4.4."),
    LONG_TERM("4.5", "TIE por residencia de larga duración o larga duración-UE."),
    EU_REGISTRATION("4.6", "Certificado de registro como residente comunitario."),
    NIE_ASSIGNMENT("5.12", "Asignación de NIE a petición propia."),
    RESIDENCE_PROOF("5.13", "Certificados o informes a petición propia. Indica cuántos necesitas."),
}

internal enum class NoSelection(override val hintEs: String) : FeeAdvice {
    STAY_AUTHORIZATION("El EX-00 pide una autorización, no una TIE. Consulta la tasa de tu trámite de estancia."),
    CHANGE_OR_CESSATION("Consulta en la oficina si el cambio o la baja implica expedir otro documento."),
    CHECK_FORM("Revisa los campos señalados antes de elegir la tasa."),
    CONSULATE("Pregunta al consulado cómo tramitar la tasa desde tu país."),
    CHECK_PERMIT("Consulta tu resolución o pregunta en la oficina qué tipo de tarjeta te corresponde."),
    DUPLICATE("Un duplicado no equivale a renovar. Consulta la tasa según la tarjeta que sustituyes."),
    PUBLIC_GUARDIAN("Comprueba la exención con la entidad pública responsable del menor."),
    WORK_AUTHORIZATION("Consulta en Extranjería si debes pagar una tasa por la autorización para trabajar."),
}

/** A review flags fields to revisit, not a decision on eligibility or a guarantee of successful filing. */
internal class ExReview(problems: Set<ExIssue>, candidate: FeeAdvice) {
    val issues: Set<ExIssue> = java.util.Collections.unmodifiableSet(problems.toSet())
    val fee: FeeAdvice = if (issues.isEmpty()) candidate else NoSelection.CHECK_FORM
}

/**
 * Ministerio de Inclusión, modelos generales, snapshot 2026-12-12:
 * https://inclusion.gob.es/es/web/migraciones/modelos-generales
 * EX-00, EX-15 and EX-17 refer to RD 1155/2024; EX-18 to RD 240/2007.
 * Checks selected fields and conditional sections only, not signatures, attachments or the legal merits.
 * The caller supplies today's civil date. No I/O, logging, payment or automatic form submission.
 */
internal object ExForms {
    fun check(request: ExRequest, person: ApplicantMarks, today: LocalDate): ExReview {
        val issues = linkedSetOf<ExIssue>()
        val birth = formDate(person.birthDate)
        issues.checkApplicant(person, birth, today)
        val fee = when (request) {
            is Ex00 -> issues.checkStay(request)
            is Ex15 -> issues.checkNie(request)
            is Ex17 -> issues.checkCard(request)
            is Ex18 -> issues.checkRegistration(request, birth, today)
        }
        return ExReview(issues, fee)
    }

    private fun MutableSet<ExIssue>.checkApplicant(person: ApplicantMarks, birth: LocalDate?, today: LocalDate) {
        if (!person.identityDocumentPresent) add(ExIssue.IDENTITY)
        if (birth == null || birth > today) add(ExIssue.BIRTH_DATE)
        if (person.sex.size != 1) add(ExIssue.SEX)
        if (SexMark.X in person.sex && !person.xRecognised) add(ExIssue.X_RECOGNITION)
        if (person.civilStatus.size != 1) add(ExIssue.CIVIL_STATUS)
        if (person.notices == Notices.REQUESTED_WITHOUT_CONFIRMED_ACCESS) add(ExIssue.CHECK_DEHU)
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val printedDate = Regex("[0-9]{2}/[0-9]{2}/[0-9]{4}")

internal fun formDate(raw: String): LocalDate? {
    if (!printedDate.matches(raw)) return null
    return try {
        LocalDate.parse(raw, dateFormat).takeIf { it.year > 0 }
    } catch (_: DateTimeParseException) {
        null
    }
}
