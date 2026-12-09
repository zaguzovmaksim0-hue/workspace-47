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

    @Test fun directJumpRejectsInvalidInputRetriesTargetAndResetsOnNewSource() {
        val bytes = fixture()
        val loads = AtomicInteger()
        PdfPreviewSource(maxBytes = bytes.size) {
            if (loads.incrementAndGet() == 2) error("Fixture fails once")
            bytes.copyOf()
        }.use { first ->
            PdfPreviewSource.copyOf(bytes, bytes.size).use { second ->
                val source = mutableStateOf(first)
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent {
                            JuntaFirmaTheme {
                                Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(source.value) }
                            }
                        }
                    }
                    click("show")
                    awaitPage(1)
                    click("jump")
                    enter("0")
                    click("jump-go")
                    rule.onNodeWithTag("pdf-preview-jump-error", useUnmergedTree = true)
                        .performScrollTo().assertIsDisplayed()
                    assertIndicator(1)
                    assertEquals(1, loads.get())
                    enter("7")
                    click("jump-go")
                    rule.waitUntil(timeoutMillis = 10_000) {
                        rule.onAllNodes(hasTestTag("pdf-preview-failed")).fetchSemanticsNodes().size == 1
                    }
                    assertIndicator(7)
                    assertEquals(2, loads.get())
                    click("retry")
                    awaitPage(7)
                    assertEquals(3, loads.get())
                    click("jump")
                    enter("3")
                    click("jump-cancel")
                    assertIndicator(7)
                    assertEquals(3, loads.get())
                    click("jump")
                    enter("5")
                    rule.runOnIdle { source.value = second }
                    rule.onNodeWithTag("pdf-preview-jump-input").assertDoesNotExist()
                    rule.onNodeWithTag("pdf-preview-page-indicator").assertDoesNotExist()
                    click("show")
                    awaitPage(1)
                }
            }
        }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag("pdf-preview-$tag").performScrollTo().performClick()
    }

    private fun enter(value: String) {
        rule.onNodeWithTag("pdf-preview-jump-input").performScrollTo().performTextReplacement(value)
    }

    private fun assertIndicator(page: Int) {
        rule.onNodeWithTag("pdf-preview-page-indicator")
            .assertTextEquals(context.getString(R.string.pdf_preview_page_indicator, page, 8))
    }

    private fun awaitPage(page: Int) {
        val description = context.getString(R.string.pdf_preview_page_description, page)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-image") and hasContentDescription(description))
                .fetchSemanticsNodes().size == 1
        }
        assertIndicator(page)
    }

    private fun fixture(): ByteArray {
        val pdf = PdfDocument()
        try {
            for (page in 1..8) {
                val sheet = pdf.startPage(PdfDocument.PageInfo.Builder(96, 128, page).create())
                sheet.canvas.drawColor(Color.rgb(page * 25, 30, 90))
                pdf.finishPage(sheet)
            }
            return ByteArrayOutputStream().use { output -> pdf.writeTo(output); output.toByteArray() }
        } finally { pdf.close() }
    }
}
