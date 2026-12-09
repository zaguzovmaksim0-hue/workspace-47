package dev.junta.firmamobile

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.ui.pdfPreview
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave18PdfPageJumpInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun directJumpsRejectInvalidInputReuseSessionAndResetOnNewSource() {
        val bytes = fixture()
        val replacement = fixture(3)
        val loads = AtomicInteger()
        val replacementLoads = AtomicInteger()
        PdfPreviewSource(maxBytes = bytes.size) {
            loads.incrementAndGet()
            bytes.copyOf()
        }.use { first ->
            PdfPreviewSource(maxBytes = replacement.size) {
                replacementLoads.incrementAndGet()
                replacement.copyOf()
            }.use { second ->
                val source = mutableStateOf(first)
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent {
                            JuntaFirmaTheme {
                                Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(source.value) }
                            }
                        }
                    }
                    assertEquals(0, loads.get())
                    click("show")
                    awaitPage(1)
                    assertBoundary("first", "prev")
                    click("jump")
                    for (invalid in listOf("", "0", "9", "-1", "1x", "2147483648")) {
                        enter(invalid)
                        click("jump-go")
                        rule.onNodeWithTag("pdf-preview-jump-error", useUnmergedTree = true)
                            .performScrollTo().assertIsDisplayed()
                        assertIndicator(1)
                        assertEquals(1, loads.get())
                    }
                    enter("7")
                    click("jump-go")
                    awaitPage(7)
                    assertEquals(1, loads.get())
                    click("jump")
                    enter("3")
                    click("jump-cancel")
                    awaitPage(7)
                    assertEquals(1, loads.get())
                    click("next")
                    awaitPage(8)
                    assertBoundary("next", "last")
                    click("jump")
                    enter("1")
                    click("jump-go")
                    awaitPage(1)
                    assertBoundary("first", "prev")
                    click("jump")
                    enter("6")
                    click("jump-go")
                    awaitPage(6)
                    assertEquals(1, loads.get())
                    click("jump")
                    enter("5")
                    rule.runOnIdle { source.value = second }
                    rule.onNodeWithTag("pdf-preview-jump-input").assertDoesNotExist()
                    rule.onNodeWithTag("pdf-preview-page-indicator").assertDoesNotExist()
                    rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                    assertEquals(0, replacementLoads.get())
                    click("show")
                    awaitPage(1, 3)
                    click("jump")
                    enter("3")
                    click("jump-go")
                    awaitPage(3, 3)
                    assertBoundary("next", "last")
                    assertEquals(1, loads.get())
                    assertEquals(1, replacementLoads.get())
                }
            }
        }
    }

    @Test fun initialMaterializationFailureRetriesAndRendersRequestedPage() {
        val bytes = fixture()
        val loads = AtomicInteger()
        PdfPreviewSource(maxBytes = bytes.size) {
            if (loads.incrementAndGet() == 1) error("Fixture fails on first open")
            bytes.copyOf()
        }.use { source ->
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        JuntaFirmaTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(source) }
                        }
                    }
                }
                click("show")
                rule.waitUntil(timeoutMillis = 10_000) {
                    rule.onAllNodes(hasTestTag("pdf-preview-failed")).fetchSemanticsNodes().size == 1
                }
                rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                rule.onNodeWithTag("pdf-preview-page-indicator").assertDoesNotExist()
                assertEquals(1, loads.get())
                click("retry")
                awaitPage(1)
                rule.onNodeWithTag("pdf-preview-failed").assertDoesNotExist()
                assertEquals(2, loads.get())
                click("jump")
                enter("7")
                click("jump-go")
                awaitPage(7)
                assertEquals(2, loads.get())
            }
        }
    }

    private fun assertBoundary(vararg tags: String) {
        for (tag in tags) {
            rule.onNodeWithTag("pdf-preview-$tag").performScrollTo().assertIsNotEnabled()
        }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag("pdf-preview-$tag").performScrollTo().performClick()
    }

    private fun enter(value: String) {
        rule.onNodeWithTag("pdf-preview-jump-input").performScrollTo().performTextReplacement(value)
    }

    private fun assertIndicator(page: Int, count: Int = 8) {
        rule.onNodeWithTag("pdf-preview-page-indicator")
            .assertTextEquals(context.getString(R.string.pdf_preview_page_indicator, page, count))
    }

    private fun awaitPage(page: Int, count: Int = 8) {
        val description = context.getString(R.string.pdf_preview_page_description, page)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-image") and hasContentDescription(description))
                .fetchSemanticsNodes().size == 1
        }
        assertIndicator(page, count)
    }

    private fun fixture(count: Int = 8): ByteArray {
        val pdf = PdfDocument()
        try {
            for (page in 1..count) {
                val sheet = pdf.startPage(PdfDocument.PageInfo.Builder(96, 128, page).create())
                sheet.canvas.drawColor(Color.rgb(page * 25, 30, 90))
                pdf.finishPage(sheet)
            }
            return ByteArrayOutputStream().use { output -> pdf.writeTo(output); output.toByteArray() }
        } finally { pdf.close() }
    }
}
