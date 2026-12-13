package dev.junta.firmamobile.acroform

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AcroFormInspectorTest {
    @Test fun nestedNamesAndInheritedFlagsAreReadWithoutReturningTextOrDefaultValues() {
        val pdf = formPdf(
            "<< /T (persona) /FT /Tx /Ff 3 /Kids [6 0 R 7 0 R] >>",
            "<< /Parent 5 0 R /Subtype /Widget /T (id) /TU (Número) /V (private) /DV (secret) >>",
            "<< /Parent 5 0 R /T (pin) /Ff 8192 /V (hidden) >>",
            roots = listOf(5),
        )
        val original = pdf.copyOf()
        PDDocument.load(pdf).use { assertNotNull(it.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM)) }
        val expected = listOf(
            FormField("persona.id", "Número", true, true, FieldControl.Text(password = false)),
            FormField("persona.pin", null, false, false, FieldControl.Text(password = true)),
        )
        assertEquals(FormInspection.Preview(expected), AcroFormInspector.inspect(pdf.inputStream()))
        assertArrayEquals(original, pdf)
    }

    @Test fun unicodeLabelsAreReadableButDoNotLeakThroughPreviewDiagnostics() {
        val label = "Dirección\u202e\npostal"
        val utf16 = label.toByteArray(Charsets.UTF_16BE).joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        }
        val input = formPdf("<< /FT /Tx /T (private-heading) /TU <feff$utf16> >>")
        val preview = AcroFormInspector.inspect(input.inputStream()) as FormInspection.Preview
        assertEquals("Dirección  postal", preview.fields.single().label)
        assertEquals("Preview(fieldCount=1)", preview.toString())
    }

    @Test fun absentFieldsMeansNoFormUnlessXfaIsPresentAndBadFieldsStayUnreadable() {
        val xfa = "<< /Length 4 >>\nstream\n<x/>\nendstream"
        val cases = listOf(
            "" to FormInspection.NoForm,
            "/NeedAppearances true" to FormInspection.NoForm,
            "/XFA 5 0 R" to FormInspection.UnsupportedXfa,
            "/Fields << >>" to FormInspection.Unreadable,
            "/Fields (invalid)" to FormInspection.Unreadable,
        )
        for ((entry, expected) in cases) {
            val pdf = formPdf(xfa, roots = null, form = entry)
            val original = pdf.copyOf()
            assertEquals(entry, expected, AcroFormInspector.inspect(pdf.inputStream()))
            assertArrayEquals(original, pdf)
        }
    }

    @Test fun distinguishesOrdinaryPdfsAndHybridXfaFromAnAcroFormPreview() {
        val xfa = " << /Length 4 >>\nstream\n<x/>\nendstream"
        val field = "<< /T (legacy) /FT /Tx >>"
        assertEquals(FormInspection.NoForm, AcroFormInspector.inspect(formPdf(form = null).inputStream()))
        assertEquals(FormInspection.NoForm, AcroFormInspector.inspect(formPdf().inputStream()))
        for (entry in listOf("6 0 R", "[(template) 6 0 R]")) {
            val pdf = formPdf(field, xfa, roots = listOf(5), form = "/XFA $entry")
            assertEquals(FormInspection.UnsupportedXfa, AcroFormInspector.inspect(pdf.inputStream()))
        }
    }
}
