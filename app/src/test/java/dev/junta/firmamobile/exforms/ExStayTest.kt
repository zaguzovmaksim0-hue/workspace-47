package dev.junta.firmamobile.exforms

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExStayTest {
    private val programme = Programme(
        start = "01/12/2026",
        end = "01/07/2027",
        formats = setOf(StudyFormat.HYBRID),
        inPersonPercent = 50,
        centreIdentified = true,
    )
    private val initial = Ex00(
        requests = setOf(StayRequest.INITIAL),
        grounds = setOf(StayGround.TRAINING),
        training = setOf(Training.PROFESSIONAL_CERTIFICATE),
        programme = programme,
    )

    @Test
    fun longStayNeverMatchesShortVisitExtensionOrATie() {
        val extension = Ex00(setOf(StayRequest.EXTENSION), onlineExtension = true)
        for (form in listOf(initial, extension)) {
            assertTrue(review(form).issues.isEmpty())
            assertEquals(NoSelection.STAY_AUTHORIZATION, review(form).fee)
        }
        review(extension.copy(onlineExtension = false)).requires(ExIssue.ELECTRONIC_EXTENSION)
        review(extension.copy(grounds = initial.grounds)).requires(ExIssue.STAY_GROUND)
        review(initial.copy(requests = StayRequest.entries.toSet())).requires(ExIssue.STAY_REQUEST)
        review(initial.copy(grounds = emptySet())).requires(ExIssue.STAY_GROUND)
        review(initial.copy(training = Training.entries.toSet())).requires(ExIssue.TRAINING)
        review(initial.copy(grounds = setOf(StayGround.VOLUNTEER))).requires(ExIssue.TRAINING)
    }

    @Test
    fun programmeDatesAndAttendanceCannotSilentlyChange() {
        fun check(course: Programme) = review(initial.copy(programme = course))
        check(programme.copy(end = "31/02/2027")).requires(ExIssue.STUDY_DATES)
        check(programme.copy(start = "02/07/2027")).requires(ExIssue.STUDY_DATES)
        check(programme.copy(formats = StudyFormat.entries.toSet())).requires(ExIssue.STUDY_FORMAT)
        check(programme.copy(centreIdentified = false)).requires(ExIssue.CENTRE)
        review(initial.copy(programme = null)).requires(ExIssue.PROGRAMME)
        review(initial.copy(training = setOf(Training.LANGUAGES))).requires(ExIssue.LANGUAGE_IN_PERSON)
        val inPerson = programme.copy(formats = setOf(StudyFormat.IN_PERSON), inPersonPercent = null)
        assertTrue(review(initial.copy(training = setOf(Training.LANGUAGES), programme = inPerson)).issues.isEmpty())
    }

    @Test
    fun universityAndNonUniversityProgrammesHaveDifferentHybridRules() {
        val higher = initial.copy(
            grounds = setOf(StayGround.HIGHER),
            higherRoutes = setOf(HigherRoute.INSTITUTION),
            training = emptySet(),
        )
        review(higher.copy(higherRoutes = emptySet())).requires(ExIssue.HIGHER_ROUTE)
        val random = Random(0x5201)
        repeat(500) {
            val percent = random.nextInt(-10, 111)
            val course = programme.copy(inPersonPercent = percent)
            val ordinary = review(higher.copy(programme = course))
            assertEquals(percent in 50..100, ordinary.issues.isEmpty())
            val university = course.copy(universityPlanConfirmed = true)
            assertEquals(percent in 0..100, review(higher.copy(programme = university)).issues.isEmpty())
            if (percent < 50) review(initial.copy(programme = university)).requires(ExIssue.HYBRID)
        }
    }

    @Test
    fun familyAndEmployeeSectionsAreConditional() {
        val family = Ex00(setOf(StayRequest.INITIAL), grounds = setOf(StayGround.FAMILY_HIGHER))
        review(family).requires(ExIssue.STUDENT_RELATION)
        assertTrue(review(family.copy(relativeIdentified = true)).issues.isEmpty())
        val work = Ex00(setOf(StayRequest.WORK), work = setOf(WorkRoute.EMPLOYEE))
        review(work).requires(ExIssue.EMPLOYER)
        assertTrue(review(work.copy(employerIdentified = true)).issues.isEmpty())
        val self = work.copy(work = setOf(WorkRoute.SELF_EMPLOYED))
        assertTrue(review(self).issues.isEmpty())
        review(self.copy(employerIdentified = true)).requires(ExIssue.EMPLOYER)
        review(work.copy(work = WorkRoute.entries.toSet())).requires(ExIssue.WORK_ROUTE)
        review(initial.copy(work = work.work)).requires(ExIssue.WORK_ROUTE)
    }

    private fun workRequest(route: WorkRoute) = Ex00(
        requests = setOf(StayRequest.WORK),
        work = setOf(route),
        employerIdentified = route == WorkRoute.EMPLOYEE,
    )

    @Test
    fun workRequestsRejectLeftoverProgrammesEvenWithValidDates() {
        for (route in WorkRoute.entries) {
            val stale = workRequest(route).copy(programme = programme)
            review(stale).requires(ExIssue.UNEXPECTED_PROGRAMME)
            val malformed = stale.copy(programme = programme.copy(start = "", centreIdentified = false))
            assertEquals(setOf(ExIssue.UNEXPECTED_PROGRAMME), review(malformed).issues)
        }
    }

    @Test
    fun familyRequestsRejectLeftoverProgrammesWithoutBlockingStudyExtensions() {
        val grounds = listOf(
            StayGround.FAMILY_HIGHER, StayGround.FAMILY_MEDICAL,
            StayGround.FAMILY_ANDORRA, StayGround.CHILD_BORN_IN_SPAIN,
        )
        for (ground in grounds) {
            val family = Ex00(setOf(StayRequest.INITIAL), grounds = setOf(ground), relativeIdentified = true)
            assertEquals(NoSelection.STAY_AUTHORIZATION, review(family).fee)
            review(family.copy(programme = programme)).requires(ExIssue.UNEXPECTED_PROGRAMME)
        }
        val extension = Ex00(setOf(StayRequest.EXTENSION), onlineExtension = true, programme = programme)
        assertEquals(NoSelection.STAY_AUTHORIZATION, review(extension).fee)
        review(extension.copy(relativeIdentified = true)).requires(ExIssue.UNEXPECTED_PROGRAMME)
    }

    @Test
    fun workAdviceRefersToPermissionToWorkNotAStayFee() {
        for (route in WorkRoute.entries) {
            val result = review(workRequest(route))
            assertTrue(result.issues.isEmpty())
            assertEquals(NoSelection.WORK_AUTHORIZATION, result.fee)
            assertTrue(result.fee.hintEs.contains("trabajar"))
            assertTrue("estancia" !in result.fee.hintEs)
        }
    }

    @Test
    fun staleCourseHoursAndStaleSubtypesCannotPassAFreshSelection() {
        review(initial.copy(programme = programme.copy(inPersonPercent = null))).requires(ExIssue.HYBRID)
        review(initial.copy(programme = programme.copy(inPersonPercent = 49))).requires(ExIssue.HYBRID)
        val inPerson = programme.copy(formats = setOf(StudyFormat.IN_PERSON))
        review(initial.copy(programme = inPerson)).requires(ExIssue.STUDY_FORMAT)
        val switched = initial.copy(grounds = setOf(StayGround.HIGHER), higherRoutes = setOf(HigherRoute.INSTITUTION))
        review(switched).requires(ExIssue.TRAINING)
        val self = Ex00(setOf(StayRequest.WORK), work = setOf(WorkRoute.SELF_EMPLOYED))
        for (fields in listOf(initial, self)) {
            review(fields.copy(relativeIdentified = true)).requires(ExIssue.STUDENT_RELATION)
        }
    }
}
