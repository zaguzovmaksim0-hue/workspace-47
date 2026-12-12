package dev.junta.firmamobile.spainid

/**
 * One local field at a time, never identity, ownership, enrolment or payment verification.
 * The compact value is sensitive: access it explicitly for the current form, not logs or storage.
 * No shared "valid" flag: a syntactically plausible NRC never passes a checksum check.
 */
internal sealed interface SpainIdCheck {
    class ChecksumMatch(val normalized: String) : SpainIdCheck {
        override fun toString() = "ChecksumMatch([redacted])"
    }

    class NrcFormatOnly(val normalized: String) : SpainIdCheck {
        override fun toString() = "NrcFormatOnly([redacted])"
    }

    data class Rejected(val reason: SpainIdError) : SpainIdCheck
}

internal enum class SpainIdError {
    EMPTY, TOO_LONG, NON_ASCII, INVALID_CHARACTER, INVALID_SEPARATOR, WRONG_LENGTH,
    INVALID_FORMAT, UNSUPPORTED_PREFIX, UNSUPPORTED_CONTROL_TYPE, UNSUPPORTED_NUSS_SERIES,
    CHECKSUM, CCC_BANK_CONTROL, CCC_ACCOUNT_CONTROL,
}

private const val MAX_RAW_CHARS = 64
private const val ASCII_MAX = 127
private const val NIF_LENGTH = 9
private const val NUSS_LENGTH = 12
private const val ES_IBAN_LENGTH = 24
private const val NRC_LENGTH = 22
private const val SEPARATORS = " .-/"
private val prefixedGroups = Regex("""[A-Z](?:-?[0-9]{7}-?| ?[0-9]{7} ?)[A-Z0-9]""")

/** Caller selects the expected field. No auto-detection, OCR repair, padding or truncation. */
internal enum class SpainIdKind(private val width: Int, private val grouped: Regex? = null) {
    DNI(NIF_LENGTH, Regex("""(?:[0-9]{2}\.[0-9]{3}\.[0-9]{3}|[0-9]{8})[ -]?[A-Z]""")),
    NIE(NIF_LENGTH, prefixedGroups),
    ENTITY_NIF(NIF_LENGTH, prefixedGroups),
    NUSS(NUSS_LENGTH, Regex("""[0-9]{2}([ /-])[0-9]{8}\1[0-9]{2}""")),
    ES_IBAN(ES_IBAN_LENGTH, Regex("""[A-Z]{2}[0-9]{2}(?: [0-9]{4}){5}""")),
    AEAT_NRC(NRC_LENGTH);

    /** Only exterior ASCII spaces and whole, unambiguous printed layouts may be removed. */
    fun check(raw: String): SpainIdCheck = when {
        raw.length > MAX_RAW_CHARS -> SpainIdCheck.Rejected(SpainIdError.TOO_LONG)
        raw.any { it.code > ASCII_MAX } -> SpainIdCheck.Rejected(SpainIdError.NON_ASCII)
        else -> checkAscii(raw.trim(' ').uppercase())
    }

    private fun checkAscii(text: String): SpainIdCheck {
        val compact = text.filterNot { it in SEPARATORS }
        val reason = when {
            text.isEmpty() -> SpainIdError.EMPTY
            compact.any { it !in 'A'..'Z' && it !in '0'..'9' } -> SpainIdError.INVALID_CHARACTER
            text != compact && grouped?.matches(text) != true -> SpainIdError.INVALID_SEPARATOR
            compact.length != width -> SpainIdError.WRONG_LENGTH
            else -> checkCompact(compact)
        }
        return when {
            reason != null -> SpainIdCheck.Rejected(reason)
            this == AEAT_NRC -> SpainIdCheck.NrcFormatOnly(compact)
            else -> SpainIdCheck.ChecksumMatch(compact)
        }
    }

    private fun checkCompact(value: String): SpainIdError? = when (this) {
        DNI -> personalId(value.dropLast(1), value.last())
        NIE -> foreignId(value)
        ENTITY_NIF -> entityId(value)
        NUSS -> socialSecurity(value)
        ES_IBAN -> spanishIban(value)
        AEAT_NRC -> nrcFormat(value)
    }
}

private fun String.isNumeric() = all { it in '0'..'9' }

// Ministerio del Interior: Cálculo del dígito de control del NIF/NIE. Modulus is the table length.
private const val PERSONAL_CONTROLS = "TRWAGMYFPDXBNJZSQVHLCKE"
private const val NIE_PREFIXES = "XYZ"

private fun personalId(digits: String, control: Char): SpainIdError? = when {
    !digits.isNumeric() || control !in 'A'..'Z' -> SpainIdError.INVALID_FORMAT
    PERSONAL_CONTROLS[digits.toInt() % PERSONAL_CONTROLS.length] != control -> SpainIdError.CHECKSUM
    else -> null
}

private fun foreignId(value: String): SpainIdError? {
    val prefix = NIE_PREFIXES.indexOf(value.first())
    if (prefix < 0) return SpainIdError.UNSUPPORTED_PREFIX
    return personalId(prefix.toString() + value.drop(1).dropLast(1), value.last())
}

