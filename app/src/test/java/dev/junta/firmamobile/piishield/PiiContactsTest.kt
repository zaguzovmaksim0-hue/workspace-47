package dev.junta.firmamobile.piishield

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiContactsTest {
    @Test
    fun nationalAndInternationalFormsAreMaskedIncludingCountryCode() {
        val suffix = "0".repeat(6)
        listOf(
            "610" + suffix, "+34 610 000 000", "0034 71 000 00 00", "(+34) 720-00-00-00",
            "73 000 00 00", "740.000.000", "91 000 00 00", "(952) 000 000", "810\u00a0000\u00a0000",
        ).forEach { only(PiiKind.PHONE, it) }
    }

    @Test
    fun notPhoneWhenAttachedToCodesLongNumbersCurrencyOrOtherDiallingCodes() {
        listOf(
            "S690000000", "930000000A", "612 000 000 000", "123 612 000 000", "+33 610 000 000",
            "+44-71-000-00-00", "900 000 000", "800 000 000", "750 000 000", "23/06/2026",
            "610.000.000,15 €", "691 000 000 €", "€ 652000000", "nº 123456789", "2.0.1",
        ).forEach { assertTrue(inspect(it).findings.isEmpty()) }
    }

    @Test
    fun contactLabelsDoNotSwallowMailAndTrailingPunctuationRemainsReadable() {
        listOf("nombre.apellido+recibo@example.es", "a_b-c@e.test", "a@ejemplo.рф", "niña@educación.es")
            .forEach { only(PiiKind.EMAIL, it) }
        val review = inspect("Enviar: <prueba@example.test>. Gracias.")
        assertEquals("Enviar: <" + "•".repeat(19) + ">. Gracias.", review.maskedPreview)
    }

    @Test
    fun malformedMailDoesNotMatchAnInteriorSubstring() {
        listOf(
            "sin.dominio@localhost", "correo@.es", "a..b@example.es", "x@a..com", "x@a-.com", "x@-a.com",
            "a@b.c", "a@@example.es", "@example.es", "x@b.com@es.net",
            "a".repeat(65) + "@example.test", "a@" + "b".repeat(64) + ".es",
        ).forEach { assertTrue(inspect(it).findings.isEmpty()) }
    }

    @Test
    fun containingMailIsAlwaysMaskedEvenIfLocalPartLooksLikeAPhoneOrDni() {
        only(PiiKind.EMAIL, "12345678Z@example.test")
        only(PiiKind.EMAIL, "610" + "0".repeat(6) + "@example.test")
        val overlap = inspect("12345678 Z@example.test")
        assertFalse(overlap.maskedPreview.contains("@example"))
        assertFalse(overlap.maskedPreview.contains("12345678"))
    }

    @Test
    fun randomAdjacentTokenBoundariesNeverConsumeOtherCharacters() {
        val random = Random(26_400L)
        val marks = listOf(" / ", ", ", "; ", "\n", " · ", "🙂", "➜", "🌍")
        repeat(512) {
            val start = marks[random.nextInt(marks.size)]
            val end = marks[random.nextInt(marks.size)]
            val body = "6" + random.nextInt(100_000_000).toString().padStart(8, '0')
            val preview = inspect(start + body + end)
            assertEquals(start + "•".repeat(body.length) + end, preview.maskedPreview)
        }
    }
}
