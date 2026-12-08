package dev.junta.firmamobile.ui.history

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class VerificationJournalDialogTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun onlyCoarseRowsAreShownWithHonestScopeAndClearRequiresAnAccessibleExplicitClick() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val journal = InMemoryOperationJournal()
        for (outcome in listOf(LocalOutcome.COMPLETED, LocalOutcome.CANCELLED, LocalOutcome.FAILED)) {
            journal.append(OperationKind.VERIFY, outcome, Instant.EPOCH)
        }
        val snapshot = journal.snapshot()
        rule.setContent { JuntaFirmaTheme { verificationJournalDialog(journal, onDismiss = {}) } }
        rule.onNodeWithText(context.getString(R.string.verification_journal_scope)).performScrollTo().assertExists()
        rule.onNodeWithText(context.getString(R.string.verification_journal_integrity)).assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-details").performScrollTo()
            .assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText(context.getString(R.string.verification_journal_integrity)).performScrollTo().assertExists()
        rule.onNodeWithText(context.getString(R.string.verification_journal_copies)).performScrollTo().assertExists()
        rule.onNodeWithText(context.getString(R.string.verification_journal_provider_warning)).performScrollTo().assertExists()
        for ((index, label) in listOf(
            R.string.verification_journal_completed,
            R.string.verification_journal_cancelled,
            R.string.verification_journal_failed,
        ).withIndex()) {
            rule.onNode(
                hasText(context.getString(label), substring = true) and
                    hasAnyAncestor(hasTestTag("verification-journal-row-${index + 1}")),
            ).performScrollTo().assertExists()
        }
        rule.onNodeWithTag("verification-journal-export").performScrollTo()
            .assertHasClickAction().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("verification-journal-close").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        assertEquals(3, journal.snapshot().entries.size)
        rule.onNodeWithTag("verification-journal-clear").performScrollTo()
            .assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(3, journal.snapshot().entries.size)
        rule.onNodeWithText(context.getString(R.string.wave15_journal_clear_warning, 3)).performScrollTo().assertExists()
        rule.onNodeWithTag("verification-journal-clear-cancel").performScrollTo().performClick()
        assertEquals(3, journal.snapshot().entries.size)
        rule.onNodeWithTag("verification-journal-clear-confirmation").assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-filter-FAILED").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear-confirm").performScrollTo().performClick()
        rule.onNodeWithText(context.getString(R.string.verification_journal_empty)).performScrollTo().assertExists()
        rule.onNodeWithTag("verification-journal-filter-ALL").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("verification-journal-row-1").assertDoesNotExist()
        assertTrue(journal.snapshot().entries.isEmpty())
        assertEquals(3, snapshot.entries.size)
    }

    @Test
    fun clearIsDisabledOnlyWhileExportWrites() {
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH)
        }
        val state = mutableStateOf(VerificationJournalState(journal.snapshot(), JournalExportStatus.CHOOSING))
        rule.setContent {
            JuntaFirmaTheme { verificationJournalContent(state.value, onExport = {}, onClear = { false }) }
        }
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().assertIsEnabled()
        rule.runOnIdle { state.value = state.value.copy(exportStatus = JournalExportStatus.WRITING) }
        rule.onNodeWithTag("verification-journal-clear").assertIsNotEnabled()
        rule.runOnIdle { state.value = state.value.copy(exportStatus = JournalExportStatus.EXPORTED) }
        rule.onNodeWithTag("verification-journal-clear").assertIsEnabled()
    }

    @Test
    fun emptySnapshotDisablesClearForEveryExportStatus() {
        val state = mutableStateOf(VerificationJournalState(InMemoryOperationJournal().snapshot()))
        rule.setContent {
            JuntaFirmaTheme { verificationJournalContent(state.value, onExport = {}, onClear = { false }) }
        }
        for (status in JournalExportStatus.entries) {
            rule.runOnIdle { state.value = state.value.copy(exportStatus = status) }
            rule.onNodeWithTag("verification-journal-clear").performScrollTo().assertIsNotEnabled()
            rule.onNodeWithTag("verification-journal-clear-confirmation").assertDoesNotExist()
        }
    }

    @Test
    fun writingDismissesPendingConfirmationAndPreservesFilterEvenAfterExport() {
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH)
        }
        val state = mutableStateOf(VerificationJournalState(journal.snapshot(), JournalExportStatus.CHOOSING))
        var clearCalls = 0
        rule.setContent {
            JuntaFirmaTheme {
                verificationJournalContent(state.value, onExport = {}, onClear = { clearCalls++; false })
            }
        }
        rule.onNodeWithTag("verification-journal-filter-FAILED").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear-confirm").performScrollTo().assertIsEnabled()
        rule.runOnIdle { state.value = state.value.copy(exportStatus = JournalExportStatus.WRITING) }
        rule.onNodeWithTag("verification-journal-clear-confirmation").assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("verification-journal-filter-FAILED").performScrollTo().assertIsSelected()
        rule.runOnIdle { state.value = state.value.copy(exportStatus = JournalExportStatus.EXPORTED) }
        rule.onNodeWithTag("verification-journal-clear-confirmation").assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear-confirm").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-filter-FAILED").performScrollTo().assertIsSelected()
        assertEquals(1, clearCalls)
        assertEquals(1, journal.snapshot().entries.size)
    }

    @Test
    fun filterCountAndShowAllPreserveTheJournalAndNewestFirstPresentation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH.plusSeconds(10))
            append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH)
        }
        val snapshot = journal.snapshot().entries
        rule.setContent { JuntaFirmaTheme { verificationJournalDialog(journal, onDismiss = {}) } }
        val first = rule.onNodeWithTag("verification-journal-row-1").fetchSemanticsNode().positionInRoot.y
        val second = rule.onNodeWithTag("verification-journal-row-2").fetchSemanticsNode().positionInRoot.y
        assertTrue(second < first)
        rule.onNodeWithText(context.getString(R.string.verification_journal_count, 2, 2)).assertExists()
        rule.onNodeWithTag("verification-journal-filter-COMPLETED").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-row-1").performScrollTo().assertExists()
        rule.onNodeWithTag("verification-journal-row-2").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.verification_journal_count, 1, 2)).assertExists()
        rule.onNodeWithTag("verification-journal-filter-CANCELLED").performScrollTo().performClick()
        rule.onNodeWithText(context.getString(R.string.verification_journal_count, 0, 2)).assertExists()
        rule.onNodeWithText(context.getString(R.string.verification_journal_filter_empty)).performScrollTo().assertExists()
        rule.onNodeWithText(context.getString(R.string.verification_journal_empty)).assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-show-all").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-filter-ALL").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("verification-journal-row-2").performScrollTo().assertExists()
        assertEquals(snapshot, journal.snapshot().entries)
    }

    @Test
    fun filteredAndEmptyViewsKeepFullSnapshotActionCountsAndConfirmation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH)
            append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH)
            append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH)
        }
        val state = VerificationJournalState(journal.snapshot())
        var exportCalls = 0
        var clearCalls = 0
        rule.setContent {
            JuntaFirmaTheme {
                verificationJournalContent(state, onExport = { exportCalls++ }, onClear = { clearCalls++; false })
            }
        }
        rule.onNodeWithTag("verification-journal-filtered-scope").assertDoesNotExist()
        for ((filter, visibleCount) in listOf("COMPLETED" to 1, "CANCELLED" to 0)) {
            rule.onNodeWithTag("verification-journal-filter-$filter").performScrollTo().performClick()
            rule.onNodeWithText(context.getString(R.string.verification_journal_count, visibleCount, 3))
                .performScrollTo().assertExists()
            rule.onNodeWithText(context.getString(R.string.wave15_journal_filtered_scope, 3))
                .performScrollTo().assertExists()
            rule.onNodeWithText(context.getString(R.string.wave15_journal_export_all, 3))
                .performScrollTo().assertExists()
            rule.onNodeWithText(context.getString(R.string.wave15_journal_clear_all, 3))
                .performScrollTo().assertExists()
            rule.onNodeWithTag("verification-journal-export").performScrollTo().performClick()
            rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
            rule.onNodeWithText(context.getString(R.string.wave15_journal_clear_warning, 3))
                .performScrollTo().assertExists()
            rule.onNodeWithTag("verification-journal-clear-cancel").performScrollTo().performClick()
        }
        assertEquals(2, exportCalls)
        assertEquals(0, clearCalls)
        assertEquals(3, journal.snapshot().entries.size)
    }

    @Test
    fun changedSnapshotDismissesConfirmationEvenWithSameCount() {
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH)
        }
        val state = mutableStateOf(VerificationJournalState(journal.snapshot()))
        var clearCalls = 0
        rule.setContent {
            JuntaFirmaTheme {
                verificationJournalContent(state.value, onExport = {}, onClear = { clearCalls++; false })
            }
        }
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear-confirm").performScrollTo().assertIsEnabled()
        rule.runOnIdle {
            journal.clear()
            journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH.plusSeconds(1))
            state.value = state.value.copy(snapshot = journal.snapshot())
        }
        rule.onNodeWithTag("verification-journal-clear-confirmation").assertDoesNotExist()
        assertEquals(0, clearCalls)
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear-confirm").performScrollTo().performClick()
        assertEquals(1, clearCalls)
    }

    @Test
    fun openingAndRecomposingNeverAppendAndClosingDoesNotClearTheSessionJournal() {
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH)
        }
        val visible = mutableStateOf(true)
        rule.setContent {
            JuntaFirmaTheme {
                verificationJournalEntry(onClick = { visible.value = true })
                if (visible.value) verificationJournalDialog(journal, onDismiss = { visible.value = false })
            }
        }
        rule.onNodeWithTag("verification-journal-row-1").performScrollTo().assertExists()
        rule.runOnIdle { journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH.plusSeconds(1)) }
        rule.onNodeWithTag("verification-journal-row-2").assertDoesNotExist() // The displayed snapshot is detached.
        rule.onNodeWithTag("verification-journal-close").performClick()
        assertEquals(2, journal.snapshot().entries.size)
        rule.onNodeWithTag("open-verification-journal").assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("verification-journal-row-2").performScrollTo().assertExists()
        assertEquals(2, journal.snapshot().entries.size)
    }
}
