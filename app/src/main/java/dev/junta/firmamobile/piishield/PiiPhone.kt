package dev.junta.firmamobile.piishield

import java.util.regex.Pattern

// CNMC, Plan Nacional de Numeración: 6 and 71–74 mobile, 70 personal,
// 8/9 with nonzero second digit geographic candidates. Not a live allocation check.
private const val PHONE_LENGTH = 9
private const val MAX_COUNTRY_DIGITS = 3
private const val PREFIX = """(?:6[0-9]|7[0-4]|[89][1-9])"""
private const val COUNTRY = """(?:(?:\+34|0034|\(\+34\))[ .-]?)?"""
private const val THREE = """(?:$PREFIX[0-9]|\($PREFIX[0-9]\))"""
private const val TWO = """(?:$PREFIX|\($PREFIX\))"""
private const val PAIRS = """[0-9]{2}[ .-]?[0-9]{2}[ .-]?[0-9]{2}"""
private const val TRIPLES = """[0-9]{3}[ .-]?[0-9]{3}"""
private const val SEVEN = """[0-9]{3}[ .-]?[0-9]{2}[ .-]?[0-9]{2}"""
private val candidate = Pattern.compile("""$COUNTRY(?:$THREE[ .-]?(?:$TRIPLES|$PAIRS)|$TWO[ .-]$SEVEN)""")

internal class SpanishPhone(private val text: CharSequence) {
    private val matcher = candidate.matcher(text)

    fun at(start: Int): PiiFinding? {
        if (!matcher.region(start, text.length).lookingAt()) return null
        val end = matcher.end()
        val isolated = text.endsToken(end) && !numericContext(start, -1) && !numericContext(end, 1)
        return PiiFinding(PiiKind.PHONE, start, end).takeIf { isolated }
    }

    // Avoid substrings of foreign numbers, longer account numbers and grouped amounts.
    private fun numericContext(edge: Int, step: Int): Boolean {
        val next = if (step < 0) edge - 1 else edge
        val near = text.getOrNull(next)
        val across = text.getOrNull(next + step) ?: '\u0000'
        return when (near) {
            '+', '€', '$' -> true
            ' ', '.', ',', '-' -> when (across) {
                '€', '$' -> true
                ')' -> step < 0 && followsCountryCode(next - 1)
                in '0'..'9' -> !((near == ' ' || near == ',') && anotherNumber(next + step, step))
                else -> false
            }
            else -> false
        }
    }

    private fun anotherNumber(from: Int, step: Int): Boolean {
        val whole = (0 until PHONE_LENGTH).all { text.getOrNull(from + it * step)?.isDigit() == true }
        return whole && text.getOrNull(from + PHONE_LENGTH * step)?.isDigit() != true
    }

    private fun followsCountryCode(close: Int): Boolean {
        var position = close - 1
        while (close - position <= MAX_COUNTRY_DIGITS && text.getOrNull(position)?.isDigit() == true) {
            position--
        }
        return text.getOrNull(position) == '+'
    }
}
