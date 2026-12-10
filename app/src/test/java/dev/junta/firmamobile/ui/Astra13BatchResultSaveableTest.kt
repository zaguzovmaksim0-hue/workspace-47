package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra13BatchResultSaveableTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun sameReceiptRestoresDisclosureFilterPageAndRowButIdenticalNewReceiptDoesNot() {
        val codes = List(24) { if (it % 2 == 0) "OK" else "KO" }
        val receipt = receipt(codes)
        launchHost().use { scenario ->
            scenario.show(receipt)
            click("details-toggle")
            click("filter-all")
            click("show-more")
            click("technical-10")
            scenario.recreate()
            scenario.show(receipt)
            node("filter-all").assertIsSelected()
            node("result-15").assertExists()
            technicalDescription(10).assertExists()

            // Replacement between saving and restoring is not observable by rememberSaveable inputs alone.
            scenario.recreate()
            scenario.show(receipt(codes))
            node("details").assertDoesNotExist()
            click("details-toggle")
            node("filter-attention").assertIsSelected()
            node("result-15").assertExists()
            node("result-17").assertDoesNotExist()
            technicalDescription(10).assertDoesNotExist()
            scenario.show(receipt)
            node("details").assertDoesNotExist()
            click("details-toggle")
            node("filter-attention").assertIsSelected()
            node("result-17").assertDoesNotExist()
        }
    }

    @Test
    fun seededSelectionsAndDisclosuresStayWithTheirOwnReceipt() {
        val random = Random(130409)
        launchHost().use { scenario ->
            repeat(5) {
                val codes = List(random.nextInt(17, 33)) { listOf("OK", "ERROR_POST", "SKIPPED").random(random) }
                val receipt = receipt(codes)
                scenario.show(receipt)
                click("details-toggle")
                val attention = random.nextBoolean()
                val indices = codes.indices.filter { !attention || codes[it] != "OK" }
                val filter = if (attention) "filter-attention" else "filter-all"
                click(filter)
                if (indices.size > BATCH_RESULT_PAGE_SIZE) click("show-more")
                val page = indices.take(BATCH_RESULT_PAGE_SIZE * 2)
                val index = page.random(random)
                click("technical-$index")
                scenario.recreate()
                scenario.show(receipt)
                node(filter).assertIsSelected()
                node("result-${page.last()}").assertExists()
                technicalDescription(index).assertExists()
                click("details-toggle")
                click("details-toggle")
                node(filter).assertIsSelected()
                node("result-${page.last()}").assertExists()
                technicalDescription(index).assertDoesNotExist()
            }
        }
    }

    @Test
    fun compactPortraitLabelsAndTouchTargetsFit() = checkTouchTargets()

    @Test
    @Config(qualifiers = "eu-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeLabelsAndTouchTargetsFit() = checkTouchTargets()

    private fun checkTouchTargets() {
        val app = RuntimeEnvironment.getApplication()
        val original = app.resources.configuration.fontScale
        RuntimeEnvironment.setFontScale(2f)
        try {
            launchHost().use { scenario ->
                val receipt = receipt(List(24) { if (it % 2 == 0) "OK" else "ERROR_POST" })
                scenario.show(receipt)
                click("details-toggle")
                node("filter-attention").assertIsSelected()
                node("filter-all").assertIsNotSelected()
                for (tag in listOf("details-toggle", "filter-attention", "filter-all", "technical-1", "show-more")) {
                    node(tag).performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                }
                val labels = listOf(R.string.native_batch_details_hide, R.string.wave20_batch_attention_filter,
                    R.string.wave20_batch_all_filter, R.string.wave20_batch_show_more)
                labels.forEach { assertFullText(app.getString(it)) }
                assertFullText(app.getString(R.string.native_batch_id, 2, receipt.entries[1].documentLabel))
            }
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }

    private fun assertFullText(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true).performScrollTo()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertFalse(text, layout.hasVisualOverflow)
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun node(suffix: String) = rule.onNodeWithTag("native-batch-$suffix")
    private fun click(suffix: String) = node(suffix).performScrollTo().performClick()
    private fun technicalDescription(index: Int) = rule.onNodeWithText(
        RuntimeEnvironment.getApplication().getString(R.string.native_batch_description, "Nota $index"),
        useUnmergedTree = true,
    )

    private fun receipt(codes: List<String>) = NativeBatchReceipt(
        NativeBatchReceipt.Origin.SERVICE,
        codes.mapIndexed { index, code ->
            NativeBatchReceipt.Entry("Solicitud de certificación con anexo.pdf", code, "Nota $index")
        },
    )

    private fun launchHost(): ActivityScenario<ComponentActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = ComponentName(context, ComponentActivity::class.java)
        shadowOf(context.packageManager).addActivityIfNotPresent(host)
        return ActivityScenario.launch(Intent().setComponent(host))
    }

    private fun ActivityScenario<ComponentActivity>.show(receipt: NativeBatchReceipt) = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    NativeBatchResultDetails(receipt)
                }
            }
        }
    }
}