// EHA/451/2008 arts. 2–5: entities only, never personal K/L/M. Use the explicit Eustat
// control-type profile (not a registry lookup): https://es.eustat.eus/documentos/datos/CT_fusion_cas.pdf pp. 23–24.
private const val DIGIT_ENTITIES = "ABCDEFGHJUV"
private const val LETTER_ENTITIES = "NPQRSW"
private const val ENTITY_CONTROLS = "JABCDEFGHI"
private const val BASE = 10

private fun entityId(value: String): SpainIdError? {
    val prefix = value.first()
    val digits = value.drop(1).dropLast(1)
    val control = value.last()
    return when {
        prefix !in DIGIT_ENTITIES && prefix !in LETTER_ENTITIES -> SpainIdError.UNSUPPORTED_PREFIX
        !digits.isNumeric() -> SpainIdError.INVALID_FORMAT
        (prefix in DIGIT_ENTITIES) != (control in '0'..'9') -> SpainIdError.UNSUPPORTED_CONTROL_TYPE
        control != entityControl(digits, prefix in LETTER_ENTITIES) -> SpainIdError.CHECKSUM
        else -> null
    }
}

private fun entityControl(digits: String, letter: Boolean): Char {
    var sum = 0
    digits.forEachIndexed { index, char ->
        val product = char.digitToInt() * if (index % 2 == 0) 2 else 1
        sum += product / BASE + product % BASE
    }
    val control = (BASE - sum % BASE) % BASE
    return if (letter) ENTITY_CONTROLS[control] else control.digitToChar()
}

private const val MODULUS = 97
private const val PAIR = 2

private fun String.mod97() = fold(0) { remainder, digit -> (remainder * BASE + digit.digitToInt()) % MODULUS }

// TGSS Sistema RED, IDC (03/2026) fields 1310–1330: https://www.seg-social.es/descarga/es/214742
// NUSS/NAF uses the affiliation prefix, not the narrower province range for postal addresses.
// IDC specifies the layout and series; the mod-97 test below is a local arithmetic check only.
private const val LAST_AFFILIATION_PREFIX = 56

private fun socialSecurity(value: String): SpainIdError? {
    if (!value.isNumeric()) return SpainIdError.INVALID_FORMAT
    val prefix = value.take(PAIR)
    val series = value.drop(PAIR).dropLast(PAIR)
    // Before March 1992 the leading 0 pads a seven-digit serial; the later 1 participates.
    val body = prefix + series.removePrefix("0")
    return when {
        prefix.toInt() !in 1..LAST_AFFILIATION_PREFIX -> SpainIdError.UNSUPPORTED_PREFIX
        series.first() !in '0'..'1' || series.all { it == '0' } -> SpainIdError.UNSUPPORTED_NUSS_SERIES
        body.mod97() != value.takeLast(PAIR).toInt() -> SpainIdError.CHECKSUM
        else -> null
    }
}

// SWIFT IBAN Registry ES; Banco de España PCX-MU199506-V13 p.34; Hacienda Jubil@
// "Carga Masiva de Impresos J", pp. 84–85. This profile also requires both Spanish CCC controls.
private const val IBAN_HEADER = 4
private const val ES_NUMERIC = "1428"
private const val BANK_BRANCH_LENGTH = 8
private const val ACCOUNT_LENGTH = 10
private const val CCC_MODULUS = 11
// The ten CCC weights from left to right are successive powers of 2 modulo 11.
private val cccWeights = IntArray(ACCOUNT_LENGTH) { (1 shl it) % CCC_MODULUS }

private fun spanishIban(value: String): SpainIdError? {
    val international = value.substring(PAIR, IBAN_HEADER)
    val ccc = value.drop(IBAN_HEADER)
    val national = ccc.substring(BANK_BRANCH_LENGTH, BANK_BRANCH_LENGTH + PAIR)
    return when {
        !value.startsWith("ES") -> SpainIdError.UNSUPPORTED_PREFIX
        !value.drop(PAIR).isNumeric() -> SpainIdError.INVALID_FORMAT
        // Computing the canonical pair also excludes 00, 01 and 99 aliases with the same remainder.
        international.toInt() != MODULUS + 1 - (ccc + ES_NUMERIC + "00").mod97() -> SpainIdError.CHECKSUM
        cccControl("00" + ccc.take(BANK_BRANCH_LENGTH)) != national.first() -> SpainIdError.CCC_BANK_CONTROL
        cccControl(ccc.takeLast(ACCOUNT_LENGTH)) != national.last() -> SpainIdError.CCC_ACCOUNT_CONTROL
        else -> null
    }
}

private fun cccControl(digits: String): Char {
    val sum = digits.indices.sumOf { digits[it].digitToInt() * cccWeights[it] }
    return when (val result = CCC_MODULUS - sum % CCC_MODULUS) {
        CCC_MODULUS -> '0'
        BASE -> '1'
        else -> result.digitToChar()
    }
}

// EHA/2027/2007 art. 4 and record layouts 2.3, 2.7 and 2.8:
// https://www.boe.es/buscar/act.php?id=BOE-A-2007-13223#a4
// Of the 13 receipt positions the 13th can be alphabetic for a liquidación. Keep it and
// the remaining nine characters opaque; syntax cannot attest to payment or cancellation.
private const val RECEIPT_DIGITS = 12

private fun nrcFormat(value: String): SpainIdError? =
    if (value.take(RECEIPT_DIGITS).isNumeric()) null else SpainIdError.INVALID_FORMAT
