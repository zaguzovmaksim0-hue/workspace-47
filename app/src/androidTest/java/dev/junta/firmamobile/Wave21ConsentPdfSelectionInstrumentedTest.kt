package dev.junta.firmamobile

import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.ui.CONSENT_ARM_DELAY_MS
import dev.junta.firmamobile.ui.NativeAfirmaConsentDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave21ConsentPdfSelectionInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun twentySparsePdfsAtDoubleScaleLoadOnlyExplicitlyRequestedSource() {
        val bytes = fixture()
        val indices = (0 until 40 step 2).toList().reversed()
        val loads = indices.associateWith { AtomicInteger() }
        val previews = indices.associateWith { index ->
            PdfPreviewSource(maxBytes = bytes.size) {
                loads.getValue(index).incrementAndGet()
                bytes.copyOf()
            }
        }
        val decisions = mutableListOf<String>()
        val prompt = AfirmaConsentPrompt(
            token = UUID(21, 1),
            details = AfirmaConsentDetails("https://portal.example", "https://firma.example",
                "batch", "Batch", "SHA256withRSA", bytes.size, null, batchItems = 40),
            phase = AfirmaConsentPhase.REVIEW, certificateOwner = "Demo", problem = null,
            pdfPreviews = previews,
        )
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                lateinit var activity: ComponentActivity
                scenario.onActivity {
                    activity = it
                    it.setContent {
                        CompositionLocalProvider(
                            LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                        ) {
                            JuntaFirmaTheme {
                                NativeAfirmaConsentDialog(prompt, { decisions += "confirm" }, {},
                                    { decisions += "cancel" }, {})
                            }
                        }
                    }
                }
                fun assertCurrent(index: Int) {
                    rule.onNodeWithTag("native-pdf-choose").performScrollTo().assertIsDisplayed()
                        .assertTextEquals(activity.getString(R.string.wave21_consent_pdf_current, index + 1))
                }
                assertCurrent(0)
                rule.onNodeWithTag("native-pdf-prev").assertIsNotEnabled()
                click("native-pdf-next")
                assertCurrent(2)
                click("native-pdf-prev")
                assertCurrent(0)
                click("native-pdf-choose")
                rule.onNodeWithTag("native-pdf-option-0").performScrollTo().assertIsSelected()
                click("native-pdf-option-38")
                assertCurrent(38)
                rule.onNodeWithTag("native-pdf-next").assertIsNotEnabled()
                assertEquals(0, loads.values.sumOf { it.get() })
                showPreview()
                assertEquals(1, loads.getValue(38).get())
                click("native-pdf-prev")
                assertCurrent(36)
                rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                assertEquals(1, loads.values.sumOf { it.get() })
                showPreview()
                assertEquals(1, loads.getValue(36).get())
                assertEquals(2, loads.values.sumOf { it.get() })
                rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
                rule.onNodeWithTag("native-afirma-confirm").assertIsDisplayed().assertIsEnabled()
                rule.onNodeWithTag("native-afirma-cancel").assertIsDisplayed().assertIsEnabled()
                rule.runOnIdle { assertEquals(emptyList<String>(), decisions) }
            }
        } finally {
            previews.values.forEach(PdfPreviewSource::close)
        }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun showPreview() {
        click("pdf-preview-show")
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-image")).fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("pdf-preview-image").performScrollTo().assertIsDisplayed()
    }

    private fun fixture(): ByteArray {
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(96, 128, 1).create())
            page.canvas.drawColor(android.graphics.Color.WHITE)
            pdf.finishPage(page)
            return ByteArrayOutputStream().use { out -> pdf.writeTo(out); out.toByteArray() }
        } finally {
            pdf.close()
        }
    }
}
