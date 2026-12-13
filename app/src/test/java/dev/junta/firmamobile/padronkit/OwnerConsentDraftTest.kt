package dev.junta.firmamobile.padronkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class OwnerConsentDraftTest {
    @Test
    fun blankDraftIsUnsignedAndExplicitlyNotAMunicipalForm() {
        val text = ownerConsentDraft()
        assertTrue(text.contains("BORRADOR"))
        assertTrue(text.contains("ЧЕРНОВИК"))
        assertTrue(text.contains("no sustituye", ignoreCase = true))
        assertTrue(text.contains("не заменяет", ignoreCase = true))
        assertTrue(text.contains("No firmar en blanco"))
        assertTrue(text.contains("Firma de la persona propietaria: ____"))
        assertFalse(text.contains("null"))
        assertFalse(text.contains("1970"))
    }

    @Test
    fun nonBreakingAndOtherSpaceOnlyFieldsUseTheUnsignedTemplateInBothLanguages() {
        val blank = ownerConsentDraft()
        val spaces = (Char.MIN_VALUE..Char.MAX_VALUE).filter { it.category == CharCategory.SPACE_SEPARATOR }
        for (separator in spaces) {
            val field = "\u00A0$separator\u202F"
            assertEquals(blank, ownerConsentDraft(field, field, field, field))
        }
        assertEquals(blank, ownerConsentDraft(owner = "\u00A0".repeat(256)))
        assertThrows(IllegalArgumentException::class.java) { ownerConsentDraft(owner = "\u00A0".repeat(257)) }
    }

    @Test
    fun pastedSpacingKeepsWordsSeparateAndAccentsIntact() {
        val expected = ownerConsentDraft("Prueba Ñ", "Пример Ё", "C/ Ficción, 1.º B", "Vélez Málaga")
        val pasted = ownerConsentDraft(
            "\u00A0Prueba\u00A0Ñ\u00A0",
            "Пример\u202FЁ",
            "C/\u2007Ficción, 1.º B",
            "Vélez\u3000Málaga",
        )
        assertEquals(expected, pasted)
    }

    @Test
    fun plainTextPreservesAccentsAndBothLanguageBlocksWithOneSignatureLine() {
        val fields = listOf("Prueba Ñ", "Пример Ё", "C/ Ficción, 1.º B", "Málaga")
        val text = ownerConsentDraft(fields[0], fields[1], fields[2], fields[3], LocalDate.of(2028, 2, 29))
        val parts = text.split("ЧЕРНОВИК")
        assertEquals(2, parts.size)
        for (part in parts) {
            for (value in fields + "29/02/2028") {
                assertEquals(1, part.windowed(value.length).count { it == value })
            }
        }
        assertEquals(1, text.lines().count { it.startsWith("Firma de la persona propietaria:") })
        assertTrue(text.contains("mayor de edad"))
        assertTrue(text.contains("совершеннолет"))
    }

    @Test
    fun rejectsMultilineHiddenOrOversizedFieldsWithoutEchoingValues() {
        val hazards = listOf("\n", "\r", "\t", "\u0000", "\u0085", "\u2028", "\u2029", "\u202E", "\u2066", "\uD800")
        for (issue in hazards + "X".repeat(1024)) {
            val unsafe = "PRIVATE" + issue
            listOf(
                { ownerConsentDraft(owner = unsafe) },
                { ownerConsentDraft(resident = unsafe) },
                { ownerConsentDraft(address = unsafe) },
                { ownerConsentDraft(municipality = unsafe) },
            ).forEach { generate ->
                val problem = assertThrows(IllegalArgumentException::class.java) { generate() }
                assertFalse(problem.message.orEmpty().contains("PRIVATE"))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { ownerConsentDraft(date = LocalDate.MIN) }
    }

    @Test
    fun seededPartialDraftsNeverRetainPreviousValuesOrAddLines() {
        val random = Random(8013)
        val blank = ownerConsentDraft()
        repeat(512) { n ->
            val fields = List(4) { i -> if (random.nextBoolean()) "[ejemplo-$n-$i]" else "  " }
            val output = ownerConsentDraft(fields[0], fields[1], fields[2], fields[3])
            assertEquals(blank.lines().size, output.lines().size)
            for (field in fields.filter { it.isNotBlank() }) {
                assertEquals(3, output.split(field).size)
            }
            assertEquals(blank, ownerConsentDraft())
        }
    }
}
