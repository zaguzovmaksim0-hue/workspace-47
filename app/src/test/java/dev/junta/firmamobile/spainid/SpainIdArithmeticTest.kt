package dev.junta.firmamobile.spainid

import dev.junta.firmamobile.spainid.SpainIdKind.DNI
import dev.junta.firmamobile.spainid.SpainIdKind.ENTITY_NIF
import dev.junta.firmamobile.spainid.SpainIdKind.ES_IBAN
import dev.junta.firmamobile.spainid.SpainIdKind.NIE
import dev.junta.firmamobile.spainid.SpainIdKind.NUSS
import java.math.BigInteger
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class SpainIdArithmeticTest {
    @Test
    fun personalControlTableCoversAllResiduesAndAllNiePrefixes() {
        val controls = "TRWAGMYFPDXBNJZSQVHLCKE"
        for (i in controls.indices) {
            val number = (23_000_000 + i).toString()
            accepts(DNI, number + controls[i])
            rejects(DNI, number + controls[(i + 1) % 23], SpainIdError.CHECKSUM)
            for ((index, prefix) in "XYZ".withIndex()) {
                val nie = prefix + i.field(7)
                val residue = (index * 10_000_000 + i) % 23
                accepts(NIE, nie + controls[residue])
                rejects(NIE, nie + controls[(residue + 1) % 23], SpainIdError.CHECKSUM)
            }
        }
        accepts(DNI, "99999999R")
        accepts(NIE, "Z9999999H")
        rejects(NIE, "X00000001R", SpainIdError.WRONG_LENGTH)
        rejects(NIE, "Y00000A1R", SpainIdError.INVALID_FORMAT)
        rejects(DNI, "123456780", SpainIdError.INVALID_FORMAT)
    }

    @Test
    fun entityControlTypeCannotBeSwappedEvenForTheSameNumericValue() {
        // Eustat's entity profile; 1234567 has control 4/D, 3141592 has 0/J.
        for (prefix in "ABCDEFGHJUV") {
            accepts(ENTITY_NIF, prefix + "12345674")
            accepts(ENTITY_NIF, prefix + "31415920")
            rejects(ENTITY_NIF, prefix + "1234567D", SpainIdError.UNSUPPORTED_CONTROL_TYPE)
        }
        for (prefix in "NPQRSW") {
            accepts(ENTITY_NIF, prefix + "1234567D")
            accepts(ENTITY_NIF, prefix + "3141592J")
            rejects(ENTITY_NIF, prefix + "12345674", SpainIdError.UNSUPPORTED_CONTROL_TYPE)
        }
        for (prefix in "IKLMOTXYZ0") {
            rejects(ENTITY_NIF, prefix + "1234567D", SpainIdError.UNSUPPORTED_PREFIX)
        }
        rejects(ENTITY_NIF, "B12345O74", SpainIdError.INVALID_FORMAT)
    }

    @Test
    fun seededEntityBodiesUseAlternatingWeightsAndDigitSums() {
        val random = Random(4701L)
        val doubled = intArrayOf(0, 2, 4, 6, 8, 1, 3, 5, 7, 9)
        val seen = mutableSetOf<Int>()
        repeat(256) {
            val body = random.nextInt(10_000_000).field(7)
            val sum = listOf(1, 3, 5).sumOf { body[it].digitToInt() } +
                listOf(0, 2, 4, 6).sumOf { doubled[body[it].digitToInt()] }
            val digit = Math.floorMod(-sum, 10)
            seen += digit
            accepts(ENTITY_NIF, "B$body$digit")
            accepts(ENTITY_NIF, "P$body" + "JABCDEFGHI"[digit])
            rejects(ENTITY_NIF, "B$body" + (digit + 1) % 10, SpainIdError.CHECKSUM)
            rejects(ENTITY_NIF, "P$body" + "JABCDEFGHI"[(digit + 1) % 10], SpainIdError.CHECKSUM)
        }
        assertEquals(10, seen.size)
    }

    @Test
    fun nafLegacyPaddingIsNotPartOfTheDividendAndControlsIncludeBothExtremes() {
        accepts(NUSS, "010000002100")
        accepts(NUSS, "010000002096")
        accepts(NUSS, "280999999969")
        rejects(NUSS, "280999999915", SpainIdError.CHECKSUM)
        accepts(NUSS, "281000000016")
        accepts(NUSS, "561999999931")
        rejects(NUSS, "010000002197", SpainIdError.CHECKSUM)
        rejects(NUSS, "000000000101", SpainIdError.UNSUPPORTED_PREFIX)
        rejects(NUSS, "570000000165", SpainIdError.UNSUPPORTED_PREFIX)
        rejects(NUSS, "010000000076", SpainIdError.UNSUPPORTED_NUSS_SERIES)
        rejects(NUSS, "012000000000", SpainIdError.UNSUPPORTED_NUSS_SERIES)
        rejects(NUSS, "01X000000077", SpainIdError.INVALID_FORMAT)
    }

    @Test
    fun bothNafSeriesWorkAcrossEveryIdcPrefixIncludingLongOverflowOfInt() {
        val random = Random(4702L)
        for (prefix in 1..56) {
            val serials = listOf(
                1, 9_999_999, 10_000_000, 19_999_999,
                random.nextInt(9_999_999) + 1, 10_000_000 + random.nextInt(10_000_000),
            )
            for (serial in serials) {
                val factor = if (serial < 10_000_000) 10_000_000L else 100_000_000L
                val control = ((prefix * factor + serial) % 97).toInt()
                val body = prefix.field(2) + serial.field(8)
                accepts(NUSS, body + control.field(2))
                rejects(NUSS, body + ((control + 1) % 97).field(2), SpainIdError.CHECKSUM)
            }
        }
    }

    @Test
    fun everySingleDigitChangeOfTheSwiftExampleBreaksTheInternationalCheck() {
        val example = "ES9121000418450200051332"
        accepts(ES_IBAN, example)
        for (index in 2 until example.length) {
            for (digit in '0'..'9') {
                if (example[index] != digit) {
                    val changed = example.replaceRange(index, index + 1, digit.toString())
                    rejects(ES_IBAN, changed, SpainIdError.CHECKSUM)
                }
            }
        }
        rejects(ES_IBAN, example.dropLast(1), SpainIdError.WRONG_LENGTH)
        rejects(ES_IBAN, example + "0", SpainIdError.WRONG_LENGTH)
    }

    @Test
    fun bothDomesticChecksMatterEvenIfTheInternationalPairIsCorrect() {
        val random = Random(4703L)
        val rawControls = mutableSetOf<Int>()
        repeat(128) {
            // Deliberately fictitious bank 0000; no real accounts used.
            val branch = "0000" + random.nextInt(10_000).field(4)
            val account = random.nextInt(1_000_000).field(10)
            val bankControl = domesticDigit(branch, rawControls)
            val accountControl = domesticDigit(account, rawControls)
            accepts(ES_IBAN, sampleIban(branch + bankControl + accountControl + account))
            val badBank = sampleIban(branch + (bankControl + 1) % 10 + accountControl + account)
            val badAccount = sampleIban(branch + bankControl + (accountControl + 1) % 10 + account)
            rejects(ES_IBAN, badBank, SpainIdError.CCC_BANK_CONTROL)
            rejects(ES_IBAN, badAccount, SpainIdError.CCC_ACCOUNT_CONTROL)
        }
        assertEquals((1..11).toSet(), rawControls)
    }

    @Test
    fun theInternationalPairIsCanonicalNotMerelyCongruentModulo97() {
        for ((serial, alias) in listOf(51 to "01", 78 to "99", 308 to "00")) {
            val account = serial.field(10)
            val ccc = "0".repeat(9) + domesticDigit(account, mutableSetOf()) + account
            accepts(ES_IBAN, sampleIban(ccc))
            assertEquals(BigInteger.ONE, BigInteger(ccc + "1428" + alias).mod(BigInteger.valueOf(97)))
            rejects(ES_IBAN, "ES$alias$ccc", SpainIdError.CHECKSUM)
        }
    }

    private fun Int.field(width: Int) = toString().padStart(width, '0')

    private fun sampleIban(ccc: String): String {
        val remainder = BigInteger(ccc + "142800").mod(BigInteger.valueOf(97)).toInt()
        return "ES" + (98 - remainder).field(2) + ccc
    }

    private fun domesticDigit(value: String, seen: MutableSet<Int>): Int {
        val weights = intArrayOf(6, 3, 7, 9, 10, 5, 8, 4, 2, 1)
        val sum = value.reversed().mapIndexed { index, c -> c.digitToInt() * weights[index] }.sum()
        val raw = 11 - sum % 11
        seen += raw
        return if (raw < 10) raw else 11 - raw
    }
}
