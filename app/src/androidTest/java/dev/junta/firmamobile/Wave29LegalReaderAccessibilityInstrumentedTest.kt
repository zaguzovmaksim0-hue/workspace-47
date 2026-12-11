package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.LegalInformationDialog
import dev.junta.firmamobile.ui.legalTextChunks
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave29LegalReaderAccessibilityInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val reader get() = rule.onNodeWithTag("legal-document-text")
    private val licenses get() = rule.onNodeWithTag("legal-license-list")
    private val back get() = rule.onNodeWithContentDescription(context.getString(R.string.legal_back))

    @Test
    fun bundledDocumentsAtNormalFont() = withSystemFontScale(1f) { exerciseLayouts(1f) }

    @Test
    fun bundledDocumentsAtDoubleFont() = withSystemFontScale(2f) { exerciseLayouts(2f) }

    @Test
    fun controlledLoadingAnnouncesReadingAndKeepsTitleAndBack() = withSystemFontScale(2f) {
        val gate = CompletableDeferred<Unit>()
        val title = context.getString(R.string.legal_privacy)
        val asset = "legal/privacy.txt"
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            awaitActivityFontScale(scenario, 2f)
            val visible = mutableStateOf(true)
            scenario.onActivity { activity ->
                activity.setContent {
                    JuntaFirmaTheme {
                        if (visible.value) {
                            LegalInformationDialog(
                                modifier = Modifier.width(320.dp).fillMaxHeight(),
                                documentSource = { sourceContext, selectedAsset, _ ->
                                    assertEquals(asset, selectedAsset)
                                    gate.await()
                                    sourceContext.assets.open(selectedAsset).bufferedReader().use { it.readText() }
                                },
                                onDismiss = { visible.value = false },
                            )
                        }
                    }
                }
            }
            assertDialog(320.dp, 2f)
            openMenuItem(title)
            assertTitle(title, 2f)
            reader.performScrollToIndex(1)
            rule.onNodeWithTag("legal-loading").assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
                ))
                .assert(SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf(context.getString(R.string.local_signing_loading)),
                ))
            assertBack()
            gate.complete(Unit)
            assertBody(asset)
            rule.onNodeWithTag("legal-loading").assertDoesNotExist()
            back.performClick()
            rule.onNodeWithTag("legal-document-text").assertDoesNotExist()
            closeDialog()
        }
    }

    private fun exerciseLayouts(fontScale: Float) {
        val documents = bundledDocuments()
        // A fixed seed replays the same sequence at both sizes and both real font scales.
        val dependencyDocuments = documents.drop(10)
        val longest = dependencyDocuments.maxBy { it.title.length }
        val sequence = listOf(documents[5], longest) +
            dependencyDocuments.filterNot { it == longest }.shuffled(Random(2903)).take(5)
        for (width in listOf<Dp?>(null, 320.dp)) {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                awaitActivityFontScale(scenario, fontScale)
                val visible = mutableStateOf(true)
                scenario.onActivity { activity ->
                    activity.setContent {
                        JuntaFirmaTheme {
                            if (visible.value) {
                                val modifier = if (width == null) Modifier.fillMaxSize()
                                else Modifier.width(width).fillMaxHeight()
                                LegalInformationDialog(modifier = modifier, onDismiss = { visible.value = false })
                            }
                        }
                    }
                }
                assertDialog(width, fontScale)
                openMenuItem(context.getString(R.string.legal_privacy))
                assertTitle(context.getString(R.string.legal_privacy), fontScale)
                assertBody("legal/privacy.txt")
                assertBack()
                back.performClick()

                openMenuItem(context.getString(R.string.legal_licenses))
                awaitTag("legal-license-list")
                for (document in sequence) {
                    licenses.performScrollToIndex(document.index)
                    val row = rule.onNode(hasText(document.title) and hasAnyAncestor(hasTestTag("legal-license-list")))
                    row.assertIsDisplayed().assertHasClickAction()
                    val position = listPosition()
                    row.performClick()
                    assertTitle(
                        document.title, fontScale,
                        expectMoreThanTwoLines = document == longest && width == 320.dp && fontScale == 2f,
                    )
                    assertBody(document.asset)
                    assertBack()
                    back.performClick()
                    awaitTag("legal-license-list")
                    assertEquals(
                        "List lost its scroll position for ${document.asset}", position, listPosition(), 0.00001f,
                    )
                    row.assertIsDisplayed()
                }
                back.performClick()
                closeDialog()
            }
        }
    }

    private fun assertDialog(width: Dp?, fontScale: Float) {
        val dialog = rule.onNodeWithTag("legal-information-dialog").assertIsDisplayed()
        assertEquals(fontScale, dialog.fetchSemanticsNode().layoutInfo.density.fontScale, 0.01f)
        if (width != null) assertEquals(width.value, dialog.getUnclippedBoundsInRoot().width.value, 1f)
    }

    private fun assertTitle(expected: String, fontScale: Float, expectMoreThanTwoLines: Boolean = false) {
        val heading = rule.onNodeWithTag("legal-document-title").assertIsDisplayed()
        heading.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assert(hasText(expected))
            .assert(hasAnyAncestor(hasTestTag("legal-document-text")))
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertCountEquals(1)
        rule.onAllNodes(hasText(expected)).assertCountEquals(1)
        assertEquals(fontScale, heading.fetchSemanticsNode().layoutInfo.density.fontScale, 0.01f)
        val results = mutableListOf<TextLayoutResult>()
        heading.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(1, results.size)
        val layout = results.single()
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        // Assert actual coverage and bounds, including ellipsis and vertical clipping.
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized text: $expected", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $expected", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $expected", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $expected", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $expected", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        assertEquals(expected.length, layout.getLineEnd(layout.lineCount - 1))
        if (expectMoreThanTwoLines) assertTrue("Expected a genuinely long heading", layout.lineCount > 2)
    }

    private fun assertBody(asset: String) {
        val text = context.assets.open(asset).bufferedReader().use { it.readText() }
        val chunks = legalTextChunks(text)
        assertTrue("Expected a nonempty bundled document: $asset", chunks.isNotEmpty())
        reader.assert(hasScrollAction()).performScrollToIndex(1)
        awaitTag("legal-document-chunk-0")
        reader.performScrollToIndex(1)
        rule.onNodeWithTag("legal-document-chunk-0").assertIsDisplayed().assert(hasText(chunks.first()))
        reader.performScrollToIndex(chunks.size)
        rule.onNodeWithTag("legal-document-chunk-${chunks.lastIndex}")
            .assertIsDisplayed().assert(hasText(chunks.last()))
        if (chunks.size > 10) {
            val range = reader.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue("Long document did not scroll", rule.runOnIdle { range.value() } > 0f)
        }
    }

    private fun assertBack() {
        val label = context.getString(R.string.legal_back)
        rule.onAllNodes(hasContentDescription(label)).assertCountEquals(1)
        back.assertIsDisplayed().assertHasClickAction()
        val bounds = back.getUnclippedBoundsInRoot()
        assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
    }

    private fun openMenuItem(title: String) {
        rule.onNodeWithText(title).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun closeDialog() {
        rule.onNodeWithContentDescription(context.getString(R.string.close))
            .assertIsDisplayed().assertHasClickAction().performClick()
        rule.onNodeWithTag("legal-information-dialog").assertDoesNotExist()
    }

    private fun awaitTag(tag: String) {
        rule.waitUntil(TIMEOUT) { rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun listPosition(): Float {
        val range = licenses.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        return rule.runOnIdle { range.value() }
    }

    private fun bundledDocuments(): List<Document> {
        val manifest = context.assets.open("legal/documents.json").bufferedReader().use { JSONArray(it.readText()) }
        return List(manifest.length()) { index ->
            val entry = manifest.getJSONObject(index)
            val asset = entry.getString("asset")
            val title = if (asset == "legal/upstream/pdfbox-LICENSE.txt") {
                context.getString(R.string.legal_title_pdfbox_license)
            } else entry.getString("title")
            Document(index, asset, title)
        }
    }

    private fun withSystemFontScale(scale: Float, block: () -> Unit) {
        val originalRaw = shell("settings --user current get system font_scale")
        val original = originalRaw.trim()
        check(original == "null" || original.toFloatOrNull()?.let { it.isFinite() && it > 0f } == true)
        val originalScale = original.toFloatOrNull() ?: 1f
        try {
            shell("settings --user current put system font_scale $scale")
            assertEquals(scale, shell("settings --user current get system font_scale").trim().toFloat(), 0f)
            // The inactive application context can retain an old configuration on API 36.
            // Each launched activity waits for its real native scale before composing.
            block()
        } finally {
            val restore = if (original == "null") "settings --user current delete system font_scale"
            else "settings --user current put system font_scale $original"
            shell(restore)
            assertEquals(
                "Raw font_scale restoration failed", originalRaw,
                shell("settings --user current get system font_scale"),
            )
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                awaitActivityFontScale(scenario, originalScale)
            }
        }
    }

    private fun awaitActivityFontScale(scenario: ActivityScenario<ComponentActivity>, scale: Float) {
        rule.waitUntil(TIMEOUT) {
            var ready = false
            scenario.onActivity { activity ->
                ready = abs(activity.resources.configuration.fontScale - scale) < 0.01f
            }
            ready
        }
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private data class Document(val index: Int, val asset: String, val title: String)

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
