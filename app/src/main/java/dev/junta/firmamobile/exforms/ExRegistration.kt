package dev.junta.firmamobile.exforms

import java.time.LocalDate

internal enum class Registration { TEMPORARY, PERMANENT, MODIFY, CESSATION }

/** The EX-18 §4 checkboxes in printed order. Do not infer citizenship from the sponsoring relative. */
internal enum class RegistrationGround(val parent: Registration) {
    EMPLOYEE(Registration.TEMPORARY),
    SELF_EMPLOYED(Registration.TEMPORARY),
    SELF_SUFFICIENT(Registration.TEMPORARY),
    STUDENT(Registration.TEMPORARY),
    UNION_RELATIVE(Registration.TEMPORARY),
    FIVE_YEARS(Registration.PERMANENT),
    RETIRED_RESIDENCE(Registration.PERMANENT),
    RETIRED_SPANISH_PARTNER(Registration.PERMANENT),
    RETIRED_FORMER_SPANISH_PARTNER(Registration.PERMANENT),
    EARLY_RETIREMENT_RESIDENCE(Registration.PERMANENT),
    EARLY_RETIREMENT_SPANISH_PARTNER(Registration.PERMANENT),
    EARLY_RETIREMENT_FORMER_SPANISH_PARTNER(Registration.PERMANENT),
    INCAPACITY_RESIDENCE(Registration.PERMANENT),
    OCCUPATIONAL_INCAPACITY(Registration.PERMANENT),
    INCAPACITY_SPANISH_PARTNER(Registration.PERMANENT),
    INCAPACITY_FORMER_SPANISH_PARTNER(Registration.PERMANENT),
    CROSS_BORDER(Registration.PERMANENT),
    OTHER_PERMANENT(Registration.PERMANENT),
    PERSONAL_DATA(Registration.MODIFY),
    ADDRESS(Registration.MODIFY),
    IDENTITY_DOCUMENT(Registration.MODIFY),
    OTHER_CHANGE(Registration.MODIFY),
    CAUSE(Registration.CESSATION),
}

internal data class Ex18(
    val requests: Set<Registration>,
    val grounds: Set<RegistrationGround>,
    val unionEeaSwissConfirmed: Boolean,
    val declarationChecked: Boolean,
    val startDate: String,
    val accompanyingRelatives: Int?,
    val sponsorIdentified: Boolean = false,
    val relationshipSpecified: Boolean = false,
    val detailsSpecified: Boolean = false,
) : ExRequest {
    override fun toString() = "Ex18(redacted)"
}

private val specify = setOf(
    RegistrationGround.OTHER_PERMANENT, RegistrationGround.OTHER_CHANGE, RegistrationGround.CAUSE,
)

// RD 240/2007 arts. 7, 10, 14: https://www.boe.es/buscar/act.php?id=BOE-A-2007-4184
internal fun MutableSet<ExIssue>.checkRegistration(form: Ex18, birth: LocalDate?, today: LocalDate): FeeAdvice {
    val request = form.requests.singleOrNull()
    if (request == null) add(ExIssue.REGISTRATION)
    if (!form.unionEeaSwissConfirmed) add(ExIssue.CITIZENSHIP)
    if (!form.declarationChecked) add(ExIssue.DECLARATION)
    if (form.grounds.isEmpty() || form.grounds.any { it.parent != request }) add(ExIssue.REGISTRATION_GROUND)
    if (request != Registration.MODIFY && form.grounds.size > 1) add(ExIssue.REGISTRATION_GROUND)
    if (form.grounds.any { it in specify } && !form.detailsSpecified) add(ExIssue.SPECIFY)
    checkFamily(form)
    checkResidenceStart(form, birth, today)
    return when (request) {
        Registration.TEMPORARY, Registration.PERMANENT -> PoliceItem.EU_REGISTRATION
        Registration.MODIFY, Registration.CESSATION -> NoSelection.CHANGE_OR_CESSATION
        null -> NoSelection.CHECK_FORM
    }
}

private fun MutableSet<ExIssue>.checkFamily(form: Ex18) {
    val relative = RegistrationGround.UNION_RELATIVE in form.grounds
    if (relative != form.sponsorIdentified || relative != form.relationshipSpecified) add(ExIssue.SPONSOR)
    if (form.accompanyingRelatives == null || form.accompanyingRelatives < 0) add(ExIssue.RELATIVES)
}

private const val CONTINUOUS_YEARS = 5L

private fun MutableSet<ExIssue>.checkResidenceStart(form: Ex18, birth: LocalDate?, today: LocalDate) {
    val start = formDate(form.startDate)
    val earliest = birth ?: LocalDate.MIN
    if (start == null || start !in earliest..today) {
        add(ExIssue.REGISTRATION_DATE)
    } else if (RegistrationGround.FIVE_YEARS in form.grounds && start.plusYears(CONTINUOUS_YEARS) > today) {
        // Only a contradiction, not proof of uninterrupted legal residence or a rule for the other grounds.
        add(ExIssue.FIVE_YEARS)
    }
}
