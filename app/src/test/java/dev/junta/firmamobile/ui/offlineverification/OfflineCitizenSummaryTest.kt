package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.verification.OfflineCmsFixtures
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCitizenSummaryTest {
    @Test
    fun seededMetadataCannotUpgradeOrContradictVerdict() {
        val random = Random(247019L)
        repeat(512) {
            val count = random.nextInt(12) - 1
            val signatures = List(random.nextInt(12)) {
                OfflineDocumentSignature("Test signer", null, random.nextBoolean(), random.nextBoolean())
            }
            val outcome = OfflineVerificationOutcome.entries[random.nextInt(OfflineVerificationOutcome.entries.size)]
            val state = OfflineVerificationState(outcome = outcome, verifiedSigners = count, cmsSigners = signatures)
            val presented = checkNotNull(OfflineVerificationPresentation.from(state))
            val coherent = outcome == OfflineVerificationOutcome.VERIFIED && count in 1..8
            assertEquals(coherent, presented.positive)
            val bounded = signatures.size in 1..8 && signatures.none { it.laterChanges }
            val visible = bounded && (
                (coherent && signatures.size == count && signatures.all { it.verified }) ||
                    (outcome == OfflineVerificationOutcome.INVALID && count == 0 && signatures.any { !it.verified })
                )
            assertEquals(if (visible) signatures else emptyList<OfflineDocumentSignature>(), presented.cmsSigners)
        }
    }

    @Test
    fun displayIsOptInAndMixedCmsNeverUpgradesAggregate() {
        val cms = OfflineCmsFixtures.signed(byteArrayOf(1, 2), List(2) { OfflineCmsFixtures.signer() })
        val result = OfflineCmsVerifier.verifyForDisplay(cms, null)
        assertEquals(OfflineCmsStatus.VERIFIED, result.status)
        assertEquals(2, result.displaySigners.size)
        assertTrue(result.displaySigners.all { it.verified && it.signer.isNotBlank() })
        assertTrue(OfflineCmsVerifier.verify(cms).displaySigners.isEmpty())
        val damaged = dev.junta.firmamobile.verification.OfflineCmsSignerInfoFixtures.tamperSignature(cms)
        val invalid = OfflineCmsVerifier.verifyForDisplay(damaged, null)
        assertEquals(OfflineCmsStatus.INVALID, invalid.status)
        assertEquals(0, invalid.verifiedSigners)
        assertEquals(2, invalid.displaySigners.size)
        assertEquals(1, invalid.displaySigners.count { it.verified })
        assertEquals(1, invalid.displaySigners.count { !it.verified })
        assertTrue(OfflineCmsVerifier.verify(damaged).displaySigners.isEmpty())
    }
}
