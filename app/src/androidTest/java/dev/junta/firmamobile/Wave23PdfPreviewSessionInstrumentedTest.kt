package dev.junta.firmamobile

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.ui.pdfPreview
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave23PdfPreviewSessionInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun singleThreeAndTwentyPagesReuseSourceAndReleaseNativeDescriptor() {
        val state = mutableStateOf<PdfPreviewSource?>(null)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val density = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 2f)) {
                        JuntaFirmaTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(state.value) }
                        }
                    }
                }
            }
            val baseline = previewFiles() to previewDescriptors()
            for (count in listOf(1, 3, 20)) {
                val bytes = fixture(count)
                val loads = AtomicInteger()
                PdfPreviewSource(maxBytes = bytes.size) {
                    loads.incrementAndGet()
                    bytes.copyOf()
                }.use { source ->
                    rule.runOnIdle { state.value = source }
                    assertEquals(0, loads.get())
                    click("show")
                    awaitPage(1, count)
                    if (count == 1) {
                        rule.onNodeWithTag("pdf-preview-next").assertDoesNotExist()
                    } else {
                        rule.onNodeWithTag("pdf-preview-prev").assertIsNotEnabled()
                        click("next")
                        awaitPage(2, count)
                        click("first")
                        awaitPage(1, count)
                        // Navigation remains usable while a native render is in flight.
                        click("last")
                        click("first")
                        awaitPage(1, count)
                        click("last")
                        awaitPage(count, count)
                    }
                    assertEquals(1, loads.get())
                    rule.runOnIdle { state.value = null }
                    rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                    rule.waitUntil(timeoutMillis = 10_000) {
                        previewFiles() == baseline.first && previewDescriptors() == baseline.second
                    }
                }
            }
        }
    }

    @Test fun retryAtDoubleFontScaleOpensFreshSession() {
        val bytes = fixture(3)
        val calls = AtomicInteger()
        PdfPreviewSource(maxBytes = bytes.size) {
            if (calls.incrementAndGet() == 1) error("fixture open error")
            bytes.copyOf()
        }.use { source ->
            val state = mutableStateOf<PdfPreviewSource?>(source)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        val density = LocalDensity.current.density
                        CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 2f)) {
                            JuntaFirmaTheme {
                                Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(state.value) }
                            }
                        }
                    }
                }
                val baseline = previewFiles() to previewDescriptors()
                click("show")
                rule.waitUntil(timeoutMillis = 10_000) {
                    rule.onAllNodes(hasTestTag("pdf-preview-failed")).fetchSemanticsNodes().size == 1
                }
                rule.onNodeWithTag("pdf-preview-retry").performScrollTo().assertIsDisplayed().performClick()
                awaitPage(1, 3)
                click("last")
                awaitPage(3, 3)
                assertEquals(2, calls.get())
                rule.runOnIdle { state.value = null }
                rule.waitUntil(timeoutMillis = 10_000) {
                    previewFiles() == baseline.first && previewDescriptors() == baseline.second
                }
            }
        }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag("pdf-preview-$tag").performScrollTo().performClick()
    }

    private fun awaitPage(page: Int, count: Int) {
        val description = context.getString(R.string.pdf_preview_page_description, page)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-image") and hasContentDescription(description))
                .fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("pdf-preview-page-indicator")
            .assertTextEquals(context.getString(R.string.pdf_preview_page_indicator, page, count))
    }

    private fun previewFiles(): Set<String> = context.cacheDir.list().orEmpty()
        .filter { it.startsWith("pdf-preview-") }.toSet()

    private fun previewDescriptors(): Set<String> = File("/proc/self/fd").listFiles().orEmpty()
        .mapNotNull { runCatching { Os.readlink(it.path) }.getOrNull() }
        .filter { it.contains("/pdf-preview-") }.toSet()

    private fun fixture(count: Int): ByteArray {
        val pdf = PdfDocument()
        try {
            for (index in 1..count) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(96, 128, index).create())
                page.canvas.drawColor(Color.rgb(index * 10, 30, 90))
                pdf.finishPage(page)
            }
            return ByteArrayOutputStream().use { output -> pdf.writeTo(output); output.toByteArray() }
        } finally {
            pdf.close()
        }
    }
}
