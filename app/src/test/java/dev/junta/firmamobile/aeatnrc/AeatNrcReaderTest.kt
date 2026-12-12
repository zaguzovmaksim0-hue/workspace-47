package dev.junta.firmamobile.aeatnrc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AeatNrcReaderTest {
    // Impossible model/branch prefix and deliberately non-operational opaque suffix. Never calculate an NRC.
    private val code = "0".repeat(13) + "TESTONLYZ"
    private val alternative = "0".repeat(12) + "T" + "NOTAREFZZ"
    private val nif = "X" + "0".repeat(7) + "A"

    @Test
    fun readsOnlyPrintedEvidenceFromOneReceipt() {
        val text = """
            Justificante de pago
            Modelo: 303
            Ejercicio/Período: 2025/4T
            N.I.F. del declarante: $nif
            Importe ingresado: 1.234,56 €
            Número de Referencia Completo (NRC): $code
        """.trimIndent()
        val result = candidate(text)
        assertTrue(result.code == code)
        assertEquals(NrcSource.LABELLED, result.source)
        val fields = result.fields
        assertTrue(fields.model.printed() == "303")
        assertTrue(fields.year.printed() == 2025)
        assertTrue(fields.period.printed() == "4T")
        assertTrue(fields.nif.printed() == nif)
        assertTrue(fields.amountCents.printed() == 123456L)
        for (item in listOf(result, fields, fields.model, fields.year, fields.period, fields.nif, fields.amountCents)) {
            for (value in listOf(code, nif, "TESTONLYZ", "303", "2025", "4T", "123456", "1.234,56")) {
                assertFalse(item.toString().contains(value))
            }
        }
    }

    @Test
    fun standaloneNeverDecodesTheReferenceOrClaimsPayment() {
        val result = candidate(" \n$alternative\t")
        assertTrue(result.code == alternative)
        assertEquals(NrcSource.STANDALONE, result.source)
        assertNoFields(result.fields)
        assertNoFields(candidate("Tu NRC: $code. Gracias").fields)
    }

    @Test
    fun readsLabelledSmsWithoutTreatingThePrefixAsModelo() {
        val result = candidate(
            "AEAT: n.r.c.=${alternative.lowercase()}, MODELO 002; ejercicio=2024 periodo 0a | Importe 7,05 EUR.",
        )
        assertTrue(result.code == alternative)
        assertTrue(result.fields.model.printed() == "002")
        assertTrue(result.fields.year.printed() == 2024)
        assertTrue(result.fields.period.printed() == "0A")
        assertTrue(result.fields.amountCents.printed() == 705L)
        assertSame(PrintedField.Missing, result.fields.nif)
    }

    @Test
    fun noUnlabelledContextOrOtherReceiptCanSupplyFields() {
        assertNoFields(candidate("303 2025 4T $nif 12,34 EUR\nNRC: $code").fields)
        assertNoFields(candidate("NIF: $nif\n\nNRC: $code\n\nModelo 999").fields)
        assertNoFields(candidate("NIF: $nif\nOtro documento\nNRC: $code; Otro pago: Importe 99,00 €").fields)
        assertNoFields(candidate("NRC: $code\nFactura adjunta\nNIF: $nif").fields)
        assertSame(NrcReading.NotFound, readAeatNrc("Referencia bancaria: $code; NIF: $nif"))
        assertSame(NrcReading.NotFound, readAeatNrc("NIF: $nif; Modelo: 303; Importe: 100 EUR"))
        assertSame(NrcReading.NotFound, readAeatNrc("9".repeat(22)))
    }

    @Test
    fun repeatedAndConflictingReferencesNeverLeakAnArbitraryWinner() {
        assertSame(NrcReading.Repeated, readAeatNrc("NRC $code NRC: ${code.lowercase()}"))
        assertSame(NrcReading.Ambiguous, readAeatNrc("NRC $code\n\nNRC $alternative"))
        assertSame(NrcReading.Ambiguous, readAeatNrc("NRC $code; NRC no disponible"))
        assertSame(NrcReading.Ambiguous, readAeatNrc("NRC $code\n$alternative"))
        assertSame(NrcReading.Malformed, readAeatNrc("NRC: ${code.dropLast(1)}"))
    }

    @Test
    fun fieldConflictsDoNotWipeUncontestedValuesOrUseFirstWins() {
        val fields = candidate(
            "NIF: $nif; NIF: ${nif.dropLast(1)}B; Modelo: 303; Modelo: 303; " +
                "NRC: $code; Importe: 9 EUR; Importe: 9,00 €; Ejercicio: 2026; Ejercicio/Periodo: 2025 2T",
        ).fields
        assertSame(PrintedField.Conflict, fields.nif)
        assertSame(PrintedField.Conflict, fields.year)
        assertTrue(fields.model.printed() == "303")
        assertTrue(fields.period.printed() == "2T")
        assertTrue(fields.amountCents.printed() == 900L)
    }

    @Test
    fun amountUsesExactHundredthsAndNeverTakesANumericPrefix() {
        val valid = mapOf(
            "0,01" to 1L,
            "8.49 EUR" to 849L,
            "25 euros" to 2500L,
            "9.999.999,99€" to 999999999L,
            "99.999.999.999,99 EUR" to 9999999999999L,
        )
        for ((value, cents) in valid) {
            assertTrue(candidate("NRC: $code Importe: $value").fields.amountCents.printed() == cents)
        }
        val invalid = listOf(
            "-9,00", "+3", "0,00", "1.234", "1,2", "1,200.01", "1e3", "€", "99,999 €",
            "0,00 EUR", "1,00 USD", "12,34.56", "100000000000,00", "1 23,00", "１２,３４", "1,00/2,00",
        )
        for (value in invalid) {
            assertSame(PrintedField.Unsupported, candidate("NRC $code; Importe $value").fields.amountCents)
        }
    }

    @Test
    fun fieldFormatsAreLexicalEvidenceNotIdentityOrTaxValidation() {
        val identifiers = listOf(nif, "0".repeat(8) + "A", "B" + "0".repeat(8), "KTEST000A")
        for (identifier in identifiers) {
            assertTrue(candidate("NRC $code NIF: $identifier").fields.nif.printed() == identifier)
        }
        for (period in listOf("0A", "1T", "4T", "01", "12", "1P", "3P")) {
            assertTrue(candidate("NRC $code Período: $period").fields.period.printed() == period)
        }
        val invalid = candidate("NRC: $code; NIF: ********A; Modelo: 1000; Ejercicio: ٢٠٢٥; Periodo: 5T").fields
        assertSame(PrintedField.Unsupported, invalid.nif)
        assertSame(PrintedField.Unsupported, invalid.year)
        assertSame(PrintedField.Unsupported, invalid.period)
        assertSame(PrintedField.Unsupported, invalid.model)
        assertSame(PrintedField.Unsupported, candidate("NRC $code NIF del representante: $nif").fields.nif)
    }

    private fun candidate(input: String) = readAeatNrc(input) as NrcReading.Candidate

    private fun <T> PrintedField<T>.printed() = (this as PrintedField.Value).value

    private fun assertNoFields(fields: NrcReceiptFields) {
        assertSame(PrintedField.Missing, fields.model)
        assertSame(PrintedField.Missing, fields.year)
        assertSame(PrintedField.Missing, fields.period)
        assertSame(PrintedField.Missing, fields.nif)
        assertSame(PrintedField.Missing, fields.amountCents)
    }
}
