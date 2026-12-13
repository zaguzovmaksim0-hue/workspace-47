package dev.junta.firmamobile.verifactuchain

import dev.junta.firmamobile.verifactuchain.Fixtures.full
import dev.junta.firmamobile.verifactuchain.Fixtures.id
import dev.junta.firmamobile.verifactuchain.Fixtures.simple
import dev.junta.firmamobile.verifactuchain.Fixtures.system
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InvoiceProfileTest {
    private fun rejects(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    @Test fun checksNifAndAsciiSerialWithoutChangingMeaning() {
        for (nif in listOf("89890001T", "89890001k", "12345678", "Б2345678Z", "123456７8Z", "X0000000K")) {
            rejects { id.copy(issuerNif = nif) }
            rejects { Fixtures.issuer.copy(nif = nif) }
        }
        for (nif in listOf("X0000000T", "Y0000000Z", "Z0000000M")) {
            assertEquals(nif, Taxpayer(nif, "Ejemplo NIE").nif)
        }
        for (serial in listOf("", " ", " A", "A ", "á", "\n", "\u007f", "a".repeat(61))) {
            rejects { id.copy(serial = serial) }
        }
        for (char in ' '..'~') {
            val value = "A" + char + "1"
            if (char in "\"'<>=") rejects { id.copy(serial = value) }
            else assertEquals(value, id.copy(serial = value).serial)
        }
        id.copy(serial = "0".repeat(60))
    }

    @Test fun legalEntitiesRequireTheCorrectControlTypeIncludingZeroAndNeverRepairInput() {
        for (nif in listOf("A12345674", "B31415920", "Q1234567D", "W3141592J")) {
            assertEquals(nif, id.copy(issuerNif = nif).issuerNif)
            assertEquals(nif, Taxpayer(nif, "Prueba").nif)
        }
        for (nif in listOf(
            "B1234567D", "P12345674", "B12345673", "Q1234567E", "P31415920", "W3141592K",
            "b12345674", "B123４5674", "I12345674", "K1234567D", "B 12345674", "P1234567d",
        )) {
            rejects { id.copy(issuerNif = nif) }
            rejects { Taxpayer(nif, "Prueba") }
        }
    }

    @Test fun seededEntityBodiesUseOnlyTheExpectedDigitOrLetterAcrossEveryPrefix() {
        val random = Random(471208L)
        val doubled = "0246813579"
        val seen = mutableSetOf<Int>()
        for (prefix in "ABCDEFGHJNPQRSUVW") {
            repeat(40) {
                val body = random.nextInt(10_000_000).toString().padStart(7, '0')
                val odds = listOf(0, 2, 4, 6).sumOf { doubled[body[it].digitToInt()].digitToInt() }
                val evens = listOf(1, 3, 5).sumOf { body[it].digitToInt() }
                val check = (100 - odds - evens) % 10
                seen.add(check)
                val stem = prefix + body
                val letters = "JABCDEFGHI"
                val expected = if (prefix in "ABCDEFGHJUV") check.digitToChar() else letters[check]
                assertEquals(stem + expected, Taxpayer(stem + expected, "Prueba").nif)
                val wrongType = if (expected.isDigit()) letters[check] else check.digitToChar()
                rejects { id.copy(issuerNif = stem + wrongType) }
                val wrongSum = (check + 1) % 10
                val wrongControl = if (expected.isDigit()) wrongSum.digitToChar() else letters[wrongSum]
                rejects { Taxpayer(stem + wrongControl, "Prueba") }
            }
        }
        assertEquals((0..9).toSet(), seen)
    }

    @Test fun usesExactCentsAndRejectsOverflowsCurrencyAndInconsistentTotals() {
        assertEquals("100.00", full.line.base.toPlainString())
        assertEquals("21.00", full.line.quota.toPlainString())
        assertEquals("1.01", simple.line.quota.toPlainString()) // 10.05 × 10% => 1.005
        val four = VatRate.SUPER_REDUCED
        VatLine("EUR", "0.01", four, "0", "0.01")
        for (bad in listOf("", "0", "-1", "+1", " 1", "1 ", "01", "1e0", "1.", "1,00", "1.000", "1".repeat(13))) {
            rejects { VatLine("EUR", bad, four, "0.04", "1.04") }
        }
        rejects { VatLine("USD", "1", four, "0.04", "1.04") }
        rejects { VatLine("EUR", "1", four, "0.05", "1.05") }
        rejects { VatLine("EUR", "1", four, "0.04", "1.05") }
        rejects { VatLine("EUR", "999999999999", four, "39999999999.96", "1039999999998.96") }
    }

    @Test fun distinguishesFullFromSimplifiedAndCapsTheNarrowF2Profile() {
        rejects { full.copy(recipient = null) }
        rejects { simple.copy(recipient = Fixtures.recipient) }
        rejects { full.copy(recipient = Fixtures.issuer) }
        simple.copy(line = VatLine("EUR", "330.58", VatRate.STANDARD, "69.42", "400"))
        rejects { simple.copy(line = VatLine("EUR", "330.59", VatRate.STANDARD, "69.42", "400.01")) }
    }

    @Test fun enforcesSystemAndTextLimitsAndNeverLogsPersonalFields() {
        for (text in listOf("", " ", "a\u0000", "a\u202e", "a\r", "a\uD800", "a\uFFFF", "a\u200b")) {
            rejects { full.copy(description = text) }
            rejects { Fixtures.issuer.copy(name = text) }
        }
        full.copy(description = "á".repeat(500))
        rejects { full.copy(description = "x".repeat(501)) }
        rejects { Fixtures.issuer.copy(name = "x".repeat(121)) }
        for (code in listOf("A", "abc", "a2", "A_", "Ñ7")) rejects { system.copy(code = code) }
        rejects { system.copy(name = "x".repeat(31)) }
        rejects { system.copy(version = "x".repeat(51)) }
        rejects { system.copy(installation = "x".repeat(101)) }
        rejects { system.usage.copy(shared = true) }
        listOf(id, full, full.line, Fixtures.issuer, Fixtures.profile, system).forEach {
            assertEquals("[fiscal data redacted]", it.toString())
        }
    }
}
