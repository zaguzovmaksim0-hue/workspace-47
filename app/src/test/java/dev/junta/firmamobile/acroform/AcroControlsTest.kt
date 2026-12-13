package dev.junta.firmamobile.acroform

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AcroControlsTest {
    @Test fun separateWidgetAnnotationsRepresentOneRequiredCheckBox() {
        val pdf = formPdf(
            "<< /FT /Btn /T (consentimiento) /Ff 2 /V /Acepto /Kids [6 0 R 7 0 R] >>",
            "<< /Subtype /Widget /Parent 5 0 R /AS /Acepto >>",
            "<< /Subtype /Widget /Parent 5 0 R /AS /Acepto >>",
            roots = listOf(5),
        )
        val expected = FormField("consentimiento", null, true, false, FieldControl.CheckBox(true))
        assertEquals(listOf(expected), fields(pdf))
    }

    @Test fun reportsOnlyConsistentCheckBoxStateAndNeverPromotesADefault() {
        val states = listOf(
            "/V /Off /AS /Off" to false,
            "/V /Off" to false,
            "/V /Yes" to true,
            "/AS /Si" to true,
            "/AS /Off" to false,
            "/V /Yes /AS /Off" to null,
            "/V /No /AS /Yes" to null,
            "/V (Yes)" to null,
            "/DV /Yes" to null,
        )
        for ((input, expected) in states) {
            val pdf = formPdf("<< /Subtype /Widget /FT /Btn /T (terms) $input >>")
            assertEquals(input, FieldControl.CheckBox(expected), fields(pdf).single().control)
        }
    }

    @Test fun offNeedsNoAppearanceButWidgetAndFieldStatesMustStillAgree() {
        val cases = listOf(
            "/AS /Off" to false,
            "/V /Off /AS /Off" to false,
            "/V /Off" to false,
            "/V /Yes /AS /Off" to null,
            "/V /Off /AS /Yes" to null,
            "/AS /Yes" to true,
            "/AS /Other" to null,
        )
        for ((state, expected) in cases) {
            val pdf = formPdf(
                "<< /Subtype /Widget /FT /Btn /T (terms) $state /AP << /N << /Yes 6 0 R >> >> >>",
                "<< /Type /XObject /Subtype /Form /BBox [0 0 10 10] /Length 0 >>\nstream\n\nendstream",
                roots = listOf(5),
            )
            assertEquals(state, FieldControl.CheckBox(expected), fields(pdf).single().control)
        }
    }

    @Test fun unrecognizedAppearanceNameDoesNotCountAsACheckMark() {
        val appearance = "/AP << /N << /Off 6 0 R /Yes 6 0 R >> >>"
        val stream = "<< /Length 0 >>\nstream\n\nendstream"
        fun checkBox(value: String) = formPdf(
            "<< /Subtype /Widget /FT /Btn /T (accept) /V /$value $appearance >>",
            stream,
            roots = listOf(5),
        )
        assertEquals(FieldControl.CheckBox(true), fields(checkBox("Yes")).single().control)
        assertEquals(FieldControl.CheckBox(null), fields(checkBox("Unmapped")).single().control)
    }

    @Test fun reportsDisplayLabelsInOrderNotExportStringsOrCurrentValues() {
        val pdf = formPdf(
            "<< /FT /Ch /T (zona) /Ff 131072 /Opt [[(code) (Cádiz)] (Teruel) [(es) (Cádiz)]] /V (code) >>",
            "<< /FT /Ch /T (lista) /Ff 2097152 /Opt [(Sí) (No)] /V [(Sí) (No)] >>",
            "<< /FT /Ch /T (libre) /Ff 393216 /V (private free text) >>",
        )
        val controls = fields(pdf).map { it.control }
        assertEquals(FieldControl.Choice(listOf("Cádiz", "Teruel", "Cádiz"), true, false), controls[0])
        assertEquals(FieldControl.Choice(listOf("Sí", "No"), false, true), controls[1])
        assertEquals(FieldControl.Choice(emptyList(), true, false), controls[2])
        assertFalse(controls.toString().contains("code"))
        assertFalse(controls.toString().contains("private"))
    }

    @Test fun radioOptionsAndUnnamedWidgetsDoNotBecomeAdditionalQuestions() {
        val pdf = formPdf(
            "<< /FT /Btn /T (identidad) /Ff 32768 /Opt [(DNI) (Pasaporte)] /Kids [6 0 R 7 0 R] >>",
            "<< /Subtype /Widget /Parent 5 0 R /AS /0 >>",
            "<< /Subtype /Widget /Parent 5 0 R /AS /Off >>",
            "<< /FT /Btn /T (canal) /Ff 32768 /Kids [9 0 R 10 0 R] >>",
            "<< /Subtype /Widget /Parent 8 0 R /AP << /N << /Off 11 0 R /Postal 11 0 R >> >> >>",
            "<< /Subtype /Widget /Parent 8 0 R >>",
            "<< /Length 0 >>\nstream\n\nendstream",
            roots = listOf(5, 8),
        )
        assertEquals(
            listOf(FieldControl.Radio(listOf("DNI", "Pasaporte")), FieldControl.Radio(listOf("Postal", null))),
            fields(pdf).map { it.control },
        )
    }

    @Test fun reportLabRadioWidgetsMayRepeatTheirParentsButtonType() {
        val input = formPdf(
            "<< /FT /Btn /T (method) /Ff 49154 /V /Correo /Kids [6 0 R 7 0 R] >>",
            "<< /Subtype /Widget /FT /Btn /Parent 5 0 R /AS /Correo /AP << /N << /Off 8 0 R /Correo 8 0 R >> >> >>",
            "<< /Subtype /Widget /FT /Btn /Parent 5 0 R /AS /Off /AP << /N << /Off 8 0 R /Sede 8 0 R >> >> >>",
            "<< /Length 0 >>\nstream\n\nendstream",
            roots = listOf(5),
        )
        val radio = FieldControl.Radio(listOf("Correo", "Sede"))
        assertEquals(listOf(FormField("method", null, true, false, radio)), fields(input))
    }

    @Test fun aButtonIsNotACheckBoxAndASignatureIsNotAVerificationVerdict() {
        val pdf = formPdf(
            "<< /FT /Btn /T (run) /Ff 65536 /A << /S /JavaScript /JS (ignored) >> >>",
            "<< /FT /Sig /T (firma) /V << /Type /Sig /Name (private) >> >>",
            "<< /FT /Other /T (future) >>",
        )
        assertEquals(
            listOf(FieldControl.PushButton, FieldControl.Signature, FieldControl.Unknown),
            fields(pdf).map { it.control },
        )
    }

    @Test fun seededNestedGroupsInheritFlagsUnlessOverriddenAndPreserveDocumentOrder() {
        val random = Random(0xAC4017L)
        repeat(32) {
            val objects = mutableListOf<String>()
            val roots = mutableListOf<Int>()
            val expected = mutableListOf<FormField>()
            repeat(8) { group ->
                val parent = objects.size + 5
                roots.add(parent)
                val inherited = random.nextInt(4)
                val kids = (1..8).joinToString(" ") { "${parent + it} 0 R" }
                objects.add("<< /T (g$group) /FT /Tx /Ff $inherited /Kids [$kids] >>")
                repeat(8) { child ->
                    val flags = if (random.nextBoolean()) random.nextInt(4) else null
                    val ff = flags?.let { "/Ff $it" }.orEmpty()
                    val override = random.nextBoolean()
                    val ft = if (override) "/FT /Btn /V /Off" else ""
                    objects.add("<< /T (c$child) /Parent $parent 0 R /Subtype /Widget $ff $ft >>")
                    val bits = flags ?: inherited
                    val control = if (override) FieldControl.CheckBox(false) else FieldControl.Text(false)
                    expected.add(FormField("g$group.c$child", null, bits >= 2, bits % 2 == 1, control))
                }
            }
            val pdf = formPdf(*objects.toTypedArray(), roots = roots)
            assertEquals(expected, fields(pdf))
            assertEquals(expected, fields(pdf))
        }
    }

    private fun fields(pdf: ByteArray): List<FormField> =
        (AcroFormInspector.inspect(pdf.inputStream()) as FormInspection.Preview).fields
}
