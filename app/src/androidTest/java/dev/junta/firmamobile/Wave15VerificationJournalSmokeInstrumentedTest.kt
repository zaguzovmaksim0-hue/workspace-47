package dev.junta.firmamobile

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.verificationJournalDialog
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave15VerificationJournalSmokeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun filtersOnlyChangeTheViewAndOnlyConfirmedClearRemovesTheSessionEntries() {
        val journal = InMemoryOperationJournal()
        val entries = listOf(LocalOutcome.FAILED, LocalOutcome.COMPLETED).map { outcome ->
            journal.append(OperationKind.VERIFY, outcome, Instant.EPOCH)
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                activity.setContent { MaterialTheme { verificationJournalDialog(journal) {} } }
            }
            assertRows(entries)
            for (outcome in listOf(LocalOutcome.COMPLETED, LocalOutcome.FAILED, LocalOutcome.CANCELLED)) {
                activate("filter-${outcome.name}")
                assertRows(entries.filter { it.outcome == outcome })
            }
            rule.onNodeWithText(strings.getString(R.string.verification_journal_filter_empty)).assertExists()
            activate("show-all")
            checkClearCancellation(journal, entries)
            activate("clear")
            activate("clear-confirm")
            rule.onNodeWithText(strings.getString(R.string.verification_journal_empty)).assertExists()
            node("clear").assertIsNotEnabled()
            assertTrue(journal.snapshot().entries.isEmpty())
        }
    }

    private fun checkClearCancellation(journal: InMemoryOperationJournal, entries: List<OperationJournalEntry>) {
        activate("clear")
        node("clear-confirmation").assertExists()
        assertEquals(entries, journal.snapshot().entries)
        activate("clear-cancel")
        node("clear-confirmation").assertDoesNotExist()
        assertRows(entries)
        assertEquals(entries, journal.snapshot().entries)
    }

    private fun assertRows(expected: List<OperationJournalEntry>) {
        val row = SemanticsMatcher("journal entry") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.matches(ROW_TAG_PATTERN) == true
        }
        val tags = rule.onAllNodes(row, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }.sorted()
        assertEquals(expected.map { "$ROW_TAG${it.sequence}" }.sorted(), tags)
    }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
    private fun activate(suffix: String) = node(suffix).performSemanticsAction(SemanticsActions.OnClick)

    private companion object {
        const val ROW_TAG = "verification-journal-row-"
        val ROW_TAG_PATTERN = Regex("^verification-journal-row-\\d+$")
    }
}
