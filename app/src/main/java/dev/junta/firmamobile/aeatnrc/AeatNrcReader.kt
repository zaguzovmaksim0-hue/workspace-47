package dev.junta.firmamobile.aeatnrc

internal enum class NrcSource { STANDALONE, LABELLED }

/** There is deliberately no "valid" or "paid" outcome. Multiple references never select a winner. */
internal sealed interface NrcReading {
    data object NotFound : NrcReading
    data object Malformed : NrcReading
    data object Repeated : NrcReading
    data object Ambiguous : NrcReading
    data object UnsupportedInput : NrcReading

    class Candidate(val code: String, val source: NrcSource, val fields: NrcReceiptFields) : NrcReading {
        override fun toString() = "NrcReading.Candidate(redacted)"
    }
}

private const val MAX_TEXT = 16_384
private const val MAX_LABELS = 128

// Orden EHA/2027/2007, art. 4 + anexo XII §§2.3, 2.7, 2.8 (BOE-A-2007-13223):
// autoliquidaciones/tasas use a numeric justificante; liquidaciones can have a NIF-style
// control letter in position 13. We check the alphabet, never calculate or authenticate a control.
private const val REFERENCE = "[0-9]{12}[0-9A-HJ-NP-TV-Z][0-9A-Z]{9}"
private val standalone = Regex(REFERENCE)
private val token = Regex("""(?:^|(?<=[ :=,;|\n(]))$REFERENCE(?=\z|[ ;|\n)]|[,.](?=[ \n]|\z))""")

/**
 * Only explicit, user-supplied text. AEAT «Qué es un NRC» describes encrypted data, not
 * fields one can read off the reference. [NrcReceiptFields] describes nearby labels only.
 * Parses at most 16,384 UTF-16 units / 128 labels and rejects, rather than truncates, excess input.
 * No token repair, fuzzy Unicode folding, input retention or online/payment verification.
 */
internal fun readAeatNrc(text: String): NrcReading {
    if (text.length > MAX_TEXT || text.any { it.isUnsafeControl() }) return NrcReading.UnsupportedInput
    val normalized = normalizeReceipt(text)
    val bare = normalized.trim(' ', '\n')
    val headings = heading.findAll(normalized).take(MAX_LABELS + 1).toList()
    return when {
        // Bare digits without an NRC label could equally be an account or tracking number.
        standalone.matches(bare) && bare.any { it in 'A'..'Z' } ->
            NrcReading.Candidate(bare, NrcSource.STANDALONE, NrcReceiptFields())
        headings.size > MAX_LABELS -> NrcReading.UnsupportedInput
        else -> readLabelled(normalized, headings)
    }
}

private fun Char.isUnsafeControl() = category == CharCategory.FORMAT ||
    (isISOControl() && this !in "\t\r\n")

private fun normalizeReceipt(text: String) = buildString(text.length) {
    for (char in text.replace("\r\n", "\n")) {
        append(
            when (char) {
                in 'a'..'z', 'í', 'ú' -> char.uppercaseChar()
                '\t', '\u00a0', '\u202f' -> ' '
                '\r' -> '\n'
                else -> char
            },
        )
    }
}

private const val PERIOD = "PER[IÍ]ODO"
private const val LONG_NAME = "N[UÚ]MERO +DE +REFERENCIA +COMPLETO"
private val heading = Regex(
    """(?:^|(?<=[ ,;|\n(]))(NRC(?: +\($LONG_NAME\))?|N\.R\.C\.?|$LONG_NAME(?: +\(NRC\))?|""" +
        """MODELO|EJERCICIO(?: */ *$PERIOD)?|$PERIOD|""" +
        """(?:NIF|N\.I\.F\.?)(?: +DEL +(?:DECLARANTE|CONTRIBUYENTE|DEUDOR))?|""" +
        """IMPORTE(?: +INGRESADO| +DEL +INGRESO)?)(?: *[:=] *(?:\n *)?| *\n *| +|(?=\z))""",
)
private val clauseEnd = Regex("""[;|\n]|[.,](?= *\z)""")
private val amountEnd = Regex("""[;|\n]|(?<=[A-Z€])[.,](?= *\z)""")

private fun readLabelled(text: String, headings: List<MatchResult>): NrcReading {
    val entries = headings.mapIndexed { index, match ->
        val end = headings.getOrNull(index + 1)?.range?.first ?: text.length
        val part = text.substring(match.range.last + 1, end)
        entry(match.groupValues[1], part, end < text.length)
    }
    val references = entries.filter { it.key == ReceiptKey.NRC }
    val code = references.firstOrNull()?.raw ?: return NrcReading.NotFound
    val tokens = token.findAll(text).map { it.value }.toList()
    return when {
        code.isEmpty() && references.size == 1 -> NrcReading.Malformed
        code.isEmpty() || references.any { it.raw != code } || tokens.any { it != code } -> NrcReading.Ambiguous
        references.size > 1 || tokens.size > 1 -> NrcReading.Repeated
        else -> {
            val fields = fieldsAround(entries, entries.indexOf(references.first()))
            NrcReading.Candidate(code, NrcSource.LABELLED, fields)
        }
    }
}

private fun keyFor(label: String) = when {
    label.startsWith("NIF") || label.startsWith("N.I.F") -> ReceiptKey.NIF
    label.startsWith("N") -> ReceiptKey.NRC
    label == "MODELO" -> ReceiptKey.MODEL
    label.contains('/') -> ReceiptKey.YEAR_PERIOD
    label == "EJERCICIO" -> ReceiptKey.YEAR
    label.startsWith("P") -> ReceiptKey.PERIOD
    else -> ReceiptKey.AMOUNT
}

private fun entry(label: String, part: String, followedByLabel: Boolean): ReceiptEntry {
    val key = keyFor(label)
    // A comma inside a broken amount is not a field separator. Never return just the integer prefix.
    val end = if (key == ReceiptKey.AMOUNT && !followedByLabel) amountEnd else clauseEnd
    val raw = if (key == ReceiptKey.NRC) {
        token.matchAt(part, 0)?.value.orEmpty()
    } else {
        part.take(end.find(part)?.range?.first ?: part.length).trimEnd(' ')
    }
    val gap = part.substring(raw.length)
    val linked = gap.all { it in " ,.;|\n" } && gap.count { it == '\n' } <= 1
    return ReceiptEntry(key, raw, linked)
}
