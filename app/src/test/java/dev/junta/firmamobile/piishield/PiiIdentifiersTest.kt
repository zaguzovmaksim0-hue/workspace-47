package dev.junta.firmamobile.piishield

import java.math.BigInteger
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiIdentifiersTest {
    @Test
    fun officialMod23VectorAndAllThreeNiePrefixesIncludingLeadingZeros() {
        listOf("12345678Z", "12 345 678 z", "１２３４５６７８ｚ").forEach { only(PiiKind.DNI, it) }
        listOf("x0000000T", "Y-0000000-Z", "Z 0.000.000 M").forEach { only(PiiKind.NIE, it) }
    }

    @Test
    fun idsAreStandaloneAndRequireRealCheckLetters() {
        val pieces = listOf("12345678", "AB12345678Z", "12345678Z_1", "X1234567Z", "12345678X", "Z0000000T")
        pieces.forEach { assertTrue(inspect(it).findings.isEmpty()) }
    }

    @Test
    fun independentMod23OracleChecksBothValidAndBrokenIdentifiers() {
        val random = Random(26_100L)
        val letters = "TRWAGMYFPDXBNJZSQVHLCKE"
        repeat(1024) {
            val foreign = it % 2 == 0
            val number = random.nextInt(if (foreign) 30_000_000 else 100_000_000)
            val numeric = number.toString().padStart(8, '0')
            val body = if (foreign) "XYZ"[numeric.first() - '0'] + numeric.drop(1) else numeric
            val expected = number % 23
            only(if (foreign) PiiKind.NIE else PiiKind.DNI, body + letters[expected])
            assertTrue(inspect(body + letters[(expected + 1) % 23]).findings.isEmpty())
        }
    }

    @Test
    fun bigIntegerOracleChecksAllSpanishBankDigitsAndPrintedGrouping() {
        val random = Random(26_200L)
        repeat(512) { ordinal ->
            val body = randomDigits(random, 20)
            val iban = ibanOf("ES", body)
            only(PiiKind.IBAN, iban)
            only(PiiKind.IBAN, iban.lowercase().chunked(4).joinToString("\u202f"))
            val index = 2 + ordinal % 22
            val changed = ('0'.code + (iban[index] - '0' + 1) % 10).toChar()
            val bad = iban.replaceRange(index, index + 1, changed.toString())
            assertTrue(inspect(bad).findings.isEmpty())
        }
    }

    @Test
    fun crossBorderFamiliesHaveCountrySpecificLengthsAndLetters() {
        val random = Random(26_300L)
        only(PiiKind.IBAN, ibanOf("DE", randomDigits(random, 18)))
        only(PiiKind.IBAN, ibanOf("LT", randomDigits(random, 16)))
        only(PiiKind.IBAN, ibanOf("GB", "TEST" + randomDigits(random, 14)))
        only(PiiKind.IBAN, ibanOf("FR", "0".repeat(10) + "TEST" + "0".repeat(9)))
        only(PiiKind.IBAN, ibanOf("IT", "X" + "0".repeat(10) + "A".repeat(12)))
        listOf(
            ibanOf("GB", "0".repeat(18)),
            ibanOf("ZZ", "0".repeat(20)),
            ibanOf("ES", "0".repeat(19)),
            ibanOf("ES", "0".repeat(21)),
            ibanOf("ES", "A".repeat(20)),
        ).forEach { assertTrue(inspect(it).findings.isEmpty()) }
    }

    @Test
    fun nonCanonicalCheckDigitsThatAlsoSatisfyMod97AreNotIban() {
        for (check in listOf(0, 1, 99)) {
            val digits = (0..96).map { it.toString().padStart(20, '0') }.first { body ->
                val canonical = ibanOf("ES", body).substring(2, 4).toInt()
                (canonical - check) % 97 == 0
            }
            assertTrue(inspect("ES" + check.toString().padStart(2, '0') + digits).findings.isEmpty())
        }
    }

    private fun randomDigits(random: Random, count: Int) = buildString {
        repeat(count) { append(random.nextInt(10)) }
    }

    private fun ibanOf(code: String, body: String): String {
        val digits = (body + code + "00").map { it.digitToInt(36) }.joinToString("")
        val check = 98 - digits.toBigInteger().mod(BigInteger.valueOf(97)).toInt()
        return code + check.toString().padStart(2, '0') + body
    }
}

internal fun only(kind: PiiKind, text: String) {
    val actual = inspect(text)
    assertEquals(listOf(PiiFinding(kind, 0, text.length)), actual.findings)
    assertEquals("•".repeat(text.length), actual.maskedPreview)
}
