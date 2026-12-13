package dev.junta.firmamobile.suministros

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CupsTest {
    @Test
    fun publishedProcedureExamplesIncludeLeadingZeroesAndOptionalIdentifiers() {
        // BOE-A-2009-19040, P.O. 10.8, §5. Illustrative vectors, not customer data.
        val short = requireNotNull(Cups.parse("ES 0987 5432 1098 7654 ZF"))
        assertEquals("ES0987543210987654ZF", short.canonical)
        assertEquals("0987", short.distributorCode)
        assertNull(short.historicalDistributor)
        assertNull(short.suffix)
        val long = requireNotNull(Cups.parse("es 1234 1234 5678 9012 jy 1 p"))
        assertEquals("ES1234123456789012JY1P", long.canonical)
        assertEquals("1P", long.suffix)
        assertFalse(long.toString().contains("56789012"))
        assertEquals("1C", Cups.parse("ES9750210987654321CQ1C")?.suffix)
        assertEquals("1X", Cups.parse("ES0999110012345678EK1X")?.suffix)
    }

    @Test
    fun prefixIsOnlyAnAssignmentHintAndIsNotPartOfTheCustomersIdentity() {
        val table = mapOf(
            "0021" to Distributor.IBERDROLA,
            "0031" to Distributor.ENDESA,
            "0022" to Distributor.UNION_FENOSA,
            "0026" to Distributor.HIDROCANTABRICO,
            "0027" to Distributor.VIESGO
        )
        table.forEach { (code, expected) ->
            val parsed = requireNotNull(Cups.parse(vector(code + "0".repeat(12))))
            assertEquals(expected, parsed.historicalDistributor)
            assertEquals(code, parsed.distributorCode)
        }
    }

    @Test
    fun suffixIsDigitAndPointTypeNotLiteralNTOrPartOfTheChecksum() {
        val base = "ES1234123456789012JY"
        for (digit in '0'..'9') {
            "FPRCXYZ".forEach { letter ->
                val tail = digit.toString() + letter
                assertEquals(tail, Cups.parse(base + tail)?.suffix)
            }
        }
        listOf("NT", "1", "X", "F1", "1A", "00", "０P", "1XX").forEach { assertNull(Cups.parse(base + it)) }
    }

    @Test
    fun malformedOrOversizedInputNeverNormalizesIntoAValidCode() {
        val base = "ES0987543210987654ZF"
        listOf(
            "", "PT" + base.drop(2), "Eſ" + base.drop(2), base.replace('0', '０'), base.replace('1', 'l'),
            base.dropLast(2) + "Z0", base + "\n", base + "\u202e", "\u0000" + base, base + " ".repeat(8192)
        ).forEach { assertNull(Cups.parse(it)) }
    }

    @Test
    fun independentLongOracleRejectsEverySingleDigitMutation() {
        val random = Random(6001)
        repeat(500) {
            val digits = CharArray(16) { '0' + random.nextInt(10) }.concatToString()
            val code = vector(digits)
            assertEquals(code, Cups.parse(code.lowercase(Locale.ROOT))?.canonical)
            for (i in 2..17) {
                val changed = if (code[i] == '9') '0' else code[i] + 1
                assertNull(Cups.parse(code.replaceRange(i, i + 1, changed.toString())))
            }
            assertNull(Cups.parse(code.dropLast(1) + if (code.last() == 'T') "R" else "T"))
        }
    }

    private fun vector(digits: String): String {
        val alphabet = "TRWAGMYFPDXBNJZSQVHLCKE"
        val residue = (digits.toLong() % 529L).toInt()
        return "ES" + digits + alphabet[residue / 23] + alphabet[residue % 23]
    }
}
