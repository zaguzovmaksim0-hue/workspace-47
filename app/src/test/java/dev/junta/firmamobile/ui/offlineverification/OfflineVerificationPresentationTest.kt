package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.R
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import dev.junta.firmamobile.verification.OfflineDocumentVerification
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineVerificationPresentationTest {
    @Test
    fun allOutcomesHaveDistinctHeadlinesAndActionableHints() {
        val presentations = OfflineVerificationOutcome.entries.map { outcome ->
            present(OfflineVerificationState(outcome = outcome, verifiedSigners = 1))
        }
        assertEquals(OfflineVerificationOutcome.entries, presentations.map { it.nextStep })
        assertEquals(presentations.size, presentations.map { it.headlineRes }.distinct().size)
        assertEquals(presentations.size, presentations.map { it.hintRes }.distinct().size)
        presentations.forEach {
            assertEquals(it.nextStep == OfflineVerificationOutcome.VERIFIED, it.positive)
            assertEquals(if (it.positive) 1 else null, it.cmsCount)
            assertEquals(R.string.signature_verification_scope, it.scopeRes)
            assertNull(it.pdfCount)
        }
        assertNull(OfflineVerificationPresentation.from(OfflineVerificationState()))
    }

    @Test
    fun emptyPdfAndMixedSignaturesFailClosedEvenWithVerifiedOutcome() {
        val empty = pdfState(emptyList())
        val mixed = pdfState(listOf(signature(true, true), signature(false)))
        assertInvalidPdf(empty, OfflinePdfSignerCount(0, 0))
        assertInvalidPdf(mixed, OfflinePdfSignerCount(1, 2))
    }

    @Test
    fun signedLaterRevisionIsAllowedButUnsignedChangesAreNot() {
        val signatures = listOf(signature(true, true), signature(true))
        val state = pdfState(signatures)
        val valid = present(state)
        assertTrue(valid.positive)
        assertEquals(OfflinePdfSignerCount(2, 2), valid.pdfCount)
        assertInvalidPdf(pdfState(signatures, unsignedChanges = true), OfflinePdfSignerCount(2, 2))
        assertInvalidPdf(pdfState(listOf(signature(true, true))), OfflinePdfSignerCount(1, 1))
    }

    @Test
    fun seededTimestampCoverageMustMatchLastSignerAndNeverOverrideInvalidState() {
        val random = Random(260608)
        repeat(128) {
            val signatures = List(random.nextInt(1, MAX_SIGNERS + 1)) { signature(true, true) }
            val missing = pdfState(signatures)
            val count = OfflinePdfSignerCount(signatures.size, signatures.size)
            assertInvalidPdf(missing, count)
            val coveredDocument = checkNotNull(missing.document).copy(verifiedTrailingTimestampCoverage = true)
            val covered = missing.copy(document = coveredDocument)
            assertTrue(present(covered).positive)
            assertInvalidPdf(covered.copy(document = coveredDocument.copy(unsignedChanges = true)), count)
            assertInvalidPdf(covered.copy(outcome = OfflineVerificationOutcome.INVALID), count)
            val inconsistent = covered.copy(document = coveredDocument.copy(
                signatures = signatures.dropLast(1) + signature(true),
            ))
            assertInvalidPdf(inconsistent, count)
            val mixed = covered.copy(
                verifiedSigners = signatures.size - 1,
                document = coveredDocument.copy(signatures = signatures.dropLast(1) + signature(false, true)),
            )
            assertInvalidPdf(mixed, OfflinePdfSignerCount(signatures.size - 1, signatures.size))
        }
    }

    @Test
    fun inconsistentCountsAndMissingOutcomeNeverShowPositive() {
        val state = pdfState(listOf(signature(true)))
        assertInvalidPdf(state.copy(verifiedSigners = 0), OfflinePdfSignerCount(1, 1))
        assertInvalidPdf(state.copy(outcome = null), OfflinePdfSignerCount(1, 1))
        val oversized = present(pdfState(List(MAX_SIGNERS + 1) { signature(true) }))
        assertFalse(oversized.positive)
        assertTrue(oversized.isPdf)
        assertNull(oversized.document)
        assertNull(oversized.pdfCount)
        for (count in listOf(-1, 0, MAX_SIGNERS + 1)) {
            val cms = present(OfflineVerificationState(outcome = OfflineVerificationOutcome.VERIFIED,
                verifiedSigners = count))
            assertFalse(cms.positive)
            assertNull(cms.cmsCount)
        }
    }

    @Test
    fun everyBoundedMaskPreservesNegativeVerdictsAndScope() {
        for (count in 0..MAX_SIGNERS) {
            val maskLimit = 1 shl count
            for (verifiedMask in 0 until maskLimit) {
                checkLaterMasks(count, verifiedMask, maskLimit)
            }
        }
    }

    private fun checkLaterMasks(count: Int, verifiedMask: Int, maskLimit: Int) {
        for (laterMask in 0 until maskLimit) {
            val signatures = List(count) { index ->
                val bit = 1 shl index
                signature(verifiedMask and bit != 0, laterMask and bit != 0)
            }
            checkOutcomes(pdfState(signatures))
            checkOutcomes(pdfState(signatures, unsignedChanges = true))
        }
    }

    private fun checkOutcomes(state: OfflineVerificationState) {
        val document = checkNotNull(state.document)
        val allVerified = document.signatures.isNotEmpty() && document.signatures.all { it.verified }
        val currentCovered = !document.unsignedChanges && document.signatures.lastOrNull()?.laterChanges == false
        for (outcome in OfflineVerificationOutcome.entries) {
            val result = present(state.copy(outcome = outcome))
            val expected = outcome == OfflineVerificationOutcome.VERIFIED && allVerified && currentCovered
            assertEquals(expected, result.positive)
            if (outcome != OfflineVerificationOutcome.VERIFIED) assertEquals(outcome, result.nextStep)
            assertEquals(R.string.signature_verification_scope, result.scopeRes)
            assertEquals(OfflinePdfSignerCount(state.verifiedSigners, document.signatures.size), result.pdfCount)
        }
    }

    private fun assertInvalidPdf(state: OfflineVerificationState, count: OfflinePdfSignerCount) {
        val result = present(state)
        assertFalse(result.positive)
        assertEquals(OfflineVerificationOutcome.INVALID, result.nextStep)
        assertEquals(R.string.signature_verification_invalid, result.headlineRes)
        assertEquals(R.string.offline_verification_next_invalid, result.hintRes)
        assertEquals(R.string.signature_verification_scope, result.scopeRes)
        assertEquals(count, result.pdfCount)
    }

    private fun present(state: OfflineVerificationState) =
        checkNotNull(OfflineVerificationPresentation.from(state))

    private fun pdfState(signatures: List<OfflineDocumentSignature>, unsignedChanges: Boolean = false) =
        OfflineVerificationState(
            outcome = OfflineVerificationOutcome.VERIFIED,
            verifiedSigners = signatures.count { it.verified },
            document = OfflineDocumentVerification(signatures, unsignedChanges),
        )

    private fun signature(verified: Boolean, laterChanges: Boolean = false) =
        OfflineDocumentSignature("Test signer", null, verified, laterChanges)

    private companion object {
        const val MAX_SIGNERS = 8
    }
}
