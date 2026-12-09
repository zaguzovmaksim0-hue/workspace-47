package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.testing.createComposeRule
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "es-rES-w320dp-h640dp")
class Wave20BatchAttentionTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun seededMixedBatchesPreserveOriginalPositionsAndNeverTreatUnknownAsSuccess() {
        val random = Random(2003)
        val successes = listOf("OK", "DONE_AND_SAVED")
        val attention = listOf("ERROR_PRE", "ERROR_POST", "SKIPPED", "NP", "KO",
            "DONE_BUT_NOT_SAVED_YET", "DONE_BUT_ERROR_SAVING", "DONE_BUT_SAVED_SKIPPED",
            "NOT_STARTED", "SAVE_ROLLBACKED")
        val unknown = listOf("UNKNOWN", "FUTURE_STATUS", "CANCELLED")
        val codes = successes + attention + unknown
        repeat(200) { iteration ->
            val pool = if (iteration % 10 == 0) successes else codes
            val sequence = List(random.nextInt(1, 33)) { pool.random(random) }
            val receipt = receipt(sequence)
            val summary = NativeBatchSummary(receipt)
            val expectedIndices = sequence.indices.filter { sequence[it] !in successes }
            assertEquals(sequence.indices.toList(), summary.filteredRows(false).map { it.index })
            assertEquals(receipt.entries, summary.filteredRows(false).map { it.value.entry })
            assertEquals(expectedIndices, summary.filteredRows(true).map { it.index })
            assertEquals(expectedIndices.map { receipt.entries[it] }, summary.filteredRows(true).map { it.value.entry })
            assertEquals(expectedIndices.map { it + 1 }, summary.filteredRows(true).map { it.index + 1 })
            assertEquals(sequence.count { it in successes }, summary.completedCount)
            assertEquals(sequence.count { it in attention }, summary.attentionCount)
            assertEquals(sequence.count { it in unknown }, summary.unknownCount)
            assertEquals(sequence.size, summary.completedCount + summary.attentionCount + summary.unknownCount)
            assertEquals(expectedIndices.isNotEmpty(), summary.defaultAttentionOnly)
            assertTrue(summary.filteredRows(true).none { it.value.status.category == BatchOutcomeCategory.COMPLETED })
        }
    }

    @Test
    fun maximumReceiptComposesOnlyOnePageAndNextPageAtTwoHundredPercent() {
        RuntimeEnvironment.setFontScale(2.0f)
        val receipt = receipt(List(32) { if (it % 2 == 0) "OK" else "UNKNOWN" })
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2.0f)) {
                MaterialTheme {
                    Column(Modifier.widthIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        NativeBatchResultDetails(receipt)
                    }
                }
            }
        }
        rule.onNodeWithTag("native-batch-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("native-batch-filter-attention").assertIsSelected()
        assertRows((1..15 step 2).toSet())
        assertFullText(R.string.wave20_batch_attention_filter)
        assertFullText(R.string.native_batch_id, 2, receipt.entries[1].documentLabel)
        rule.onNodeWithTag("native-batch-technical-1").performScrollTo().performClick()
        assertFullText(R.string.native_batch_status, "UNKNOWN")
        assertFullText(R.string.native_batch_description, "Description 1")
        rule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
        assertRows((1..31 step 2).toSet())
        rule.onNodeWithTag("native-batch-show-more").assertDoesNotExist()
        rule.onNodeWithTag("native-batch-filter-all").performScrollTo().performClick().assertIsSelected()
        assertRows((0..7).toSet())
        repeat(3) { page ->
            rule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
            assertRows((0 until (page + 2) * BATCH_RESULT_PAGE_SIZE).toSet())
        }
        rule.onNodeWithTag("native-batch-show-more").assertDoesNotExist()
        assertFullText(R.string.native_batch_id, 32, receipt.entries[31].documentLabel)
    }

    @Test
    fun allSuccessfulReceiptDefaultsToAllAndAttentionFilterShowsEmptyState() {
        val receipt = receipt(listOf("OK"))
        rule.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    NativeBatchResultDetails(receipt)
                }
            }
        }
        rule.onNodeWithTag("native-batch-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("native-batch-filter-all").assertIsSelected()
        rule.onNodeWithTag("native-batch-result-0").assertExists()
        rule.onNodeWithTag("native-batch-filter-attention").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("native-batch-result-0").assertDoesNotExist()
        rule.onNodeWithText(text(R.string.wave20_batch_attention_empty)).assertExists()
        rule.onNodeWithTag("native-batch-show-more").assertDoesNotExist()
    }

    private fun assertRows(expected: Set<Int>) {
        (0 until 32).forEach { index ->
            val node = rule.onNodeWithTag("native-batch-result-$index")
            if (index in expected) node.assertExists() else node.assertDoesNotExist()
        }
    }

    private fun assertFullText(resource: Int, vararg args: Any) {
        val label = text(resource, *args)
        val node = rule.onNodeWithText(label, useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        assertTrue("Missing text layout: $label", layouts.isNotEmpty())
        layouts.forEach { layout ->
            assertFalse("Clipped text: $label (size=${layout.size}, lines=${layout.lineCount})",
                layout.hasVisualOverflow)
            assertEquals(label, label.length, layout.getLineEnd(layout.lineCount - 1))
        }
    }

    private fun text(resource: Int, vararg args: Any) =
        RuntimeEnvironment.getApplication().getString(resource, *args)

    private fun receipt(codes: List<String>) = NativeBatchReceipt(
        NativeBatchReceipt.Origin.SERVICE,
        codes.mapIndexed { index, code ->
            NativeBatchReceipt.Entry("Documento repetido ${index % 3}.pdf", code, "Description $index")
        },
    )
}
