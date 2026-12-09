package dev.junta.firmamobile

import android.content.Context
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt.Entry
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt.Origin
import dev.junta.firmamobile.ui.NativeBatchResultDetails
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import org.junit.Assert.assertEquals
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

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun reviewFilterAndPageDepthSurviveCollapseButResetOnFilterOrReceiptChange() {
        val current = mutableStateOf(mixedReceipt(0))
        val model = ReviewModel()
        withDetails(current) { context ->
            assertReview(context, model)
            regressionSteps().forEach { action ->
                applyReviewAction(current, model, action)
                assertReview(context, model)
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun seededReviewTransitionsAt320dpAndRealSystemFontScales() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseSeededReview(scale)
            }
        } finally {
            shell(
                if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original",
            )
            assertEquals(original, shell("settings get system font_scale").trim())
            composeRule.waitUntil(timeoutMillis = 10_000) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseSeededReview(scale: Float) {
        val current = mutableStateOf(mixedReceipt(0))
        val model = ReviewModel()
        val random = Random(3004)
        withNativeDetails(current, scale) { context ->
            assertReview(context, model)
            regressionSteps().forEach { action ->
                applyReviewAction(current, model, action)
                assertReview(context, model)
            }
            repeat(40) { step ->
                val choices = mutableListOf(ReviewAction.TOGGLE, ReviewAction.REPLACE)
                if (model.expanded) {
                    choices += listOf(ReviewAction.ALL, ReviewAction.ATTENTION)
                    if (model.limit < model.eligible().size) choices += ReviewAction.MORE
                }
                val action = choices[random.nextInt(choices.size)]
                try {
                    applyReviewAction(current, model, action)
                    assertReview(context, model)
                } catch (error: AssertionError) {
                    throw AssertionError("seed=3004 scale=$scale step=$step action=$action model=$model", error)
                }
            }
        }
    }

    private enum class ReviewAction { TOGGLE, ALL, ATTENTION, MORE, REPLACE }

    // Explicit coverage before the random walk: retain both filters, reset in both
    // directions, reselect an active filter, exhaust a page list, replace while open/closed.
    private fun regressionSteps() = listOf(
        ReviewAction.TOGGLE,
        ReviewAction.ALL,
        ReviewAction.MORE,
        ReviewAction.TOGGLE,
        ReviewAction.TOGGLE,
        ReviewAction.ALL,
        ReviewAction.MORE,
        ReviewAction.ATTENTION,
        ReviewAction.MORE,
        ReviewAction.MORE,
        ReviewAction.TOGGLE,
        ReviewAction.TOGGLE,
        ReviewAction.ALL,
        ReviewAction.MORE,
        ReviewAction.REPLACE,
        ReviewAction.TOGGLE,
        ReviewAction.MORE,
        ReviewAction.TOGGLE,
        ReviewAction.REPLACE,
        ReviewAction.TOGGLE,
    )

    private data class ReviewModel(
        var generation: Int = 0,
        var expanded: Boolean = false,
        var attention: Boolean = true,
        var limit: Int = 8,
    ) {
        // Independent oracle: fixtures have one completed row in every group of four.
        fun eligible() = (0 until 24).filter { !attention || (it + generation) % 4 != 0 }

        fun select(value: Boolean) {
            if (value != attention) limit = 8
            attention = value
        }

        fun replace() {
            generation++
            expanded = false
            attention = true
            limit = 8
        }
    }

    private fun mixedReceipt(generation: Int) = NativeBatchReceipt(
        if (generation % 2 == 0) Origin.SERVICE else Origin.LOCAL,
        List(24) { index ->
            val status = listOf("OK", "ERROR_PRE", "CUSTOM_STATUS", "SKIPPED")[(index + generation) % 4]
            Entry("Receipt $generation / Document $index.pdf", status, null)
        },
    )

    private fun applyReviewAction(
        current: MutableState<NativeBatchReceipt>,
        model: ReviewModel,
        action: ReviewAction,
    ) {
        when (action) {
            ReviewAction.TOGGLE -> {
                toggle.performScrollTo().performClick()
                model.expanded = !model.expanded
            }
            ReviewAction.ALL, ReviewAction.ATTENTION -> {
                val attention = action == ReviewAction.ATTENTION
                val tag = if (attention) "native-batch-filter-attention" else "native-batch-filter-all"
                composeRule.onNodeWithTag(tag).performScrollTo().performClick()
                model.select(attention)
            }
            ReviewAction.MORE -> {
                composeRule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
                model.limit += 8
            }
            ReviewAction.REPLACE -> {
                model.replace()
                val replacement = mixedReceipt(model.generation)
                composeRule.runOnIdle { current.value = replacement }
            }
        }
    }

    private fun assertReview(context: Context, model: ReviewModel) {
        val toggleResource = if (model.expanded) R.string.native_batch_details_hide
        else R.string.native_batch_details_show
        toggle.assertTextEquals(context.getString(toggleResource))
        val expected = if (model.expanded) model.eligible().take(model.limit) else emptyList()
        val row = SemanticsMatcher("batch result row") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("native-batch-result-") == true
        }
        val tags = composeRule.onAllNodes(row, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }.sorted()
        assertEquals(model.toString(), expected.map { "native-batch-result-$it" }.sorted(), tags)
        val attention = composeRule.onNodeWithTag("native-batch-filter-attention")
        val all = composeRule.onNodeWithTag("native-batch-filter-all")
        val more = composeRule.onNodeWithTag("native-batch-show-more")
        if (!model.expanded) {
            details.assertDoesNotExist()
            attention.assertDoesNotExist()
            all.assertDoesNotExist()
            more.assertDoesNotExist()
        } else {
            details.assertExists()
            if (model.attention) {
                attention.assertIsSelected()
                all.assertIsNotSelected()
            } else {
                all.assertIsSelected()
                attention.assertIsNotSelected()
            }
            if (model.eligible().size > model.limit) more.assertExists() else more.assertDoesNotExist()
            val first = expected.first()
            val label = "Receipt ${model.generation} / Document $first.pdf"
            assertText(context, R.string.native_batch_id, first + 1, label)
        }
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun withNativeDetails(
        receipt: State<NativeBatchReceipt>,
        scale: Float,
        check: (Context) -> Unit,
    ) {
        val nativeScale = AtomicReference<Float>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            composeRule.waitUntil(timeoutMillis = 10_000) {
                var actual = 0f
                scenario.onActivity { actual = it.resources.configuration.fontScale }
                actual == scale
            }
            lateinit var context: Context
            scenario.onActivity { activity ->
                context = activity
                // No synthetic density/configuration: retain Android's native font conversion.
                activity.setContent {
                    val actual = LocalDensity.current.fontScale
                    SideEffect { nativeScale.set(actual) }
                    MaterialTheme {
                        Column(
                            Modifier.widthIn(max = 320.dp).testTag("batch-review-host")
                                .verticalScroll(rememberScrollState()),
                        ) {
                            NativeBatchResultDetails(receipt.value)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            assertEquals(scale, checkNotNull(nativeScale.get()), 0f)
            val bounds = composeRule.onNodeWithTag("batch-review-host").getUnclippedBoundsInRoot()
            assertEquals(320f, bounds.width.value, 1f)
            check(context)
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
