package dev.junta.firmamobile.exforms

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal val reviewDate: LocalDate = LocalDate.of(2026, 12, 12)
internal val applicant = ApplicantMarks(
    birthDate = "29/02/2004",
    sex = setOf(SexMark.X),
    xRecognised = true,
    civilStatus = setOf(CivilStatus.SINGLE),
    identityDocumentPresent = true,
)

internal fun review(request: ExRequest, person: ApplicantMarks = applicant) =
    ExForms.check(request, person, reviewDate)

internal fun ExReview.requires(issue: ExIssue) {
    assertTrue("$issue missing in $issues", issue in issues)
    assertEquals(NoSelection.CHECK_FORM, fee)
    assertTrue(issues.all { it.hintEs.isNotBlank() })
}

class ExIdentityTest {
    private val assignment = Ex15(
        documents = setOf(NieRequest.ASSIGNMENT),
        reasons = setOf(NieReason.PROFESSIONAL),
        reasonSpecified = true,
        offices = setOf(NieOffice.POLICE),
        situations = setOf(Situation.STAY),
        alreadyHasNie = false,
    )

    private val residence = assignment.copy(
        documents = setOf(NieRequest.CERTIFICATE),
        certificates = setOf(ResidenceProof.RESIDENT),
        situations = setOf(Situation.RESIDENCE),
        alreadyHasNie = true,
    )

    @Test
    fun nieAssignmentAndProofAreNotTheSameFee() {
        assertEquals("5.12", (review(assignment).fee as PoliceItem).annex)
        assertEquals("5.13", (review(residence).fee as PoliceItem).annex)
        val proof = residence.copy(
            certificates = setOf(ResidenceProof.NON_RESIDENT),
            situations = setOf(Situation.STAY),
            alreadyHasNie = false,
        )
        assertEquals(PoliceItem.RESIDENCE_PROOF, review(proof).fee)
        review(proof.copy(situations = setOf(Situation.RESIDENCE))).requires(ExIssue.PROOF_CONFLICT)
    }

    @Test
    fun residentCertificateDuringAStayNeverSuggestsItem513() {
        for (office in NieOffice.entries) {
            val conflict = residence.copy(offices = setOf(office), situations = setOf(Situation.STAY))
            review(conflict).requires(ExIssue.PROOF_CONFLICT)
        }
        val abroad = residence.copy(offices = setOf(NieOffice.CONSULATE), situations = emptySet())
        assertEquals(NoSelection.CONSULATE, review(abroad).fee)
    }

    @Test
    fun ex15ChecksParentAndChildMarksSeparately() {
        review(assignment.copy(documents = emptySet())).requires(ExIssue.NIE_DOCUMENT)
        review(residence.copy(documents = NieRequest.entries.toSet())).requires(ExIssue.NIE_DOCUMENT)
        review(assignment.copy(certificates = residence.certificates)).requires(ExIssue.NIE_PROOF)
        review(residence.copy(certificates = emptySet())).requires(ExIssue.NIE_PROOF)
        review(residence.copy(certificates = ResidenceProof.entries.toSet())).requires(ExIssue.NIE_PROOF)
        review(assignment.copy(offices = NieOffice.entries.toSet())).requires(ExIssue.NIE_OFFICE)
        review(assignment.copy(situations = Situation.entries.toSet())).requires(ExIssue.NIE_SITUATION)
    }

    @Test
    fun noSecondAssignmentOrSilentAssumptionAboutTheApplicantsNumber() {
        review(assignment.copy(alreadyHasNie = true)).requires(ExIssue.EXISTING_NIE)
        review(assignment.copy(alreadyHasNie = null)).requires(ExIssue.CHECK_NIE)
        review(assignment.copy(situations = residence.situations)).requires(ExIssue.CHECK_NIE)
        review(assignment.copy(reasons = emptySet())).requires(ExIssue.NIE_REASON)
        review(assignment.copy(reasonSpecified = false)).requires(ExIssue.NIE_EXPLANATION)
        review(residence.copy(reasons = setOf(NieReason.OTHER), reasonSpecified = false))
            .requires(ExIssue.NIE_EXPLANATION)
    }

    @Test
    fun consularFilingDoesNotRequireSpanishStayOrAssumeAPaymentRoute() {
        val abroad = assignment.copy(offices = setOf(NieOffice.CONSULATE), situations = emptySet())
        assertTrue(review(abroad).issues.isEmpty())
        assertEquals(NoSelection.CONSULATE, review(abroad).fee)
        review(assignment.copy(situations = emptySet())).requires(ExIssue.NIE_SITUATION)
    }

    @Test
    fun personalFieldsAndElectronicNoticeConsentCannotBeIgnoredByFeeMatching() {
        review(assignment, applicant.copy(identityDocumentPresent = false)).requires(ExIssue.IDENTITY)
        review(assignment, applicant.copy(sex = SexMark.entries.toSet())).requires(ExIssue.SEX)
        review(assignment, applicant.copy(xRecognised = false)).requires(ExIssue.X_RECOGNITION)
        review(assignment, applicant.copy(civilStatus = emptySet())).requires(ExIssue.CIVIL_STATUS)
        review(assignment, applicant.copy(notices = Notices.REQUESTED_WITHOUT_CONFIRMED_ACCESS))
            .requires(ExIssue.CHECK_DEHU)
        assertFalse(applicant.toString().contains(applicant.birthDate))
        assertFalse(review(assignment).toString().contains(applicant.birthDate))
    }

