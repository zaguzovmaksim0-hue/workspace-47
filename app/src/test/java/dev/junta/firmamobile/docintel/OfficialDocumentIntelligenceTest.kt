package dev.junta.firmamobile.docintel

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class OfficialDocumentIntelligenceTest {
    @Before fun setUp() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    @Test fun readsSyntheticRotatedReceiptThroughTheRealSourceBoundary() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val bytes = SyntheticOfficialPdf.create(
                "REQUERIMIENTO DE SUBSANACIÓN\nExpediente: TEST-2026/00124\n" +
                    "En el plazo de 10 días hábiles desde el día siguiente al de la notificación.",
                "CSV: TestA123456789BX",
                rotation = rotation,
            )
            val result = runBlocking { OfficialDocumentIntelligence.read { bytes.inputStream() } }
            val summary = result as DocumentReading.Summary
            assertEquals("rotation=$rotation", OfficialHeading.REQUIREMENT, summary.heading)
            assertEquals(listOf(1, 2), summary.references.map { it.page })
            assertEquals("TestA123456789BX", summary.references.last().value)
            assertEquals(TermAnchor.NOTIFICATION, summary.terms.single().anchor)
        }
    }

    @Test fun aLaterPageRefusalNeverLeaksEarlierFindings() {
        val bytes = SyntheticOfficialPdf.create("CSV: TestA123456789BX", "A".repeat(PdfLimits.PAGE_CHARS + 1))
        val result = runBlocking { OfficialDocumentIntelligence.read { bytes.inputStream() } }
        assertTrue(result is DocumentReading.Unavailable)
        assertEquals(PdfRead.Refusal.LIMIT, (result as DocumentReading.Unavailable).reason)
    }
}
