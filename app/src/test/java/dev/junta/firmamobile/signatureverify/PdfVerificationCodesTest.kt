package dev.junta.firmamobile.signatureverify

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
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
class PdfVerificationCodesTest {
    @Before fun resources() = PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())

    @Test fun codesComeFromCompressedPageTextNotSignatureMetadataOrRawByteSearch() {
        val code = "AB12CD34EF56GH78"
        for (rotation in listOf(0, 90, 180, 270)) {
            val pdf = SyntheticPades.document("Agencia Tributaria\nCódigo Seguro de Verificación: $code", rotation)
            val original = pdf.copyOf()
            val result = CsvReview.inspect(pdf)
            assertEquals(CodeScan.COMPLETE, result.status)
            val item = result.codes.single()
            assertEquals(code, item.code)
            assertEquals(1, item.page)
            assertEquals(Checker.AEAT, item.checkerHint)
            assertArrayEquals(original, pdf)
        }
        val note = SyntheticPades.document("No code") + "\n% AEAT\n% CSV: $code\n".toByteArray()
        assertTrue(CsvReview.inspect(note).codes.isEmpty())
    }

    @Test fun signedAndUnsignedInputsHaveTheSameNonAuthoritativeRecognitionOnly() {
        val pdf = SyntheticPades.document("SEPE\nCSV: " + "A1b".repeat(11))
        val signed = SyntheticPades.sign(pdf, elliptic = true)
        val changed = SyntheticPades.unsignedUpdate(signed)
        for (bytes in listOf(pdf, signed, changed)) {
            assertEquals(Checker.SEPE, CsvReview.inspect(bytes).codes.single().checkerHint)
        }
        assertEquals(PdfIntegrity.COVERED_BY_SIGNATURE, PadesReview.inspect(signed).integrity)
        assertEquals(PdfIntegrity.CHANGES_AFTER_SIGNING, PadesReview.inspect(changed).integrity)
    }

    @Test fun pageBudgetIsCheckedBeforeExposingAnyPageOneCode() {
        val bytes = ByteArrayOutputStream()
        PDDocument.load(SyntheticPades.document("AEAT\nCSV: AB12CD34EF56GH78")).use { doc ->
            repeat(16) { doc.addPage(PDPage()) }
            doc.save(bytes)
        }
        val result = CsvReview.inspect(bytes.toByteArray())
        assertEquals(CodeScan.LIMIT_EXCEEDED, result.status)
        assertTrue(result.codes.isEmpty())
    }

    @Test fun noTextUnparseableAndEncryptedFilesAndBudgetsFailWithoutPartialData() {
        assertEquals(CodeScan.NO_TEXT, CsvReview.inspect(SyntheticPades.document("")).status)
        assertEquals(CodeScan.UNREADABLE, CsvReview.inspect("other".toByteArray()).status)
        val encrypted = ByteArrayOutputStream()
        PDDocument.load(SyntheticPades.document("AEAT\nCSV: AB12CD34EF56GH78")).use { doc ->
            doc.protect(StandardProtectionPolicy("owner-test-only", "", AccessPermission()))
            doc.save(encrypted)
        }
        val result = CsvReview.inspect(encrypted.toByteArray())
        assertEquals(CodeScan.UNREADABLE, result.status)
        assertTrue(result.codes.isEmpty())
        val large = SyntheticPades.document("AEAT\nCSV: AB12CD34EF56GH78\n" + "x".repeat(18_000))
        for (bytes in listOf(large, ByteArray(PadesReview.MAX_BYTES + 1))) {
            val scan = CsvReview.inspect(bytes)
            assertEquals(CodeScan.LIMIT_EXCEEDED, scan.status)
            assertTrue(scan.codes.isEmpty())
        }
    }
}
