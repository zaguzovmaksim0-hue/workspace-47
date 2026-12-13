package dev.junta.firmamobile.profileguard

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProfileGuardTest {
    private val holder = personalNumber(23_000_001)
    private val signer = personalNumber(23_000_002)
    private val company = entityNumber('B', 3_141_592)
    private val otherCompany = entityNumber('B', 3_141_593)

    @Test
    fun partnerMeansTheirOwnIdentityAndNotPermissionToUseMine() {
        val request = attempt(ProfileKind.PARTNER, holder)
        val document = request.document()
        val credential = request.credential(signer)
        assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, check(request, document, credential))
        assertEquals(ProfileCheck.MATCH, check(request, document, request.credential(holder)))
        assertEquals(ProfileCheck.PROFILE_REQUIRED, check(null, document, credential))
        assertEquals(ProfileCheck.DOCUMENT_MISMATCH, check(request, document.copy(holderNif = signer), credential))
    }

    @Test
    fun profileAndDocumentCannotSubstituteTheirOwnValuesForMissingProof() {
        val request = attempt(ProfileKind.PERSONAL, holder)
        val credential = request.credential(holder)
        assertEquals(ProfileCheck.DOCUMENT_UNVERIFIED, check(request, null, credential))
        assertEquals(ProfileCheck.CERTIFICATE_UNVERIFIED, check(request, request.document(), null))
        assertEquals(ProfileCheck.MATCH, check(request, request.document(), credential))
        val changed = request.document().copy(documentSha256 = digest("replaced"))
        val switched = credential.copy(certificateSha256 = digest("renewed"))
        assertEquals(ProfileCheck.DOCUMENT_CHANGED, check(request, changed, credential))
        assertEquals(ProfileCheck.CERTIFICATE_CHANGED, check(request, request.document(), switched))
    }

    @Test
    fun authorityMustIndependentlyMatchPrincipalSignerAndExactAction() {
        val request = attempt(ProfileKind.COMPANY, company)
        val document = request.document()
        val credential = request.representative(signer)
        val grant = request.authority(signer)
        assertEquals(ProfileCheck.MATCH, check(request, document, credential, grant))
        assertEquals(ProfileCheck.AUTHORITY_REQUIRED, check(request, document, credential))
        listOf(
            grant.copy(procedure = request.procedure.uppercase(Locale.ROOT)),
            grant.copy(procedure = "*"),
            grant.copy(procedure = request.procedure + ":read"),
            grant.copy(principalNif = otherCompany),
            grant.copy(signerNif = holder),
            grant.copy(signerNif = company),
        ).forEach { assertEquals(ProfileCheck.AUTHORITY_MISMATCH, check(request, document, credential, it)) }
    }

    @Test
    fun noPlainOrUnknownCredentialCanSubstituteForRepresentativeCertificate() {
        val request = attempt(ProfileKind.CLIENT, holder)
        val grant = request.authority(signer)
        val credential = request.representative(signer)
        assertEquals(ProfileCheck.MATCH, check(request, request.document(), credential, grant))
        listOf(
            request.credential(holder),
            request.credential(signer),
            credential.copy(role = CredentialRole.UNKNOWN),
            credential.copy(role = CredentialRole.PERSONAL),
            credential.copy(representedNif = null),
            credential.copy(representedNif = otherCompany),
            credential.copy(signerNif = holder),
            credential.copy(signerNif = company),
        ).forEach { assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, check(request, request.document(), it, grant)) }
    }

    @Test
    fun staleOrConflictingMandatesNeverLeakIntoSelfSigning() {
        val request = attempt(ProfileKind.PERSONAL, holder)
        val document = request.document()
        val credential = request.credential(holder)
        val wrongRole = listOf(
            request.representative(holder),
            credential.copy(role = CredentialRole.UNKNOWN),
            credential.copy(representedNif = company),
        )
        wrongRole.forEach { assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, check(request, document, it)) }
        assertEquals(ProfileCheck.AUTHORITY_MISMATCH, check(request, document, credential, request.authority(signer)))
    }

    @Test
    fun returnToSameProfileAndIdenticalBytesStillRequiresNewEvidence() {
        val first = attempt(ProfileKind.CLIENT, company)
        val other = attempt(ProfileKind.COMPANY, company)
        val again = attempt(ProfileKind.CLIENT, company)
        for (previous in listOf(first, other)) {
            val document = again.document()
            val credential = again.representative(signer)
            val grant = again.authority(signer)
            assertEquals(ProfileCheck.DOCUMENT_UNVERIFIED, check(again, previous.document(), credential, grant))
            val oldCert = previous.representative(signer)
            assertEquals(ProfileCheck.CERTIFICATE_UNVERIFIED, check(again, document, oldCert, grant))
            val priorGrant = previous.authority(signer)
            assertEquals(ProfileCheck.AUTHORITY_REQUIRED, check(again, document, credential, priorGrant))
        }
        val fresh = check(again, again.document(), again.representative(signer), again.authority(signer))
        assertEquals(ProfileCheck.MATCH, fresh)
    }

    @Test
    fun allThreeEvidenceWindowsAreCheckedSeparatelyAndFailClosed() {
        val request = attempt(ProfileKind.COMPANY, company)
        val proof = request.verified()
        val invalid = EvidenceState.entries.filterNot { it == EvidenceState.VERIFIED }.map { proof.copy(state = it) } +
            listOf(
                proof.copy(validFrom = moment.plusNanos(1)),
                proof.copy(untilExclusive = moment),
                proof.copy(untilExclusive = moment.minusSeconds(1)),
            )
        val doc = request.document()
        val cert = request.representative(signer)
        val grant = request.authority(signer)
        for (bad in invalid) {
            val docOnly = check(request, doc.copy(verification = bad), cert, grant)
            val certOnly = check(request, doc, cert.copy(verification = bad), grant)
            val grantOnly = check(request, doc, cert, grant.copy(verification = bad))
            assertEquals(ProfileCheck.DOCUMENT_UNVERIFIED, docOnly)
            assertEquals(ProfileCheck.CERTIFICATE_UNVERIFIED, certOnly)
            assertEquals(ProfileCheck.AUTHORITY_REQUIRED, grantOnly)
        }
        val last = proof.untilExclusive.minusNanos(1)
        assertEquals(ProfileCheck.MATCH, check(request, doc, cert, grant, moment))
        assertEquals(ProfileCheck.MATCH, check(request, doc, cert, grant, last))
        assertEquals(ProfileCheck.DOCUMENT_UNVERIFIED, check(request, doc, cert, grant, proof.untilExclusive))
    }

    @Test
    fun missingOrMalformedScopeAndFingerprintsCannotMatchEvenThemselves() {
        val invalid = listOf("", " ", "*", "a".repeat(97), "a\u202E", "a\n")
        val selections = invalid.map { attempt(ProfileKind.PERSONAL, holder, procedure = it) } +
            listOf("", "0".repeat(63), "f".repeat(65), "g".repeat(64)).flatMap {
                listOf(
                    attempt(ProfileKind.PERSONAL, holder, document = it),
                    attempt(ProfileKind.PERSONAL, holder, credential = it),
                )
            }
        for (selection in selections) {
            val result = check(selection, selection.document(), selection.credential(holder))
            assertEquals(ProfileCheck.INVALID_SELECTION, result)
        }
    }

    @Test
    fun diagnosticsDoNotContainHolderSignerProcedureOrDigests() {
        val request = attempt(ProfileKind.COMPANY, company)
        val doc = request.document()
        val cert = request.representative(signer)
        val grant = request.authority(signer)
        val log = listOf(request, request.verified(), doc, cert, grant, check(request, doc, cert, grant)).toString()
        listOf(company, signer, request.procedure, request.documentSha256, request.certificateSha256).forEach {
            assertFalse(log.contains(it))
        }
    }
}
