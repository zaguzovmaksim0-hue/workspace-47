package dev.junta.firmamobile

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.VerificationJournalState
import dev.junta.firmamobile.ui.history.verificationJournalContent
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave18JournalDayFilterInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun fixedLocalCalendarSelectionResetGlobalExportAndClear() {
        val zone = ZoneId.of("Europe/Madrid")
        val today = LocalDate.of(2026, 10, 25)
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, today.atStartOfDay(zone).toInstant())
            append(OperationKind.VERIFY, LocalOutcome.FAILED, today.minusDays(1).atStartOfDay(zone).toInstant())
        }
        val state = mutableStateOf(VerificationJournalState(journal.snapshot()))
        val original = OperationJournalJson.toUtf8(state.value.snapshot)
        var exported: ByteArray? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                activity.setContent {
                    MaterialTheme {
                        verificationJournalContent(
                            state.value, zone, today,
                            onExport = { exported = OperationJournalJson.toUtf8(state.value.snapshot) },
                            onClear = {
                                journal.clear()
                                state.value = VerificationJournalState(journal.snapshot())
                                true
                            },
                        )
                    }
                }
            }
            selectDay("today")
            assertCount(strings, 1, 2)
            click("filter-FAILED")
            assertCount(strings, 0, 2)
            click("reset-filters")
            assertCount(strings, 2, 2)
            selectDay("yesterday")
            assertCount(strings, 1, 2)
            selectDay(today.toString())
            assertCount(strings, 1, 2)
            rule.onNodeWithText(strings.getString(R.string.wave15_journal_export_all, 2)).performScrollTo().assertExists()
            click("export")
            assertArrayEquals(original, requireNotNull(exported))
            click("filter-COMPLETED")
            click("clear")
            rule.onNodeWithText(strings.getString(R.string.wave15_journal_clear_warning, 2)).performScrollTo().assertExists()
            click("clear-confirm")
            assertCount(strings, 0, 0)
            node("filter-ALL").performScrollTo().assertIsSelected()
            node("day-selector").performScrollTo()
            rule.onNodeWithText(strings.getString(R.string.wave18_journal_day_label,
                strings.getString(R.string.wave18_journal_all_days))).assertExists()
            assertTrue(journal.snapshot().entries.isEmpty())
        }
    }

    private fun assertCount(strings: Resources, visible: Int, total: Int) {
        rule.onNodeWithText(strings.getString(R.string.verification_journal_count, visible, total))
            .performScrollTo().assertExists()
    }

    private fun selectDay(day: String) {
        click("day-selector")
        click("day-$day")
    }

    private fun click(suffix: String) { node(suffix).performScrollTo().performClick() }
    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
}
