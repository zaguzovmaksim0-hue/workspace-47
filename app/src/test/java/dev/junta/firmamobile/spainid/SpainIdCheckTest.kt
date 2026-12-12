package dev.junta.firmamobile.spainid

import dev.junta.firmamobile.spainid.SpainIdCheck.ChecksumMatch
import dev.junta.firmamobile.spainid.SpainIdCheck.NrcFormatOnly
import dev.junta.firmamobile.spainid.SpainIdCheck.Rejected
import dev.junta.firmamobile.spainid.SpainIdKind.AEAT_NRC
import dev.junta.firmamobile.spainid.SpainIdKind.DNI
import dev.junta.firmamobile.spainid.SpainIdKind.ENTITY_NIF
import dev.junta.firmamobile.spainid.SpainIdKind.ES_IBAN
import dev.junta.firmamobile.spainid.SpainIdKind.NIE
import dev.junta.firmamobile.spainid.SpainIdKind.NUSS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Interior and SWIFT examples; remaining strings are synthetic, never submitted to any service. */
class SpainIdCheckTest {
    @Test
    fun compactAndPrintedFormsRoundTripWithoutLosingLeadingZeros() {
        accepts(DNI, " 12.345.678-z ", "12345678Z")
        accepts(DNI, "00000001 R", "00000001R")
        accepts(NIE, "x-0000001-r", "X0000001R")
        accepts(ENTITY_NIF, "q-3141592-j", "Q3141592J")
        accepts(NUSS, "01/00000001/77", "010000000177")
        accepts(NUSS, "01-00000001-77", "010000000177")
        accepts(NUSS, "01 00000001 77", "010000000177")
        accepts(ES_IBAN, "es91 2100 0418 4502 0005 1332", "ES9121000418450200051332")
    }

    @Test
    fun requiresTheDeclaredKindRatherThanGuessingOrRepairingIt() {
        rejects(DNI, "X0000001R", SpainIdError.INVALID_FORMAT)
        rejects(NIE, "00000001R", SpainIdError.UNSUPPORTED_PREFIX)
        rejects(NIE, "K0000001R", SpainIdError.UNSUPPORTED_PREFIX)
        rejects(ENTITY_NIF, "Y0000000Z", SpainIdError.UNSUPPORTED_PREFIX)
        rejects(NUSS, "01000000177", SpainIdError.WRONG_LENGTH)
        rejects(ES_IBAN, "FR9121000418450200051332", SpainIdError.UNSUPPORTED_PREFIX)
        rejects(ES_IBAN, "ES91210O0418450200051332", SpainIdError.INVALID_FORMAT)
    }

    @Test
    fun malformedSeparatorsAreNotStrippedEvenIfCompactValueWouldMatch() {
        listOf("12..345.678-Z", "1.234.5678Z", "12345678--Z", "12345/678Z", "12345678Z-").forEach {
            rejects(DNI, it, SpainIdError.INVALID_SEPARATOR)
        }
        rejects(ENTITY_NIF, "Q-3141592 J", SpainIdError.INVALID_SEPARATOR)
        rejects(NIE, "X-00-00001-R", SpainIdError.INVALID_SEPARATOR)
        rejects(NUSS, "01/00000001-77", SpainIdError.INVALID_SEPARATOR)
        rejects(ES_IBAN, "ES91 21000418 4502 0005 1332", SpainIdError.INVALID_SEPARATOR)
        rejects(AEAT_NRC, "0".repeat(12) + " " + "A".repeat(10), SpainIdError.INVALID_SEPARATOR)
    }

    @Test
    fun rejectsHiddenCharactersConfusablesAndCaseExpansionBeforeNormalizing() {
        listOf("\u0425", "\u03A7", "\uFF38", "\u212A", "\u0131", "\u00DF", "\uD800").forEach {
            rejects(NIE, it + "0000001R", SpainIdError.NON_ASCII)
        }
        listOf("\u00A0", "\u202F", "\u200B", "\u202E", "\uFEFF", "\u2010", "\u2212").forEach {
            rejects(DNI, "12345678${it}Z", SpainIdError.NON_ASCII)
        }
        rejects(DNI, "\u06612345678Z", SpainIdError.NON_ASCII)
        rejects(NUSS, "01/0000000\uFF11/77", SpainIdError.NON_ASCII)
        rejects(ES_IBAN, "E\u017F9121000418450200051332", SpainIdError.NON_ASCII)
        listOf("\t", "\n", "\u0000", "\u007F", "?").forEach {
            rejects(DNI, "12345678${it}Z", SpainIdError.INVALID_CHARACTER)
        }
    }

    @Test
    fun aBoundAppliesToRawInputAndFailureNeverCarriesTheValue() {
        for (kind in SpainIdKind.entries) {
            rejects(kind, " ".repeat(65), SpainIdError.TOO_LONG)
            rejects(kind, "    ", SpainIdError.EMPTY)
            rejects(kind, "1", SpainIdError.WRONG_LENGTH)
            rejects(kind, "1".repeat(100_000), SpainIdError.TOO_LONG)
        }
    }

    @Test
    fun nrcIsOnlyASyntaxCandidateAndMayHaveALetterInPositionThirteen() {
        val prefix = "0".repeat(12)
        for (suffix in listOf("0" + "z".repeat(9), "a".repeat(10), "0".repeat(10))) {
            val result = AEAT_NRC.check(prefix + suffix)
            assertTrue(result is NrcFormatOnly)
            assertTrue((result as NrcFormatOnly).normalized == prefix + suffix.uppercase())
            assertFalse(result.toString().contains(prefix))
        }
        rejects(AEAT_NRC, prefix + "Z".repeat(9), SpainIdError.WRONG_LENGTH)
        rejects(AEAT_NRC, prefix + "Z".repeat(11), SpainIdError.WRONG_LENGTH)
        rejects(AEAT_NRC, "0".repeat(11) + "A".repeat(11), SpainIdError.INVALID_FORMAT)
    }
}

internal fun accepts(kind: SpainIdKind, raw: String, canonical: String = raw) {
    val result = kind.check(raw)
    assertTrue("Expected local checksum match for $kind, got $result", result is ChecksumMatch)
    assertTrue("Unexpected normalized $kind", (result as ChecksumMatch).normalized == canonical)
    assertFalse(result.toString().contains(canonical))
    val repeated = kind.check(canonical)
    assertTrue(repeated is ChecksumMatch && repeated.normalized == canonical)
}

internal fun rejects(kind: SpainIdKind, raw: String, expected: SpainIdError) {
    assertEquals(Rejected(expected), kind.check(raw))
}
