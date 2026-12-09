package dev.junta.firmamobile

import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt.Entry
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt.Origin
import dev.junta.firmamobile.ui.NativeBatchResultDetails
import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeBatchResultDetailsInstrumentedTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val toggle get() = composeRule.onNodeWithTag("native-batch-details-toggle")
    private val details get() = composeRule.onNodeWithTag("native-batch-details")

    @Test
    fun startsCollapsedAndOpeningShowsAttentionThenAllRowsWithTechnicalDetails() {
        val receipt = serviceReceipt()
        withDetails(mutableStateOf(receipt)) { activity ->
            toggle.assertTextEquals(activity.getString(R.string.native_batch_details_show))
            details.assertDoesNotExist()
            composeRule.onNodeWithTag("native-batch-summary").assertExists()
            assertSummary(activity, 1, 2, 0)
            receipt.entries.indices.forEach { index ->
                composeRule.onNodeWithTag("native-batch-result-$index").assertDoesNotExist()
            }
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)

            toggle.performScrollTo().performClick()

            toggle.assertTextEquals(activity.getString(R.string.native_batch_details_hide))
            details.assertExists()
            assertText(activity, R.string.native_batch_origin_service)
            composeRule.onNodeWithTag("native-batch-filter-attention").assertIsSelected()
            composeRule.onNodeWithTag("native-batch-result-0").assertDoesNotExist()
            composeRule.onNodeWithTag("native-batch-result-1").assertExists()
            composeRule.onNodeWithTag("native-batch-result-2").assertExists()
            composeRule.onNodeWithTag("native-batch-filter-all").performScrollTo().performClick().assertIsSelected()
            receipt.entries.forEachIndexed { index, entry ->
                composeRule.onNodeWithTag("native-batch-result-$index").assertExists()
                assertText(activity, R.string.native_batch_id, index + 1, entry.documentLabel)
                composeRule.onNodeWithText(activity.getString(R.string.native_batch_status, entry.statusCode))
                    .assertDoesNotExist()
                openTechnical(index)
                assertText(activity, R.string.native_batch_status, entry.statusCode)
                entry.description?.let { description ->
                    assertText(activity, R.string.native_batch_description, description)
                }
            }
            val children = composeRule.onNodeWithTag("native-batch-result-1").onChildren()
            children.assertCountEquals(4)
            children[1].assertTextEquals(activity.getString(R.string.native_batch_status_pre_failed))
            children[3].assertTextEquals(activity.getString(R.string.native_batch_status, "ERROR_PRE"))
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(6)
            openTechnical(1)
            composeRule.onNodeWithText(activity.getString(R.string.native_batch_status, "ERROR_PRE"))
                .assertDoesNotExist()
        }
    }

    @Test
    fun detailsCanBeCollapsedAgain() {
        val receipt = serviceReceipt()
        withDetails(mutableStateOf(receipt)) { activity ->
            toggle.performScrollTo().performClick()
            details.assertExists()

            toggle.performScrollTo().performClick()

            toggle.assertTextEquals(activity.getString(R.string.native_batch_details_show))
            details.assertDoesNotExist()
            receipt.entries.indices.forEach { index ->
                composeRule.onNodeWithTag("native-batch-result-$index").assertDoesNotExist()
            }
            composeRule.onNodeWithText(
                activity.getString(R.string.native_batch_origin_service),
            ).assertDoesNotExist()
        }
    }

    @Test
    fun changingReceiptResetsExpansionAndShowsTheNewReceiptWhenReopened() {
        val original = serviceReceipt()
        val localEntry = Entry("Local document.pdf", "CUSTOM_STATUS", "Local receipt detail.")
        val current = mutableStateOf(original)
        val replacement = NativeBatchReceipt(Origin.LOCAL, listOf(localEntry))
        withDetails(current) { activity ->
            toggle.performScrollTo().performClick()
            details.assertExists()
            composeRule.onNodeWithTag("native-batch-filter-all").performScrollTo().performClick().assertIsSelected()
            openTechnical(0)

            composeRule.runOnIdle { current.value = replacement }

            toggle.assertTextEquals(activity.getString(R.string.native_batch_details_show))
            details.assertDoesNotExist()
            assertSummary(activity, 0, 0, 1)
            original.entries.indices.forEach { index ->
                composeRule.onNodeWithTag("native-batch-result-$index").assertDoesNotExist()
            }

            toggle.performScrollTo().performClick()

            details.assertExists()
            assertText(activity, R.string.native_batch_origin_local)
            composeRule.onNodeWithTag("native-batch-result-0").assertExists()
            assertText(activity, R.string.native_batch_id, 1, localEntry.documentLabel)
            composeRule.onNodeWithTag("native-batch-filter-attention").assertIsSelected()
            composeRule.onNodeWithText(activity.getString(R.string.native_batch_status, localEntry.statusCode))
                .assertDoesNotExist()
            openTechnical(0)
            assertText(activity, R.string.native_batch_status, localEntry.statusCode)
            assertText(activity, R.string.native_batch_description, localEntry.description!!)
            composeRule.onNodeWithTag("native-batch-result-1").assertDoesNotExist()
            composeRule.onNodeWithTag("native-batch-result-2").assertDoesNotExist()
            composeRule.onNodeWithText(
                activity.getString(R.string.native_batch_origin_service),
            ).assertDoesNotExist()
            composeRule.onNodeWithText(
                activity.getString(R.string.native_batch_id, 1, original.entries[0].documentLabel),
            ).assertDoesNotExist()
        }
    }

    @Test
    fun spanishAtTwoHundredPercentWrapsWithoutClippingAndResetsOnReplacement() {
        val initial = NativeBatchReceipt(
            Origin.SERVICE,
            listOf(Entry("Documento de prueba.pdf", "OK", "Descripción de prueba")),
        )
        val current = mutableStateOf(initial)
        withDetails(current, fontScale = 2f, spanish = true) { context ->
            assertSummary(context, 1, 0, 0)
            assertFullText(context, R.string.wave17_batch_summary_completed, 1)
            assertFullText(context, R.string.wave17_batch_summary_caveat)
            toggle.performScrollTo().performClick()
            assertFullText(context, R.string.wave17_batch_status_ok)
            composeRule.onNodeWithTag("native-batch-filter-all").assertIsSelected()
            openTechnical(0)
            assertFullText(context, R.string.native_batch_status, "OK")
            assertFullText(context, R.string.native_batch_description, "Descripción de prueba")
            toggle.performScrollTo().performClick()
            details.assertDoesNotExist()
            toggle.performScrollTo().performClick()
            composeRule.runOnIdle {
                current.value = NativeBatchReceipt(
                    Origin.LOCAL,
                    listOf(Entry("Otro documento.pdf", "DONE_BUT_NOT_SAVED_YET", null)),
                )
            }
            details.assertDoesNotExist()
            assertSummary(context, 0, 1, 0)
            toggle.performScrollTo().performClick()
            assertFullText(context, R.string.native_batch_status_pending_save)
            composeRule.onNodeWithTag("native-batch-filter-attention").assertIsSelected()
            openTechnical(0)
            assertFullText(context, R.string.native_batch_status, "DONE_BUT_NOT_SAVED_YET")
        }
    }

    @Test
    fun resultCodesAndDescriptionsFitNarrowWidthsAtDoubleScale() {
        val entry = Entry("Documento de prueba.pdf", "DONE_BUT_NOT_SAVED_YET", "Descripción de prueba")
        val receipt = mutableStateOf(NativeBatchReceipt(Origin.SERVICE, listOf(entry)))
        listOf(240.dp, 320.dp).forEach { width ->
            withDetails(receipt, fontScale = 2f, spanish = true, maxWidth = width) { context ->
                toggle.performScrollTo().performClick()
                assertFullText(context, R.string.native_batch_id, 1, entry.documentLabel)
                openTechnical(0)
                assertFullText(context, R.string.native_batch_status, entry.statusCode)
                assertFullText(context, R.string.native_batch_description, checkNotNull(entry.description))
            }
        }
    }

    private fun openTechnical(index: Int) {
        composeRule.onNodeWithTag("native-batch-technical-$index").performScrollTo().performClick()
    }

    private fun assertSummary(context: Context, completed: Int, attention: Int, unknown: Int) {
        assertText(context, R.string.wave17_batch_summary_completed, completed)
        assertText(context, R.string.wave17_batch_summary_attention, attention)
        assertText(context, R.string.wave17_batch_summary_unknown, unknown)
    }

    private fun assertFullText(context: Context, resource: Int, vararg args: Any) {
        val node = composeRule.onNodeWithText(context.getString(resource, *args))
        node.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        assertTrue(layouts.isNotEmpty())
        layouts.forEach { layout ->
            assertFalse("resource=$resource size=${layout.size} paragraph=${layout.multiParagraph.width}x" +
                "${layout.multiParagraph.height} widthOverflow=${layout.didOverflowWidth} " +
                "heightOverflow=${layout.didOverflowHeight}", layout.hasVisualOverflow)
        }
    }

    private fun serviceReceipt() = NativeBatchReceipt(
        Origin.SERVICE,
        listOf(
            Entry("same <b>document</b>.pdf", "DONE_AND_SAVED", "Saved <b>as reported</b>."),
            Entry("same <b>document</b>.pdf", "ERROR_PRE", null),
            Entry("https://example.invalid/document.pdf", "SKIPPED", "Not attempted."),
        ),
    )

    private fun assertText(activity: Context, resource: Int, vararg args: Any) {
        val expected = activity.getString(resource, *args)
        composeRule.onNodeWithText(expected).assertTextEquals(expected)
    }

    private fun withDetails(
        receipt: State<NativeBatchReceipt>,
        fontScale: Float? = null,
        spanish: Boolean = false,
        maxWidth: Dp = 320.dp,
        check: (Context) -> Unit,
    ) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var context: Context
            scenario.onActivity { activity ->
                val configuration = Configuration(activity.resources.configuration)
                if (spanish) configuration.setLocale(Locale.forLanguageTag("es-ES"))
                context = if (spanish) activity.createConfigurationContext(configuration) else activity
                activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(
                        LocalContext provides context,
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(density.density, fontScale ?: density.fontScale),
                    ) {
                        MaterialTheme {
                            Column(Modifier.widthIn(max = maxWidth).verticalScroll(rememberScrollState())) {
                                NativeBatchResultDetails(receipt.value)
                            }
                        }
                    }
                }
            }
            check(context)
        }
    }
}