    @Test
    fun strictGregorianDatesNoNormalizationNoFutureBirthAndNoExtraText() {
        val invalid = listOf(
            "", "01/01/0000", "1/1/2010", "31/04/2026", "29/02/1900", "29/02/2026",
            "13/12/2026", " 01/01/2025", "01/01/2025\n", "01/01/+10000", "2020-01-01",
        )
        invalid.forEach { review(assignment, applicant.copy(birthDate = it)).requires(ExIssue.BIRTH_DATE) }
        val random = Random(0x15A7)
        repeat(500) {
            val year = random.nextInt(1900, 2027)
            val checked = review(assignment, applicant.copy(birthDate = "29/02/$year"))
            assertEquals(java.time.Year.isLeap(year.toLong()), checked.fee == PoliceItem.NIE_ASSIGNMENT)
        }
    }

    @Test
    fun cardAndUnderlyingPermitAreIndependentSelections() {
        val first = Ex17(setOf(CardIssue.FIRST), Permit.ORDINARY_INITIAL, Filing.POLICE_IN_PERSON)
        assertEquals("4.2", (review(first).fee as PoliceItem).annex)
        val next = first.copy(issues = setOf(CardIssue.RENEWAL), permit = Permit.ORDINARY_RENEWED)
        assertEquals("4.3", (review(next).fee as PoliceItem).annex)
        assertEquals("4.5", (review(next.copy(permit = Permit.LONG_TERM)).fee as PoliceItem).annex)
        review(first.copy(permit = Permit.ORDINARY_RENEWED)).requires(ExIssue.PERMIT_MISMATCH)
        review(next.copy(permit = Permit.ORDINARY_INITIAL)).requires(ExIssue.PERMIT_MISMATCH)
        review(first.copy(issues = CardIssue.entries.toSet())).requires(ExIssue.TIE_ISSUE)
        review(first.copy(filing = Filing.ONLINE)).requires(ExIssue.PERSONAL_TIE)
        assertEquals(NoSelection.CHECK_PERMIT, review(first.copy(permit = Permit.OTHER_OR_UNKNOWN)).fee)
    }

    @Test
    fun replacementIsNeverChargedAsRenewalAndMultipleMarksNeverChooseTheFirstOne() {
        for (permit in Permit.entries) {
            val duplicate = Ex17(setOf(CardIssue.DUPLICATE), permit, Filing.POLICE_IN_PERSON)
            assertEquals(NoSelection.DUPLICATE, review(duplicate).fee)
        }
        val random = Random(0xE17)
        repeat(512) {
            val marks = CardIssue.entries.shuffled(random).filter { random.nextBoolean() }.toSet()
            val permit = Permit.entries.random(random)
            val filing = Filing.entries.random(random)
            val request = Ex17(marks, permit, filing)
            val result = review(request)
            if (marks.size != 1) result.requires(ExIssue.TIE_ISSUE)
            if (filing != Filing.POLICE_IN_PERSON) result.requires(ExIssue.PERSONAL_TIE)
            if (result.fee is PoliceItem) {
                assertTrue(result.issues.isEmpty())
                assertFalse(CardIssue.DUPLICATE in marks)
                assertFalse(permit == Permit.OTHER_OR_UNKNOWN)
            }
            assertEquals(result.fee, review(request.copy(issues = marks.reversed().toSet())).fee)
        }
    }

    @Test
    fun specialCardsNeverUseTheOrdinaryFeeEvenOnInitialIssue() {
        val first = Ex17(setOf(CardIssue.FIRST), Permit.SPANISH_FAMILY_TEMPORARY, Filing.POLICE_IN_PERSON)
        assertEquals("4.1", (review(first).fee as PoliceItem).annex)
        val special = first.copy(permit = Permit.SPECIAL_ART_4_4)
        assertEquals("4.4", (review(special).fee as PoliceItem).annex)
        assertEquals(NoSelection.PUBLIC_GUARDIAN, review(first.copy(permit = Permit.PUBLIC_GUARDIAN)).fee)
        assertFalse(special.toString().contains(special.permit.name))
        assertFalse(assignment.toString().contains(NieReason.PROFESSIONAL.name))
    }

    @Test
    fun ex15CheckboxMasksKeepTheSameResultRegardlessOfOrder() {
        val random = Random(0xE15)
        repeat(2048) {
            val doc = NieRequest.entries.filter { random.nextBoolean() }.toSet()
            val office = NieOffice.entries.filter { random.nextBoolean() }.toSet()
            val proof = ResidenceProof.entries.filter { random.nextBoolean() }.toSet()
            val form = assignment.copy(documents = doc, offices = office, certificates = proof)
            val result = review(form)
            val reversed = review(form.copy(documents = doc.reversed().toSet(), offices = office.reversed().toSet()))
            assertEquals(result.fee, reversed.fee)
            assertEquals(result.issues, reversed.issues)
            if (result.fee is PoliceItem) {
                assertEquals(1, doc.size)
                assertEquals(1, office.size)
                assertFalse(NieOffice.CONSULATE in office)
                val isAssignment = doc.single() == NieRequest.ASSIGNMENT
                assertEquals(if (isAssignment) 0 else 1, proof.size)
                assertEquals(if (isAssignment) "5.12" else "5.13", result.fee.annex)
            }
        }
    }
}
