package dev.junta.firmamobile.exforms

internal enum class StayRequest { INITIAL, EXTENSION, WORK }
internal enum class Training { LANGUAGE_ASSISTANT, LANGUAGES, HEALTH_EXAM, TECHNICAL, PROFESSIONAL_CERTIFICATE }
internal enum class HigherRoute { REGULAR_IN_SPAIN, INSTITUTION }
internal enum class WorkRoute { EMPLOYEE, SELF_EMPLOYED }
internal enum class StudyFormat { IN_PERSON, HYBRID }

internal enum class StayGround {
    HIGHER, SECONDARY, PUPIL_MOBILITY, VOLUNTEER, TRAINING, MEDICAL_SPECIALISATION,
    MOBILITY_WITH_PROGRAMME, MOBILITY_WITHOUT_PROGRAMME, ANDORRA,
    FAMILY_HIGHER, FAMILY_MEDICAL, FAMILY_ANDORRA, CHILD_BORN_IN_SPAIN,
}

/** Only tick universityPlanConfirmed for a university course with an explicitly verified study plan. */
internal data class Programme(
    val start: String,
    val end: String,
    val formats: Set<StudyFormat>,
    val centreIdentified: Boolean,
    val inPersonPercent: Int? = null,
    val universityPlanConfirmed: Boolean = false,
)

/** EX-00 sections 2–5, 8. The grounds are the child marks under INICIAL, not course history. */
internal data class Ex00(
    val requests: Set<StayRequest>,
    val grounds: Set<StayGround> = emptySet(),
    val training: Set<Training> = emptySet(),
    val higherRoutes: Set<HigherRoute> = emptySet(),
    val programme: Programme? = null,
    val work: Set<WorkRoute> = emptySet(),
    val employerIdentified: Boolean = false,
    val relativeIdentified: Boolean = false,
    val onlineExtension: Boolean = false,
) : ExRequest {
    override fun toString() = "Ex00(redacted)"
}

private val relatives = setOf(
    StayGround.FAMILY_HIGHER, StayGround.FAMILY_MEDICAL, StayGround.FAMILY_ANDORRA, StayGround.CHILD_BORN_IN_SPAIN,
)
private val courseGrounds = setOf(StayGround.HIGHER, StayGround.SECONDARY, StayGround.TRAINING)

// RD 1155/2024 arts. 52, 55.4 and 57. An extension of a *long* stay isn't the 012 short-stay extension.
internal fun MutableSet<ExIssue>.checkStay(form: Ex00): FeeAdvice {
    val request = form.requests.singleOrNull()
    if (request == null) add(ExIssue.STAY_REQUEST)
    if (request == StayRequest.EXTENSION && !form.onlineExtension) add(ExIssue.ELECTRONIC_EXTENSION)
    if (!form.work.matches(request == StayRequest.WORK)) add(ExIssue.WORK_ROUTE)
    if ((WorkRoute.EMPLOYEE in form.work) != form.employerIdentified) add(ExIssue.EMPLOYER)
    if (!form.grounds.matches(request == StayRequest.INITIAL)) add(ExIssue.STAY_GROUND)
    val ground = form.grounds.singleOrNull()
    if (!form.training.matches(ground == StayGround.TRAINING)) add(ExIssue.TRAINING)
    if (!form.higherRoutes.matches(ground == StayGround.HIGHER)) add(ExIssue.HIGHER_ROUTE)
    if (request != StayRequest.EXTENSION && (ground in relatives) != form.relativeIdentified) {
        add(ExIssue.STUDENT_RELATION)
    }
    checkProgrammeSection(form, request, ground)
    return if (request == StayRequest.WORK) NoSelection.WORK_AUTHORIZATION else NoSelection.STAY_AUTHORIZATION
}

// EX-00 §8: flag leftover study fields after a route change, not the applicant's eligibility to work.
private fun MutableSet<ExIssue>.checkProgrammeSection(form: Ex00, request: StayRequest?, ground: StayGround?) {
    val programme = form.programme
    val relative = ground in relatives || (request == StayRequest.EXTENSION && form.relativeIdentified)
    when {
        programme == null -> if (ground in courseGrounds) add(ExIssue.PROGRAMME)
        request == StayRequest.WORK || relative -> add(ExIssue.UNEXPECTED_PROGRAMME)
        else -> checkProgramme(programme, ground, form.training.singleOrNull())
    }
}

private fun Set<*>.matches(required: Boolean) = if (required) size == 1 else isEmpty()

private const val MINIMUM_IN_PERSON = 50
private const val ALL_IN_PERSON = 100

private fun MutableSet<ExIssue>.checkProgramme(programme: Programme, ground: StayGround?, training: Training?) {
    if (!programme.centreIdentified) add(ExIssue.CENTRE)
    val start = formDate(programme.start)
    val end = formDate(programme.end)
    if (start == null || end == null || start > end) add(ExIssue.STUDY_DATES)
    val percent = programme.inPersonPercent
    val university = ground == StayGround.HIGHER && programme.universityPlanConfirmed
    when (programme.formats.singleOrNull()) {
        null -> add(ExIssue.STUDY_FORMAT)
        StudyFormat.IN_PERSON -> if (percent != null && percent != ALL_IN_PERSON) add(ExIssue.STUDY_FORMAT)
        StudyFormat.HYBRID -> checkHybrid(university, training, percent)
    }
}

private fun MutableSet<ExIssue>.checkHybrid(university: Boolean, training: Training?, percent: Int?) {
    when {
        training == Training.LANGUAGES -> add(ExIssue.LANGUAGE_IN_PERSON)
        university && percent != null && percent !in 0..ALL_IN_PERSON -> add(ExIssue.HYBRID)
        !university && (percent == null || percent !in MINIMUM_IN_PERSON..ALL_IN_PERSON) -> add(ExIssue.HYBRID)
    }
}
