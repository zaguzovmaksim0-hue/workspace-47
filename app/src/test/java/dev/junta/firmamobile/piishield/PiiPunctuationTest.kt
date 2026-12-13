package dev.junta.firmamobile.piishield

import java.io.StringReader
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiPunctuationTest {
    @Test
    fun ellipsesAndClosingMarksStayOutsideTheMailbox() {
        val prefix = "📨 Correo: "
        for (address in listOf("user@example.com", "ej.emplo+alta@mi-sede.example.test")) {
            for (suffix in listOf("...", ".....?!", "..,;", "…", "．．．»", ".)")) {
                val result = inspect(prefix + address + suffix)
                val span = PiiFinding(PiiKind.EMAIL, prefix.length, prefix.length + address.length)
                assertEquals(listOf(span), result.findings)
                assertEquals(prefix + "•".repeat(address.length) + suffix, result.maskedPreview)
            }
        }
    }

    @Test
    fun punctuationCannotTurnAnInvalidDomainIntoAPartialMatch() {
        val label = "a".repeat(63)
        val longest = "b".repeat(64) + "@$label.$label." + "a".repeat(61)
        assertEquals(254, longest.length)
        assertEquals("•".repeat(254) + "...", inspect("$longest...").maskedPreview)
        for (address in listOf("$longest.es", "a@b..test...", "a@b-.test...", "a@b.test...@c.test")) {
            assertTrue(inspect(address).findings.isEmpty())
        }
    }

    @Test
    fun groupedNumbersWithNoSpaceAfterTheCommaAreSeparateFindings() {
        assertPhoneList("610 000 000", ",", "740 000 000")
        assertPhoneList("(+34) (610) 00 00 00", ",", "0034 74 000 00 00")
    }

    @Test
    fun aSeparateNineDigitReferenceDoesNotExposeTheAdjacentContact() {
        val number = "610 000 000"
        val reference = "123456789"
        val mask = "•".repeat(number.length)
        assertEquals("$reference,$mask", inspect("$reference,$number").maskedPreview)
        assertEquals("$mask,$reference", inspect("$number,$reference").maskedPreview)
    }

    @Test
    fun similarAmountsCodesAndIncompleteGroupsAreNotRecipientLists() {
        for (value in listOf(
            "610 000 000,15 €", "610.000.000,740", "610 000 000,740 000", "123,740 000 000",
            "x610 000 000,740 000 000z", "123 610 000 000", "610 000 000 123",
        )) {
            assertTrue(inspect(value).findings.isEmpty())
        }
    }

    @Test
    fun seededRecipientListsKeepSeparatorsAndOffsetsInBothInputModes() {
        val random = Random(26_600L)
        val numbers = listOf(
            "610 000 000", "740.000.000", "91 000 00 00", "0034 71 000 00 00", "+34 610 000 000",
            "710-00-00-00", "(+34) (720) 00 00 00", "(952) 000 000", "610\u00a0000\u00a0000", "74" + "0".repeat(7),
        )
        val dividers = listOf(",", "，", " ", ", ", " ; ", " / ", "\u202f")
        repeat(512) {
            val first = numbers[random.nextInt(numbers.size)]
            val second = numbers[random.nextInt(numbers.size)]
            assertPhoneList(first, dividers[random.nextInt(dividers.size)], second)
        }
    }

    private fun assertPhoneList(first: String, divider: String, second: String) {
        val prefix = "📞 "
        val suffix = ".)"
        val text = prefix + first + divider + second + suffix
        val start = prefix.length + first.length + divider.length
        val spans = listOf(
            PiiFinding(PiiKind.PHONE, prefix.length, prefix.length + first.length),
            PiiFinding(PiiKind.PHONE, start, start + second.length),
        )
        val expected = prefix + "•".repeat(first.length) + divider + "•".repeat(second.length) + suffix
        for (result in listOf(inspect(text), PiiShield.inspect(StringReader(text)) as PiiReview.Complete)) {
            assertEquals(spans, result.findings)
            assertEquals(expected, result.maskedPreview)
        }
    }
}
