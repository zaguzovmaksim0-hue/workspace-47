package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.JournalExportStatus
import dev.junta.firmamobile.ui.history.VerificationJournalState
import dev.junta.firmamobile.ui.history.verificationJournalContent
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave21JournalReadingOrderInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun emptyJournal() = verifyJournal(0)
    @Test fun singleEntry() = verifyJournal(1)
    @Test fun threeEntries() = verifyJournal(3)
    @Test fun fourEntries() = verifyJournal(4)
    @Test fun twentyEntries() = verifyJournal(20)

    private fun verifyJournal(size: Int) {
        val zone = ZoneId.of("Europe/Madrid")
        val today = LocalDate.of(2026, 10, 25)
        val journal = InMemoryOperationJournal().apply {
            repeat(size) {
                append(OperationKind.VERIFY, LocalOutcome.COMPLETED, today.atStartOfDay(zone).toInstant())
            }
        }
        val original = journal.snapshot()
        val state = mutableStateOf(VerificationJournalState(original))
        var exported = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                        MaterialTheme {
                            Box(Modifier.size(320.dp, 480.dp)) {
                                verificationJournalContent(state.value, zone, today, onExport = {
                                    exported++
                                    state.value = state.value.copy(exportStatus = JournalExportStatus.EXPORTED)
                                }, onClear = {
                                    journal.clear()
                                    state.value = VerificationJournalState(journal.snapshot())
                                    true
                                })
                            }
                        }
                    }
                }
            }
            rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
            if (size > 0) {
                val latest = node("row-$size")
                latest.assertIsDisplayed()
                assertTrue(latest.getUnclippedBoundsInRoot().top >=
                    node("overview").getUnclippedBoundsInRoot().bottom)
                if (size <= 3) {
                    assertTrue(node("management").getUnclippedBoundsInRoot().top >=
                        node("row-1").getUnclippedBoundsInRoot().bottom)
                }
            }
            if (size > 3) {
                node("list").performScrollToKey(1L)
                node("row-1").assertIsDisplayed()
                node("list").performScrollToKey(size.toLong())
                node("management-shortcut").performClick()
                node("management").assertIsDisplayed()
            }
            node("export").performScrollTo().performClick()
            node("export-status").performScrollTo().assertIsDisplayed()
            if (size == 0) {
                node("clear").performScrollTo().assertIsNotEnabled()
            } else {
                node("clear").performScrollTo().performClick()
                node("clear-cancel").performScrollTo().performClick()
                node("clear-confirmation").assertDoesNotExist()
                assertEquals(original.entries, journal.snapshot().entries)
                if (size > 3) {
                    node("management-shortcut").performClick()
                    node("row-$size").assertIsDisplayed()
                    node("management-shortcut").performClick()
                }
                node("clear").performScrollTo().performClick()
                node("clear-confirm").performScrollTo().performClick()
                assertTrue(journal.snapshot().entries.isEmpty())
                node("clear").performScrollTo().assertIsNotEnabled()
            }
            assertEquals(1, exported)
        }
    }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
}
