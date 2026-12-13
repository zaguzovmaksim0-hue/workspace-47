package dev.junta.firmamobile.ui.assistant

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal const val EDITION_YEAR = 2026
private const val TEXT_LIMIT = 100
private const val RECEIPT_LIMIT = 4096
private const val HOLIDAYS_LIMIT = 600
private const val YEAR_START = 1900
private const val YEAR_END = 2200
private val decimalPattern = Regex("[0-9]{1,12}([.,][0-9]{1,2})?")
private val percentPattern = Regex("[0-9]{1,3}([.,][0-9]{1,6})?")
private val integerPattern = Regex("[0-9]{1,8}")
internal val localFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

internal enum class Entry { DATE, MONEY, RATE, COUNT, CHOICE, SECRET, WORD, RECEIPT, HOLIDAYS }

internal data class InputField(
    val label: Int,
    val kind: Entry,
    val options: List<Int> = emptyList(),
    val onlyFor: Pair<Int, Int>? = null,
) {
    val maxLength: Int = when (kind) {
        Entry.HOLIDAYS -> HOLIDAYS_LIMIT
        Entry.RECEIPT -> RECEIPT_LIMIT
        else -> TEXT_LIMIT
    }

    fun accepts(text: String): Boolean = text.length <= maxLength && text.isNotBlank() && when (kind) {
        Entry.RECEIPT -> true
        Entry.DATE -> parseDay(text) != null
        Entry.MONEY -> decimalPattern.matches(text)
        Entry.RATE -> percentPattern.matches(text)
        Entry.COUNT -> integerPattern.matches(text)
        Entry.CHOICE -> options.any { it.toString() == text }
        Entry.SECRET, Entry.WORD -> text.none { it.isISOControl() }
        Entry.HOLIDAYS -> text == "0" || text.split(',').all { parseDay(it.trim()) != null }
    }
}

internal fun parseDay(text: String): LocalDate? = try {
    LocalDate.parse(text, localFormat).takeIf { it.year in YEAR_START..YEAR_END }
} catch (_: java.time.format.DateTimeParseException) {
    null
}

internal fun choice(label: Int, vararg options: Int) = InputField(label, Entry.CHOICE, options.toList())
internal fun date(label: Int) = InputField(label, Entry.DATE)
internal fun money(label: Int) = InputField(label, Entry.MONEY)
internal fun count(label: Int) = InputField(label, Entry.COUNT)
internal fun secret(label: Int) = InputField(label, Entry.SECRET)

internal class Answers(private val fields: Map<Int, String>, val now: Instant) {
    val today: LocalDate get() = now.atZone(ZoneId.of("Europe/Madrid")).toLocalDate()
    fun value(label: Int): String = requireNotNull(fields[label])
    fun date(label: Int): LocalDate = requireNotNull(parseDay(value(label)))
    fun int(label: Int): Int = value(label).toInt()
    fun amount(label: Int): BigDecimal = BigDecimal(value(label).replace(',', '.'))
    fun selected(label: Int, option: Int): Boolean = value(label) == option.toString()
}
