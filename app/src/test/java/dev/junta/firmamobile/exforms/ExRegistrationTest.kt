package dev.junta.firmamobile.exforms

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExRegistrationTest {
    private val worker = Ex18(
        requests = setOf(Registration.TEMPORARY),
        grounds = setOf(RegistrationGround.EMPLOYEE),
        unionEeaSwissConfirmed = true,
        declarationChecked = true,
        startDate = "01/07/2026",
        accompanyingRelatives = 0,
    )

    @Test
    fun registrationCertificateIsNotAnEx15Certificate() {
        assertEquals("4.6", (review(worker).fee as PoliceItem).annex)
        val residence = worker.copy(
            requests = setOf(Registration.PERMANENT),
            grounds = setOf(RegistrationGround.FIVE_YEARS),
            startDate = "01/07/2018",
        )
        assertEquals(PoliceItem.EU_REGISTRATION, review(residence).fee)
        review(worker.copy(requests = residence.requests)).requires(ExIssue.REGISTRATION_GROUND)
        review(worker.copy(requests = worker.requests + residence.requests)).requires(ExIssue.REGISTRATION)
        review(worker.copy(grounds = emptySet())).requires(ExIssue.REGISTRATION_GROUND)
        review(worker.copy(unionEeaSwissConfirmed = false)).requires(ExIssue.CITIZENSHIP)
        review(worker.copy(declarationChecked = false)).requires(ExIssue.DECLARATION)
        review(worker.copy(startDate = "31/11/2026")).requires(ExIssue.REGISTRATION_DATE)
        review(worker.copy(accompanyingRelatives = -1)).requires(ExIssue.RELATIVES)
    }

    @Test
    fun unionRelativeRequiresBothReferenceAndRelationship() {
        val family = worker.copy(grounds = setOf(RegistrationGround.UNION_RELATIVE))
        review(family).requires(ExIssue.SPONSOR)
        review(family.copy(sponsorIdentified = true)).requires(ExIssue.SPONSOR)
        review(family.copy(relationshipSpecified = true)).requires(ExIssue.SPONSOR)
        val complete = family.copy(sponsorIdentified = true, relationshipSpecified = true)
        assertEquals(PoliceItem.EU_REGISTRATION, review(complete).fee)
        review(complete.copy(grounds = worker.grounds)).requires(ExIssue.SPONSOR)
    }

    @Test
    fun changesAndCessationNeverAssumeNewIssuance() {
        val change = worker.copy(requests = setOf(Registration.MODIFY), grounds = setOf(RegistrationGround.ADDRESS))
        assertEquals(NoSelection.CHANGE_OR_CESSATION, review(change).fee)
        val other = change.copy(grounds = setOf(RegistrationGround.OTHER_CHANGE))
        review(other).requires(ExIssue.SPECIFY)
        val end = worker.copy(requests = setOf(Registration.CESSATION), grounds = setOf(RegistrationGround.CAUSE))
        review(end).requires(ExIssue.SPECIFY)
        assertEquals(NoSelection.CHANGE_OR_CESSATION, review(end.copy(detailsSpecified = true)).fee)
    }

    @Test
    fun mismatchOrStaleMultiSelectionDoesNotResolveToAPaidHeading() {
        val seed = Random(0xE18)
        repeat(1024) {
            val requests = Registration.entries.shuffled(seed).take(seed.nextInt(5)).toSet()
            val grounds = RegistrationGround.entries.shuffled(seed).take(seed.nextInt(6)).toSet()
            val form = worker.copy(requests = requests, grounds = grounds)
            val result = review(form)
            if (requests.size != 1) result.requires(ExIssue.REGISTRATION)
            if (requests.size == 1 && grounds.any { it.parent !in requests }) {
                result.requires(ExIssue.REGISTRATION_GROUND)
            }
            if (result.fee is PoliceItem) {
                assertEquals(PoliceItem.EU_REGISTRATION, result.fee)
                assertEquals(requests.single(), grounds.single().parent)
                assertTrue(requests.single() in setOf(Registration.TEMPORARY, Registration.PERMANENT))
            }
            assertEquals(result.issues, review(form.copy(grounds = grounds.reversed().toSet())).issues)
        }
    }

    @Test
    fun fiveYearCheckboxUsesCalendarDatesAndDoesNotBlockSeparateGrounds() {
        val permanent = worker.copy(
            requests = setOf(Registration.PERMANENT),
            grounds = setOf(RegistrationGround.FIVE_YEARS),
            startDate = "12/12/2021",
        )
        assertTrue(review(permanent).issues.isEmpty())
        val short = permanent.copy(startDate = "13/12/2021")
        review(short).requires(ExIssue.FIVE_YEARS)
        assertTrue(review(short.copy(grounds = setOf(RegistrationGround.OCCUPATIONAL_INCAPACITY))).issues.isEmpty())
        review(permanent.copy(startDate = "01/01/1980")).requires(ExIssue.REGISTRATION_DATE)
    }
}
