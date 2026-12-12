package dev.junta.firmamobile.aeatnrc

import kotlin.random.Random
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AeatNrcBoundaryTest {
    private val invalidPrefix = "0".repeat(12)
    private val synthetic = invalidPrefix + "0TESTONLYZ"

    @Test
    fun positionThirteenIsNotAlwaysNumericAndNeverInventsAModel() {
        for (control in '0'..'9') checkControl(control, true)
        for (control in 'A'..'Z') checkControl(control, control !in "IOU")
        for (index in invalidPrefix.indices) {
            reject("NRC: " + synthetic.replaceRange(index, index + 1, "B"))
        }
        assertTrue(readAeatNrc("NRC: " + "0".repeat(22)) is NrcReading.Candidate)
    }

    @Test
    fun rejectsUnrelatedIdentifiersUnicodeFoldingAndPartialTokens() {
        for (prefix in listOf("IBAN: ", "CSV: ", "https://ejemplo.invalid/?NRC=", "X_NRC ", "AÑONRC ", "NIF: ")) {
            reject(prefix + synthetic)
        }
        for (edge in listOf("_", "-", "/", "@", ".es", ",9", "é", "A", "0", "９", "🇪🇸", "\u0301")) {
            reject("NRC: $edge$synthetic")
            reject("NRC: $synthetic$edge")
        }
        for (replacement in listOf("K", "ſ", "İ", "ı", "ß", "Ç", "А", "０", "٠")) {
            reject("NRC " + synthetic.dropLast(1) + replacement)
        }
        for (index in 1 until synthetic.length) {
            reject("NRC " + synthetic.take(index) + " " + synthetic.drop(index))
            reject("NRC " + synthetic.take(index) + "\n" + synthetic.drop(index))
        }
        reject("NRC " + synthetic.dropLast(1))
        reject("NRC " + synthetic.drop(1))
    }

    @Test
    fun seededSpacingCaseAndExactHundredths() {
        val random = Random(SEED)
        val spaces = listOf(" ", "   ", "\t", "\u00a0", "\u202f")
        val labels = listOf("NRC", "n.r.c.", "Número de Referencia Completo", "NÚMERO DE REFERENCIA COMPLETO (NRC)")
        val joins = listOf(": ", "=", " ", ":\r\n")
        val separators = listOf("; ", ", ", " | ", "\r\n", " ")
        repeat(CASES) {
            val label = labels.random(random)
            val join = joins.random(random)
            val gap = spaces.random(random)
            val separator = separators.random(random)
            val token = if (random.nextBoolean()) synthetic else synthetic.lowercase()
            val cents = random.nextLong(1L, 1_000_000_000L)
            val euros = (cents / 100).toString()
            val fraction = (cents % 100).toString().padStart(2, '0')
            val result = readAeatNrc(
                "AEAT:$gap$label$join$gap$token$separator" +
                    "Modelo${gap}303${separator}Importe:$gap$euros,$fraction${gap}€",
            )
            assertTrue("seed=$SEED case=$it", result is NrcReading.Candidate)
            result as NrcReading.Candidate
            assertTrue(result.code == synthetic)
            assertTrue((result.fields.model as PrintedField.Value).value == "303")
            assertTrue((result.fields.amountCents as PrintedField.Value).value == cents)
            assertSame(PrintedField.Missing, result.fields.year)
            assertSame(PrintedField.Missing, result.fields.period)
            assertSame(PrintedField.Missing, result.fields.nif)
        }
    }

    @Test
    fun seededCorruptionNeverRepairsOrTakesAValidSubstring() {
        val random = Random(SEED)
        val noise = listOf("\u0000", "\u202e", "\u200b", "\u00ad", "\u0301", "\uD800", "🗝", "_", "-", "９", "ї")
        repeat(CASES) {
            val index = random.nextInt(synthetic.length + 1)
            val corrupted = synthetic.take(index) + noise.random(random) + synthetic.drop(index)
            reject(corrupted)
            reject("NRC: $corrupted")
            reject("NRC: $synthetic" + random.nextInt(10))
            reject("NRC: " + random.nextInt(10) + synthetic)
        }
    }

    @Test
    fun capsAreCheckedBeforeScanningAndNeverTruncateAConflictingRecord() {
        val exact = "NRC: $synthetic".padStart(16_384)
        assertTrue(readAeatNrc(exact) is NrcReading.Candidate)
        assertSame(NrcReading.UnsupportedInput, readAeatNrc(exact + " "))
        assertSame(NrcReading.UnsupportedInput, readAeatNrc(exact + "\nNRC: invalid"))
        assertSame(NrcReading.Repeated, readAeatNrc("NRC: $synthetic\n".repeat(128)))
        assertSame(NrcReading.UnsupportedInput, readAeatNrc("NRC: $synthetic\n".repeat(129)))
        assertSame(NrcReading.NotFound, readAeatNrc(""))
        assertSame(NrcReading.NotFound, readAeatNrc(" ".repeat(16_384)))
    }

    @Test
    fun fullLabelAndValueLineBreakStayInTheSameReceipt() {
        val text = "NRC (Número de Referencia Completo)\r\n$synthetic\r\nImporte: 3,45 €."
        val reading = readAeatNrc(text) as NrcReading.Candidate
        assertTrue((reading.fields.amountCents as PrintedField.Value).value == 345L)
        reject("NRC:\n\n$synthetic")
    }

    @Test
    fun neverConvertsPartOfABrokenDecimalIntoAnIntegerCharge() {
        for (amount in listOf("1, 25 EUR", "3. 500,00 €", "500, 00", "1,00. 25", "5,00, 20 EUR", "5,", "9.")) {
            val reading = readAeatNrc("NRC: $synthetic; Importe: $amount") as NrcReading.Candidate
            assertSame(PrintedField.Unsupported, reading.fields.amountCents)
        }
    }

    private fun reject(value: String) {
        assertTrue(readAeatNrc(value) !is NrcReading.Candidate)
    }

    private fun checkControl(control: Char, expected: Boolean) {
        val reading = readAeatNrc("NRC " + invalidPrefix + control + "TESTONLYZ")
        assertTrue((reading is NrcReading.Candidate) == expected)
        if (reading is NrcReading.Candidate) assertSame(PrintedField.Missing, reading.fields.model)
    }

    private companion object {
        const val SEED = 0xAE4703
        const val CASES = 1_024
    }
}
