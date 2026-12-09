package dev.junta.firmamobile

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave25JournalKindFilterInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun threeFiltersResetAndFullExportAt320DpAnd200Percent() {
        val zone = ZoneId.of("Europe/Madrid")
        val today = LocalDate.of(2026, 10, 25)
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.SIGN, LocalOutcome.COMPLETED, today.atStartOfDay(zone).toInstant())
            append(OperationKind.VERIFY, LocalOutcome.FAILED, today.atStartOfDay(zone).toInstant())
            append(OperationKind.COUNTERSIGN, LocalOutcome.COMPLETED, today.minusDays(1).atStartOfDay(zone).toInstant())
        }
        val snapshot = journal.snapshot()
        val original = OperationJournalJson.toUtf8(snapshot)
        var exported: ByteArray? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                        MaterialTheme {
                            Box(Modifier.size(320.dp, 480.dp)) {
                                verificationJournalContent(
                                    VerificationJournalState(snapshot), zone, today,
                                    onExport = { exported = OperationJournalJson.toUtf8(snapshot) },
                                    onClear = { false },
                                )
                            }
                        }
                    }
                }
            }
            assertCount(strings, 3)
            assertLabel("kind-label", strings.getString(R.string.wave25_journal_kind_label,
                strings.getString(R.string.wave25_journal_kind_all)))
            assertLabel("row-kind-3", strings.getString(R.string.wave25_journal_kind_countersign))
            assertLabel("row-kind-2", strings.getString(R.string.wave25_journal_kind_verify))
            assertLabel("row-kind-1", strings.getString(R.string.wave25_journal_kind_sign))
            select("day", "today")
            select("kind", "SIGN")
            assertLabel("kind-label", strings.getString(R.string.wave25_journal_kind_label,
                strings.getString(R.string.wave25_journal_kind_sign)))
            assertCount(strings, 1)
            click("filter-COMPLETED")
            assertCount(strings, 1)
            node("row-1").performScrollTo().assertIsDisplayed()
            node("row-2").assertDoesNotExist()
            node("row-3").assertDoesNotExist()
            click("export")
            assertArrayEquals(original, requireNotNull(exported))
            click("filter-FAILED")
            assertCount(strings, 0)
            click("reset-filters")
            assertCount(strings, 3)
            node("filter-ALL").performScrollTo().assertIsSelected()
            click("kind-selector")
            node("kind-ALL").performScrollTo().assertIsSelected().performClick()
            click("day-selector")
            node("day-all").performScrollTo().assertIsSelected().performClick()

            select("kind", "BATCH")
            assertCount(strings, 0)
            click("reset-filters")
            click("filter-CANCELLED")
            assertCount(strings, 0)
            click("reset-filters")
            assertCount(strings, 3)
            assertArrayEquals(original, OperationJournalJson.toUtf8(journal.snapshot()))
        }
    }

    private fun assertLabel(suffix: String, value: String) {
        val label = rule.onNodeWithTag("verification-journal-$suffix", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed().assertTextEquals(value)
        val layouts = mutableListOf<TextLayoutResult>()
        val action = label.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(action(layouts)) }
        assertFalse(layouts.single().hasVisualOverflow)
    }

    private fun assertCount(strings: Resources, count: Int) {
        rule.onNodeWithText(strings.getString(R.string.verification_journal_count, count, 3))
            .performScrollTo().assertIsDisplayed()
    }

    private fun select(selector: String, option: String) {
        click("$selector-selector")
        click("$selector-$option")
    }

    private fun click(suffix: String) { node(suffix).performScrollTo().performClick() }
    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
}
