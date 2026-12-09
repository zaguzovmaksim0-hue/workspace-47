package dev.junta.firmamobile

import android.content.res.Resources
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.VerificationJournalState
import dev.junta.firmamobile.ui.history.verificationJournalContent
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val original = shell("settings get system font_scale").trim()
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        val originalScale = instrumentation.targetContext.resources.configuration.fontScale
        try {
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0.01f)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == 2f
            }
            exerciseJournal()
        } finally {
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            val restored = shell("settings get system font_scale").trim()
            if (original == "null") assertEquals("null", restored)
            else assertEquals(original.toFloat(), restored.toFloat(), 0f)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseJournal() {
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
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                var actual = 0f
                scenario.onActivity { actual = it.resources.configuration.fontScale }
                actual == 2f
            }
            lateinit var strings: Resources
            scenario.onActivity { activity ->
                assertEquals(2f, activity.resources.configuration.fontScale, 0f)
                strings = activity.resources
                activity.setContent {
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
            assertCount(strings, 3)
            assertLabel("kind-label", strings.getString(R.string.wave25_journal_kind_label,
                strings.getString(R.string.wave25_journal_kind_all)))
            assertLabel("row-kind-3", strings.getString(R.string.wave25_journal_kind_countersign))
            assertLabel("row-kind-2", strings.getString(R.string.wave25_journal_kind_verify))
            assertLabel("row-kind-1", strings.getString(R.string.wave25_journal_kind_sign))
            (1..3).forEach { assertTextWithin("row-$it") }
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
            click("filter-ALL")
            click("kind-selector")
            node("kind-ALL").performScrollTo().assertIsSelected()
            click("kind-ALL")
            click("day-selector")
            node("day-all").performScrollTo().assertIsSelected()
            click("day-all")

            assertSingleKind(strings, "VERIFY", 2)
            assertSingleKind(strings, "COUNTERSIGN", 3)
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
        assertTextLayout(label)
    }

    private fun assertSingleKind(strings: Resources, kind: String, sequence: Int) {
        select("kind", kind)
        assertCount(strings, 1)
        assertTextWithin("row-$sequence")
        (1..3).filter { it != sequence }.forEach { node("row-$it").assertDoesNotExist() }
    }

    private fun assertTextWithin(suffix: String) {
        val matcher = hasAnyAncestor(hasTestTag("verification-journal-$suffix")) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val texts = rule.onAllNodes(matcher, useUnmergedTree = true)
        val count = texts.fetchSemanticsNodes().size
        assertTrue("No text found in $suffix", count > 0)
        repeat(count) { index -> assertTextLayout(texts[index].performScrollTo().assertIsDisplayed()) }
    }

    private fun assertTextLayout(label: SemanticsNodeInteraction) {
        val layouts = mutableListOf<TextLayoutResult>()
        val semantics = label.fetchSemanticsNode()
        val action = semantics.config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle {
            assertTrue(action(layouts))
            assertTrue(layouts.isNotEmpty())
            layouts.forEach { assertFalse("Text overflow: " + it.layoutInput.text, it.hasVisualOverflow) }
            val bounds = semantics.boundsInRoot
            assertTrue("Text clipped horizontally", bounds.width + 1f >= semantics.size.width)
            assertTrue("Text clipped vertically", bounds.height + 1f >= semantics.size.height)
        }
    }

    private fun assertCount(strings: Resources, count: Int) {
        rule.onNodeWithText(strings.getString(R.string.verification_journal_count, count, 3))
            .performScrollTo().assertIsDisplayed()
    }

    private fun select(selector: String, option: String) {
        click("$selector-selector")
        click("$selector-$option")
    }

    private fun click(suffix: String) {
        node(suffix).performScrollTo().assertIsDisplayed().assertHasClickAction()
        assertTextWithin(suffix)
        node(suffix).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
