package dev.junta.firmamobile.ui.offlineverification

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import dev.junta.firmamobile.verification.OfflineDocumentVerification
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class OfflineVerdictTonePropertyTest {
    @Test
    fun mixedPdfNeverUsesTheCheckedToneEvenIfWorkerReportedSuccess() {
        val rows = listOf(signer(true), signer(false))
        val result = present(OfflineVerificationOutcome.VERIFIED, rows, unsigned = false)
        assertEquals(OfflineVerdictTone.INVALID, result.tone)
        assertEquals(OfflinePdfSignerCount(1, 2), result.pdfCount)
        assertFalse(result.requiresOriginal)
    }

    @Test
    fun onlyAMissingOriginalOffersThePickerAndIndeterminateResultsAreNotInvalid() {
        val results = OfflineVerificationOutcome.entries.associateWith { outcome ->
            checkNotNull(OfflineVerificationPresentation.from(OfflineVerificationState(outcome = outcome, verifiedSigners = 1)))
        }
        assertEquals(listOf(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED), results.filterValues { it.requiresOriginal }.keys.toList())
        val unresolved = listOf(OfflineVerificationOutcome.UNSUPPORTED, OfflineVerificationOutcome.LIMIT_EXCEEDED,
            OfflineVerificationOutcome.READ_FAILED)
        assertTrue(unresolved.all { results.getValue(it).tone == OfflineVerdictTone.NOT_CHECKED })
        assertEquals(OfflineVerdictTone.ACTION_REQUIRED, results.getValue(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED).tone)
        assertEquals(4, results.values.map { it.tone }.distinct().size)
    }

    @Test
    fun seedCoversEveryDispositionSignerCountAndUnsignedFlagWithoutPromotingIntegrity() {
        val random = Random(110_505)
        for (outcome in OfflineVerificationOutcome.entries) for (count in 0..9) {
            for (unsigned in listOf(false, true)) repeat(12) { sample ->
                val rows = List(count) { i -> signer(sample == 0 || random.nextBoolean(), i < count - 1) }
                val result = present(outcome, rows, unsigned)
                val checked = outcome == OfflineVerificationOutcome.VERIFIED && !unsigned &&
                    count in 1..8 && rows.all { it.verified }
                assertEquals(checked, result.tone == OfflineVerdictTone.VERIFIED)
                assertEquals(unsigned, result.showUnsignedChanges)
                if (outcome != OfflineVerificationOutcome.VERIFIED) assertEquals(outcome, result.nextStep)
                if (count > 8) assertEquals(null, result.document)
            }
        }
    }

    private fun present(outcome: OfflineVerificationOutcome, rows: List<OfflineDocumentSignature>, unsigned: Boolean) =
        checkNotNull(OfflineVerificationPresentation.from(OfflineVerificationState(
            outcome = outcome, verifiedSigners = rows.count { it.verified },
            document = OfflineDocumentVerification(rows, unsigned),
        )))

    private fun signer(verified: Boolean, later: Boolean = false) = OfflineDocumentSignature("Signer", null, verified, later)
}

// Exercises the actual result controls and exposes no certificate data in saved state.
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class OfflineVerdictInteractionTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun chooseOriginalCallsOnlyThePickerAndNotTheWorker() {
        val invocations = AtomicInteger()
        val cms = SyntheticOfflineDocument(byteArrayOf(0x30, 0))
        val original = SyntheticOfflineDocument(byteArrayOf(3))
        lateinit var owner: OfflineVerificationController
        rule.setContent {
            val scope = rememberCoroutineScope()
            owner = remember { OfflineVerificationController(scope, verifyCms = { _, content ->
                invocations.incrementAndGet()
                if (content == null) OfflineCmsResult(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED)
                else OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
            }) }
            JuntaFirmaTheme {
                OfflineVerificationDialog(
                    controller = owner,
                    onPickCms = { owner.beginSelection(OfflineInputKind.CMS)?.let { owner.completeSelection(it, cms) } },
                    onPickOriginal = {
                        owner.beginSelection(OfflineInputKind.ORIGINAL)?.let { owner.completeSelection(it, original) }
                    },
                    onDismiss = {},
                )
            }
        }
        rule.onNodeWithTag("offline-verification-pick-cms").performScrollTo().performClick()
        rule.onNodeWithTag("offline-verification-verify").performClick()
        rule.waitUntil(10_000) { owner.state.value.outcome == OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED }
        val action = RuntimeEnvironment.getApplication().getString(R.string.wave11_verdict_choose_original)
        rule.onNodeWithText(action).performScrollTo().performClick()
        rule.runOnIdle {
            assertTrue(owner.state.value.originalSelected)
            assertEquals(null, owner.state.value.outcome)
            assertFalse(owner.state.value.busy)
            assertEquals(0, original.opens)
            assertEquals(1, invocations.get())
        }
        rule.onNodeWithTag("offline-verification-verify").performClick()
        rule.waitUntil(10_000) { owner.state.value.outcome == OfflineVerificationOutcome.VERIFIED }
        assertEquals(2, invocations.get())
    }

    @Test
    fun signerRowsExpandIndividuallyAndWarningsStayOutsideTheDisclosure() {
        val document = OfflineDocumentVerification(
            listOf(OfflineDocumentSignature("Alice", "2026-01-01", true, true),
                OfflineDocumentSignature("Maria", "2026-03-03", true, false)), unsignedChanges = true,
        )
        val state = OfflineVerificationState(document = document, verifiedSigners = 2, outcome = OfflineVerificationOutcome.INVALID)
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { OfflineVerificationController(scope) }
            JuntaFirmaTheme { OfflineVerificationContent(state, controller, {}, {}) }
        }
        val warning = RuntimeEnvironment.getApplication().getString(R.string.signature_verification_unsigned_changes)
        val scopeNote = RuntimeEnvironment.getApplication().getString(R.string.signature_verification_scope)
        rule.onNodeWithText(warning).assertExists()
        rule.onNodeWithText(scopeNote).assertExists()
        rule.onNodeWithText("2026-01-01", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("offline-verification-signer-1").performScrollTo().performClick()
        rule.onNodeWithText("2026-01-01", substring = true).assertExists()
        rule.onNodeWithText("2026-03-03", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("offline-verification-signer-1").performScrollTo().performClick()
        rule.onNodeWithText("2026-01-01", substring = true).assertDoesNotExist()
        rule.onNodeWithText(warning).assertExists()
        rule.onNodeWithText(scopeNote).assertExists()
    }
}
