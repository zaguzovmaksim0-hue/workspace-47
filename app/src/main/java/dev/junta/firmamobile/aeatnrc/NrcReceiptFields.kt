package dev.junta.firmamobile.aeatnrc

/** A value is transcribed evidence, not a check of ownership, NIF validity or tax obligations. */
internal sealed interface PrintedField<out T> {
    data object Missing : PrintedField<Nothing>
    data object Unsupported : PrintedField<Nothing>
    data object Conflict : PrintedField<Nothing>

    class Value<T>(val value: T) : PrintedField<T> {
        override fun toString() = "PrintedField.Value(redacted)"
    }
}

internal class NrcReceiptFields(
    val model: PrintedField<String> = PrintedField.Missing,
    val year: PrintedField<Int> = PrintedField.Missing,
    val period: PrintedField<String> = PrintedField.Missing,
    val nif: PrintedField<String> = PrintedField.Missing,
    val amountCents: PrintedField<Long> = PrintedField.Missing,
) {
    override fun toString() = "NrcReceiptFields(redacted)"
}

internal enum class ReceiptKey { NRC, MODEL, YEAR, PERIOD, YEAR_PERIOD, NIF, AMOUNT }

internal class ReceiptEntry(val key: ReceiptKey, val raw: String, val linkedToNext: Boolean)

// Associate only a contiguous run of labels, never looking past a blank line or unrelated text.
internal fun fieldsAround(entries: List<ReceiptEntry>, index: Int): NrcReceiptFields {
    var first = index
    var last = index
    while (first > 0 && entries[first - 1].linkedToNext) first--
    while (last < entries.lastIndex && entries[last].linkedToNext) last++
    val block = entries.subList(first, last + 1)
    return NrcReceiptFields(
        model = block.read(ReceiptKey.MODEL) { it.takeIf(model::matches) },
        year = block.read(ReceiptKey.YEAR, ReceiptKey.YEAR_PERIOD) { it.take(YEAR_LENGTH).toIntOrNull() },
        period = block.read(ReceiptKey.PERIOD, ReceiptKey.YEAR_PERIOD) { it.takeLast(PERIOD_LENGTH) },
        nif = block.read(ReceiptKey.NIF) { text -> text.takeIf { nif.matches(it) && it.any(Char::isDigit) } },
        amountCents = block.read(ReceiptKey.AMOUNT, parse = ::amountCents),
    )
}

private const val YEAR_LENGTH = 4
private const val PERIOD_LENGTH = 2
private val model = Regex("[0-9]{3}")
private const val YEAR = "(?:19|20)[0-9]{2}"
private const val PERIOD = "(?:0A|[1-4]T|[1-3]P|0[1-9]|1[0-2])"
private val year = Regex(YEAR)
private val period = Regex(PERIOD)
private val combined = Regex("""$YEAR(?: */ *| +)$PERIOD""")

// AEAT Guía censal 036, anexo 01: DNI, NIE, K/L/M and entities (Orden EHA/451/2008).
// Limit K/L/M to text containing at least one digit to avoid matching ordinary words.
private val nif = Regex(
    """(?:[0-9]{8}|[XYZ][0-9]{7})[A-HJ-NP-TV-Z]|[KLM][A-Z0-9]{7}[A-Z]|[ABCDEFGHJNPQRSUVW][0-9]{7}[0-9A-Z]""",
)

private fun ReceiptEntry.supported() = when (key) {
    ReceiptKey.YEAR_PERIOD -> combined.matches(raw)
    ReceiptKey.YEAR -> year.matches(raw)
    ReceiptKey.PERIOD -> period.matches(raw)
    else -> true
}

private fun <T : Any> List<ReceiptEntry>.read(
    vararg keys: ReceiptKey,
    parse: (String) -> T?,
): PrintedField<T> {
    val distinct = filter { it.key in keys }.map { if (it.supported()) parse(it.raw) else null }.distinct()
    return when {
        distinct.isEmpty() -> PrintedField.Missing
        distinct.size > 1 -> PrintedField.Conflict
        else -> distinct.single()?.let { PrintedField.Value(it) } ?: PrintedField.Unsupported
    }
}

// Decimal fractions must be complete. A dot grouping is accepted only with an explicit decimal comma.
private val amount = Regex(
    """([0-9]{1,11}(?:[,.][0-9]{2})?|[0-9]{1,3}(?:\.[0-9]{3}){1,3},[0-9]{2})(?: *(?:€|EUR|EUROS?))?""",
)
private const val MAX_CENTS = 9_999_999_999_999L

private fun amountCents(raw: String): Long? {
    val number = amount.matchEntire(raw)?.groupValues?.get(1) ?: return null
    val decimal = if (',' in number) number.replace(".", "").replace(',', '.') else number
    val cents = decimal.substringBefore('.') + decimal.substringAfter('.', "00")
    return cents.toLongOrNull()?.takeIf { it in 1..MAX_CENTS }
}
