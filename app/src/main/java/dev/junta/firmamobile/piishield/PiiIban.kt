package dev.junta.firmamobile.piishield

private const val MODULUS = 97
private const val DECIMAL_RADIX = 10
private const val LETTER_RADIX = 100
private const val HEADER_LENGTH = 4
private const val PRINT_INTERVAL = 4
private const val ES_CUSTOMER_ACCOUNT = 10
private const val MAX_CHECK = 98
private val component = Regex("""(\d+)([nac])""")

// SWIFT ISO 13616 IBAN Registry, release 103 (September 2026), sections 2.1–2.89.
// https://www.swift.com/swift-resource/9606/download
// Group only equal BBAN shapes: n=digit, a=letter, c=either. No account ownership,
// domestic check-digit, bank or current registry lookup is implied by the outer mod-97 check.
private val shapes = listOf(
    "AD" to "8n12c",
    "AE IL SO TL" to "19n",
    "AL CY" to "8n16c",
    "AT BA EE LT MN XK" to "16n",
    "AZ" to "4a20c",
    "BE" to "12n",
    "BG" to "4a6n8c",
    "BH" to "4a14c",
    "BI DJ MR" to "23n",
    "BR" to "8c15n2c",
    "BY" to "4c4n16c",
    "CH LI" to "5n12c",
    "CR DE ME RS VA" to "18n",
    "CZ ES SE SK TN" to "20n",
    "DK FI FO GL SD" to "14n",
    "DO" to "4c20n",
    "EG" to "25n",
    "FK" to "2a12n",
    "FR MC" to "10n11c2n",
    "GB IE" to "4a14n",
    "GE" to "2a16n",
    "GI" to "4a15c",
    "GR" to "7n16c",
    "GT" to "24c",
    "HN NI SV" to "4a20n",
    "HR" to "17n",
    "HU PL" to "24n",
    "IQ" to "4a15n",
    "IS" to "22n",
    "IT SM" to "1a10n12c",
    "JO YE" to "4a4n18c",
    "KW" to "4a22c",
    "KZ LU" to "3n13c",
    "LB" to "4n20c",
    "LC" to "4a24c",
    "LV" to "4a13c",
    "LY PT ST" to "21n",
    "MD" to "20c",
    "MK" to "3n10c2n",
    "MT" to "4a5n18c",
    "MU" to "4a19n3a",
    "NL" to "4a10n",
    "NO" to "11n",
    "OM" to "3n16c",
    "PK RO" to "4a16c",
    "PS QA" to "4a21c",
    "RU" to "14n15c",
    "SA" to "2n18c",
    "SC" to "4a20n3a",
    "SI" to "15n",
    "TR" to "6n16c",
    "UA" to "6n19c",
    "VG" to "4a16n",
).flatMap { (countries, parts) ->
    val mask = component.findAll(parts).joinToString("") {
        val (count, shape) = it.destructured
        shape.repeat(count.toInt())
    }
    countries.split(' ').map { it to mask }
}.toMap()

internal fun ibanAt(text: CharSequence, start: Int): PiiFinding? {
    val headerEnd = start + HEADER_LENGTH
    if (headerEnd > text.length || !text.validHeader(start)) return null
    val country = text[start].toString() + text[start + 1]
    return shapes[country]?.let { shape -> checkAccount(text, start, shape) }
}

private fun CharSequence.validHeader(start: Int): Boolean {
    val tens = this[start + 2]
    val ones = this[start + HEADER_LENGTH - 1]
    return this[start + 1] in 'A'..'Z' && tens in '0'..'9' && ones in '0'..'9' &&
        (tens - '0') * DECIMAL_RADIX + (ones - '0') in 2..MAX_CHECK
}

private fun checkAccount(text: CharSequence, start: Int, shape: String): PiiFinding? {
    val headerEnd = start + HEADER_LENGTH
    var index = headerEnd
    var remainder = 0
    for ((offset, expected) in shape.withIndex()) {
        val boundary = offset % PRINT_INTERVAL == 0 ||
            (offset == ES_CUSTOMER_ACCOUNT && text[start] == 'E' && text[start + 1] == 'S')
        if (boundary && text.getOrNull(index).isSeparator()) index++
        if (index >= text.length || !expected.accepts(text[index])) return null
        remainder = remainder.appendDigit(text[index])
        index++
    }
    for (header in start until headerEnd) remainder = remainder.appendDigit(text[header])
    return PiiFinding(PiiKind.IBAN, start, index).takeIf { remainder == 1 && text.endsToken(index) }
}

private fun Char?.isSeparator(): Boolean = this == ' ' || this == '-'

private fun Char.accepts(value: Char): Boolean =
    (this != 'n' && value in 'A'..'Z') || (this != 'a' && value in '0'..'9')

private fun Int.appendDigit(char: Char): Int = if (char in '0'..'9') {
    (this * DECIMAL_RADIX + (char - '0')) % MODULUS
} else {
    (this * LETTER_RADIX + DECIMAL_RADIX + (char - 'A')) % MODULUS
}
