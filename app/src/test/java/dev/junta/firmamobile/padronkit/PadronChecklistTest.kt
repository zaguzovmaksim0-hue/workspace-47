package dev.junta.firmamobile.padronkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PadronChecklistTest {
    @Test
    fun ownerAndWholeHomeTenantNeedDifferentProof() {
        val owner = padronChecklist(Housing.OWNER, Residents.NONE)
        val tenant = padronChecklist(Housing.HOME_TENANT, Residents.NONE)
        assertTrue(PadronStep.PROPERTY in owner)
        assertFalse(PadronStep.LEASE_AND_RECEIPT in owner)
        assertTrue(PadronStep.LEASE_AND_RECEIPT in tenant)
        assertFalse(PadronStep.PROPERTY in tenant)
        assertTrue(PadronStep.CHECK_LOCAL_FORM in tenant)
        assertTrue(PadronStep.ALTERNATIVE_EVIDENCE in tenant)
        assertFalse(tenant.any { it.source == PadronSource.MALAGA })
    }

    @Test
    fun malagaAnnexOnlyWhenUsingRentalEvidenceInTheCity() {
        val tenant = malaga(Housing.HOME_TENANT, Residents.NONE)
        assertTrue(PadronStep.MALAGA_UTILITIES in tenant)
        assertTrue(PadronStep.MALAGA_LANDLORD_PROOF in tenant)
        assertFalse(PadronStep.MALAGA_AUTHORIZER_ID in tenant)
        val owner = malaga(Housing.OWNER, Residents.NONE)
        assertFalse(PadronStep.MALAGA_UTILITIES in owner)
        assertFalse(PadronStep.MALAGA_LANDLORD_PROOF in owner)
        assertTrue(PadronStep.MALAGA_FORM in owner)
        val room = malaga(Housing.ROOM_WITH_CONTRACT, Residents.ADULT_WITH_TITLE)
        assertTrue(PadronStep.MALAGA_CHECK_ROOM_ANNEX in room)
        assertFalse(PadronStep.MALAGA_LANDLORD_PROOF in room)
    }

    @Test
    fun unrelatedTenantsCannotVetoIndependentRoomContracts() {
        for (residents in Residents.entries) {
            val room = padronChecklist(Housing.ROOM_WITH_CONTRACT, residents)
            assertTrue(PadronStep.ROOM_CONTRACT in room)
            assertFalse(PadronStep.ROOM_LANDLORD in room)
            assertFalse(PadronStep.REGISTERED_ADULT in room)
            val without = padronChecklist(Housing.ROOM_WITHOUT_CONTRACT, residents)
            assertTrue(PadronStep.ROOM_LANDLORD in without)
            assertTrue(PadronStep.ALTERNATIVE_EVIDENCE in without)
            assertFalse(PadronStep.REGISTERED_ADULT in without)
        }
    }

    @Test
    fun currentlyRegisteredAdultsAreNotFormerOccupants() {
        val registered = padronChecklist(Housing.OWNER, Residents.ADULT_WITH_TITLE)
        assertTrue(PadronStep.REGISTERED_ADULT in registered)
        assertFalse(PadronStep.PROPERTY in registered)
        val prior = padronChecklist(Housing.HOME_TENANT, Residents.FORMER_ONLY)
        assertTrue(PadronStep.EXPLAIN_PREVIOUS_OCCUPANTS in prior)
        assertTrue(PadronStep.LEASE_AND_RECEIPT in prior)
        assertFalse(PadronStep.REGISTERED_ADULT in prior)
        assertTrue(PadronStep.CHECK_OCCUPANCY in padronChecklist(Housing.HOSTED, Residents.UNKNOWN))
    }

    @Test
    fun adultWithoutTitleStillNeedsTheApplicantsProofAndLocalGuidance() {
        for (scope in PadronScope.entries) {
            val guidance = if (scope == PadronScope.MALAGA_CITY) {
                setOf(PadronStep.MALAGA_TWO_SIGNATURES, PadronStep.MALAGA_AUTHORIZER_ID)
            } else {
                setOf(PadronStep.CHECK_HOLDER)
            }
            for (home in listOf(Housing.OWNER, Housing.HOME_TENANT)) {
                val steps = padronChecklist(home, Residents.ADULT_WITHOUT_TITLE, scope = scope)
                assertTrue(steps.containsAll(guidance))
                assertEquals(padronChecklist(home, Residents.NONE, scope = scope), steps - guidance)
            }
        }
    }

    @Test
    fun unknownOccupancyAddsAnEnquiryWithoutAssumingAnAuthorization() {
        for (scope in PadronScope.entries) {
            for (home in listOf(Housing.OWNER, Housing.HOME_TENANT)) {
                val steps = padronChecklist(home, Residents.UNKNOWN, scope = scope)
                assertTrue(PadronStep.CHECK_OCCUPANCY in steps)
                assertEquals(padronChecklist(home, Residents.NONE, scope = scope), steps - PadronStep.CHECK_OCCUPANCY)
            }
        }
    }

    @Test
    fun malagaSeparatesProofOfResidenceAndRightToOccupy() {
        val shared = malaga(Housing.HOSTED, Residents.ADULT_WITHOUT_TITLE)
        assertTrue(PadronStep.MALAGA_TWO_SIGNATURES in shared)
        assertTrue(PadronStep.MALAGA_AUTHORIZER_ID in shared)
        val alone = malaga(Housing.HOSTED, Residents.NONE)
        assertTrue(PadronStep.MALAGA_HOLDER in alone)
        assertFalse(PadronStep.MALAGA_TWO_SIGNATURES in alone)
        val other = padronChecklist(Housing.HOSTED, Residents.ADULT_WITHOUT_TITLE)
        assertTrue(PadronStep.CHECK_HOLDER in other)
        assertTrue(PadronStep.ALTERNATIVE_EVIDENCE in other)
    }

    @Test
    fun childRepresentationIsIndependentOfProofOfResidence() {
        val routes = mapOf(
            ChildCase.BOTH_PARENTS to PadronStep.BOTH_SIGN,
            ChildCase.ONE_PARENT to PadronStep.CONSENT_OR_COURT,
            ChildCase.SHARED_CUSTODY_NO_ADDRESS to PadronStep.AGREEMENT_OR_NEW_ORDER,
            ChildCase.NO_CONSENT_NO_CUSTODY_ORDER to PadronStep.CHECK_ANNEX_I,
            ChildCase.NO_CONSENT_SOLE_CUSTODY to PadronStep.CHECK_ANNEX_II,
            ChildCase.COURT_SPECIFIES_ADDRESS to PadronStep.ADDRESS_ORDER,
            ChildCase.GUARDIAN to PadronStep.GUARDIAN_ORDER,
            ChildCase.SEPARATE_ADDRESS to PadronStep.SEPARATE_ADDRESS_REVIEW,
            ChildCase.OTHER to PadronStep.SPECIAL_CASE_REVIEW,
        )
        for ((child, action) in routes) {
            val steps = padronChecklist(Housing.ROOM_WITH_CONTRACT, Residents.NONE, child)
            assertTrue(PadronStep.ROOM_CONTRACT in steps)
            assertTrue(PadronStep.CHILD_DOCUMENTS in steps)
            assertEquals(listOf(action), steps.filter { it in routes.values })
        }
    }

    @Test
    fun sharedCustodyWithoutAddressCannotBeResolvedBySoleDeclaration() {
        val steps = padronChecklist(Housing.HOSTED, Residents.NONE, ChildCase.SHARED_CUSTODY_NO_ADDRESS)
        assertTrue(PadronStep.AGREEMENT_OR_NEW_ORDER in steps)
        assertFalse(PadronStep.CHECK_ANNEX_I in steps)
        assertFalse(PadronStep.CHECK_ANNEX_II in steps)
    }

    @Test
    fun seededCasesHaveNoDuplicateStepsOrCrossScopeRequirements() {
        val random = Random(0x5038)
        repeat(2048) {
            val home = Housing.entries.random(random)
            val occupancy = Residents.entries.random(random)
            val child = ChildCase.entries.random(random)
            val scope = PadronScope.entries.random(random)
            val steps = padronChecklist(home, occupancy, child, scope)
            assertEquals(steps, padronChecklist(home, occupancy, child, scope))
            assertEquals(steps.size, steps.distinct().size)
            assertEquals(PadronStep.HABITUAL_ADDRESS, steps.first())
            assertTrue(PadronStep.IDENTITY in steps)
            assertTrue(steps.all { it.adviceEs.isNotBlank() && it.source.url.startsWith("https://") })
            assertEquals(scope == PadronScope.MALAGA_CITY, steps.any { it.source == PadronSource.MALAGA })
            assertEquals(child != ChildCase.NONE, PadronStep.CHILD_DOCUMENTS in steps)
            assertEquals(
                padronChecklist(home, occupancy, scope = scope),
                steps.filterNot { it.source == PadronSource.CHILDREN },
            )
        }
    }

    private fun malaga(home: Housing, residents: Residents) =
        padronChecklist(home, residents, scope = PadronScope.MALAGA_CITY)
}
