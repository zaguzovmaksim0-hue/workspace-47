package dev.junta.firmamobile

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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.ui.pdfPreview
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfPreviewNavigationInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun optInNavigationAndSourceReplacement() {
        val file = File.createTempFile("navigation-fixture", ".pdf", context.cacheDir)
        try {
            val document = PdfDocument()
            try {
                for (page in 1..3) {
                    val sheet = document.startPage(PdfDocument.PageInfo.Builder(96, 128, page).create())
                    sheet.canvas.drawColor(android.graphics.Color.rgb(page * 60, 30, 90))
                    document.finishPage(sheet)
                }
                file.outputStream().use(document::writeTo)
            } finally { document.close() }
            val loads = AtomicInteger()
            PdfPreviewSource(maxBytes = 1024 * 1024) {
                loads.incrementAndGet()
                file.readBytes()
            }.use { first ->
                PdfPreviewSource(maxBytes = 1024 * 1024, load = file::readBytes).use { second ->
                    val state = mutableStateOf(first)
                    ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                        scenario.onActivity { activity -> activity.setContent {
                            JuntaFirmaTheme {
                                Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(state.value) }
                            }
                        } }
                        rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                        rule.onNodeWithTag("pdf-preview-page-indicator").assertDoesNotExist()
                        assertEquals(0, loads.get())
                        rule.onNodeWithTag("pdf-preview-show").performClick()
                        awaitPage(1)
                        rule.onNodeWithTag("pdf-preview-prev").assertIsNotEnabled()
                        rule.onNodeWithTag("pdf-preview-first").assertIsNotEnabled()
                        move("next", 2)
                        move("next", 3)
                        rule.onNodeWithTag("pdf-preview-next").assertIsNotEnabled()
                        rule.onNodeWithTag("pdf-preview-last").assertIsNotEnabled()
                        move("prev", 2)
                        move("first", 1)
                        move("last", 3)
                        rule.runOnIdle { state.value = second }
                        rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                        rule.onNodeWithTag("pdf-preview-page-indicator").assertDoesNotExist()
                        rule.onNodeWithTag("pdf-preview-show").performClick()
                        awaitPage(1)
                    }
                }
            }
        } finally { file.delete() }
    }

    @Test fun corruptPdfShowsErrorAndRetryActuallyReloads() {
        val loads = AtomicInteger()
        PdfPreviewSource(maxBytes = 1024) {
            loads.incrementAndGet()
            "%PDF-1.7\nnot a valid document".toByteArray()
        }.use { source ->
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> activity.setContent {
                    JuntaFirmaTheme { Column { pdfPreview(source) } }
                } }
                rule.onNodeWithTag("pdf-preview-show").performClick()
                awaitFailure()
                assertEquals(1, loads.get())
                rule.onNodeWithTag("pdf-preview-retry").performClick()
                rule.waitUntil(timeoutMillis = 10_000) { loads.get() == 2 }
                awaitFailure()
                rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                assertEquals(2, loads.get())
            }
        }
    }

    private fun move(action: String, page: Int) {
        rule.onNodeWithTag("pdf-preview-$action").performClick()
        awaitPage(page)
    }

    private fun awaitPage(page: Int) {
        val description = context.getString(R.string.pdf_preview_page_description, page)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-image") and hasContentDescription(description))
                .fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("pdf-preview-image").assertIsDisplayed()
        rule.onNodeWithTag("pdf-preview-page-indicator")
            .assertTextEquals(context.getString(R.string.pdf_preview_page_indicator, page, 3))
    }

    private fun awaitFailure() {
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-failed")).fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("pdf-preview-failed").assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.pdf_preview_failed))
        rule.onNodeWithTag("pdf-preview-retry").assertIsDisplayed()
    }
}
