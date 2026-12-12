package dev.junta.firmamobile.piishield

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiBoundaryTest {
    @Test
    fun ordinaryRecipientListsDontExposeTheSecondPhone() {
        val first = "61" + "0".repeat(7)
        val next = "74" + "0".repeat(7)
        for (divider in listOf(" ", ",", ", ", "; ")) {
            val message = first + divider + next
            val result = inspect(message)
            assertEquals(listOf(PiiKind.PHONE, PiiKind.PHONE), result.findings.map { it.kind })
            assertEquals("•".repeat(9) + divider + "•".repeat(9), result.maskedPreview)
        }
        assertTrue(inspect("(+33) " + first).findings.isEmpty())
    }

    @Test
    fun spanishDomesticGroupingUsesTwoDomesticCheckDigitsThenTenAccountDigits() {
        val bban = "0001000200" + "0".repeat(10)
        val remainder = (bban + "142800").toBigInteger().mod(97.toBigInteger()).toInt()
        val es = "ES" + (98 - remainder).toString().padStart(2, '0')
        val grouped = listOf(es, bban.take(4), bban.substring(4, 8), bban.substring(8, 10), bban.takeLast(10))
        only(PiiKind.IBAN, grouped.joinToString(" "))
        only(PiiKind.IBAN, grouped.joinToString("-"))
    }

    @Test
    fun nestedNumericAddressesCountOnceForTheFindingsBudget() {
        val unit = "12345678Z@example.invalid;"
        val input = unit.repeat(PiiShield.MAX_FINDINGS)
        val result = inspect(input)
        assertEquals(PiiShield.MAX_FINDINGS, result.findings.size)
        assertTrue(result.findings.all { it.kind == PiiKind.EMAIL })
        assertEquals(PiiReview.TooManyFindings, PiiShield.inspect(input + unit))
    }

    @Test
    fun withdrawnReaderPermissionDoesNotProduceAPreviewOrExposeAnExceptionMessage() {
        val reader = object : StringReader("") {
            override fun read(buffer: CharArray, offset: Int, length: Int): Int =
                throw SecurityException("provider detail")
        }
        assertEquals(PiiReview.Unreadable, PiiShield.inspect(reader))
    }

    @Test
    fun boundedMixedUnicodeAndTruncatedReaderInputsAgree() {
        val random = java.util.Random(26_500L)
        val units = "📩ßΩд¿¡-..@A+Z_01\u00a0#\u0301\u0000\r\n"
        repeat(512) {
            val input = buildString {
                repeat(random.nextInt(140)) { append(units[random.nextInt(units.length)]) }
            }
            val streamed = PiiShield.inspect(StringReader(input)) as PiiReview.Complete
            val fromString = inspect(input)
            assertEquals(fromString.findings, streamed.findings)
            assertEquals(fromString.maskedPreview, streamed.maskedPreview)
            assertEquals(input.length, streamed.maskedPreview.length)
        }
    }
}
