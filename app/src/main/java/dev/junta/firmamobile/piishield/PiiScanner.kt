package dev.junta.firmamobile.piishield

import java.util.regex.Pattern

private const val CANCEL_INTERVAL = 256
private const val FULL_WIDTH_DISTANCE = 0xfee0
private const val CHECK_LETTERS = "TRWAGMYFPDXBNJZSQVHLCKE"
private const val DECIMAL = 10
private const val GROUPS = """[ .][0-9]{3}[ .][0-9]{3}"""
private const val DNI = """(?:[0-9]{8}|[0-9]{2}$GROUPS)"""
private const val NIE = """[XYZ][ -]?(?:[0-9]{7}|[0-9]$GROUPS)"""
private val idNumber = Pattern.compile("""(?:$DNI|$NIE)[ -]?[A-Z]""")

internal fun Char.scanChar(): Char {
    val narrow = if (this in '！'..'～') this - FULL_WIDTH_DISTANCE else this
    return when (narrow) {
        in 'a'..'z' -> narrow.uppercaseChar()
        '\u00a0', '\u2007', '\u2009', '\u202f' -> ' '
        '\u2010', '\u2011', '\u2013' -> '-'
        else -> narrow
    }
}

/** All look-ahead and look-behind distances are bounded independently of message length. */
internal class PiiScanner(private val text: CharSequence) {
    private val identity = idNumber.matcher(text)
    private val phone = SpanishPhone(text)

    fun collect(cancelled: () -> Boolean): List<PiiFinding>? {
        val found = mutableListOf<PiiFinding>()
        for (start in text.indices) {
            if (start % CANCEL_INTERVAL == 0 && cancelled()) return null
            match(start)?.let(found::add)
            if (found.size > PiiShield.MAX_CANDIDATES) break
        }
        return found
    }

    private fun match(start: Int): PiiFinding? {
        val first = text[start]
        return when {
            first == '@' -> emailAt(text, start)
            start > 0 && Character.isUnicodeIdentifierPart(Character.codePointBefore(text, start)) -> null
            first in 'A'..'Z' -> ibanAt(text, start) ?: identityAt(start)
            first in '0'..'9' -> identityAt(start) ?: phone.at(start)
            first == '+' || first == '(' -> phone.at(start)
            else -> null
        }
    }

    // Ministerio del Interior, Cálculo del dígito de control del NIF/NIE: X/Y/Z correspond to 0/1/2.
    private fun identityAt(start: Int): PiiFinding? {
        if (!identity.region(start, text.length).lookingAt()) return null
        val end = identity.end()
        val nie = text[start] in 'X'..'Z'
        var remainder = if (nie) text[start] - 'X' else 0
        for (index in start until end - 1) {
            val char = text[index]
            if (char in '0'..'9') remainder = (remainder * DECIMAL + (char - '0')) % CHECK_LETTERS.length
        }
        val kind = if (nie) PiiKind.NIE else PiiKind.DNI
        return PiiFinding(kind, start, end).takeIf {
            text[end - 1] == CHECK_LETTERS[remainder] && text.endsToken(end)
        }
    }
}

internal fun CharSequence.endsToken(end: Int): Boolean =
    end >= length || !Character.isUnicodeIdentifierPart(Character.codePointAt(this, end))
