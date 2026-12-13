package dev.junta.firmamobile.modofacil

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EasyConsentGoldenTest {
    private val pdf = ConsentRequest(
        "https://SEDE.GOB.ES:443", "https://sede.gob.es/result", "SIGN", "PDF · PAdES · ETSI.CAdES.detached",
        ConsentEvidence(payload = Payload.DOCUMENT),
    )

    @Test
    fun allFiveLanguagesGiveThreePlainRowsAndNoSafetyVerdict() {
        val expected = mapOf(
            "es-ES" to listOf(
                "Lo pide: sede.gob.es · Recibe: sede.gob.es",
                "Acción: Firmar · PDF",
                "Revisa: Comprueba el documento y el destinatario.",
            ),
            "en-GB" to listOf(
                "Requested by: sede.gob.es · Recipient: sede.gob.es",
                "Action: Sign · PDF",
                "Check: Review the document and the recipient.",
            ),
            "ca-ES" to listOf(
                "Ho demana: sede.gob.es · Rep: sede.gob.es",
                "Acció: Signar · PDF",
                "Revisa: Comprova el document i el destinatari.",
            ),
            "eu-ES" to listOf(
                "Eskatzailea: sede.gob.es · Hartzailea: sede.gob.es",
                "Ekintza: Sinatu · PDF",
                "Egiaztatu: Berrikusi dokumentua eta hartzailea.",
            ),
            "gl-ES" to listOf(
                "Solicítao: sede.gob.es · Recibe: sede.gob.es",
                "Acción: Asinar · PDF",
                "Revisa: Comproba o documento e o destinatario.",
            ),
        )
        expected.forEach { (tag, rows) ->
            val result = pdf.card(Locale.forLanguageTag(tag))
            assertEquals(tag, rows, result.rows)
            assertTrue(result.warnings.isEmpty())
        }
        assertEquals(expected["es-ES"], pdf.card(Locale.ROOT).rows)
        assertEquals(expected["es-ES"], pdf.card(Locale.JAPAN).rows)
    }
}
