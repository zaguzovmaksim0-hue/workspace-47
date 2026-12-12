package dev.junta.firmamobile.ui.docintel

import dev.junta.firmamobile.docintel.AndalusianCity
import dev.junta.firmamobile.docintel.ConfirmedTrigger
import dev.junta.firmamobile.docintel.DeadlineInputs
import dev.junta.firmamobile.docintel.DocumentReading
import dev.junta.firmamobile.docintel.JuntaCalendar
import dev.junta.firmamobile.docintel.JuntaCalendarEdition
import dev.junta.firmamobile.docintel.ProcedureRule
import dev.junta.firmamobile.docintel.TermAnchor
import dev.junta.firmamobile.docintel.TermUnit
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

internal enum class FilingChannel { ELECTRONIC, COUNTER }

internal fun DocumentReading.Summary.usableAnchor(): TermAnchor? {
    if (possibleException || omitted || coverage.pages != coverage.textPages) return null
    return terms.singleOrNull()?.takeUnless { it.unit == TermUnit.UNSPECIFIED_DAYS }?.anchor
}

/** No default day, registry or rule; editing the date always revokes the earlier confirmation. */
internal data class DeadlineForm(
    val digits: String = "",
    val confirmed: Boolean = false,
    val commonRule: Boolean = false,
    val channel: FilingChannel? = null,
    val home: AndalusianCity? = null,
    val office: AndalusianCity? = null,
) {
    val complete = digits.length == DATE_LENGTH
    val date: LocalDate? = if (complete) parseDate(digits) else null
    val covered = date?.let(JuntaCalendarEdition::covers) == true

    fun edited(value: String): DeadlineForm {
        if (value.length > DATE_LENGTH || value.any { it !in '0'..'9' }) return this
        return copy(digits = value, confirmed = false)
    }

    fun inputs(anchor: TermAnchor): DeadlineInputs? {
        val calendar = when (channel) {
            null -> null
            FilingChannel.ELECTRONIC -> JuntaCalendar.SingleElectronicRegistry
            FilingChannel.COUNTER -> if (home != null && office != null) JuntaCalendar.Counter(home, office) else null
        }
        val ready = confirmed && commonRule && covered
        if (!ready || date == null || calendar == null) return null
        return DeadlineInputs(ProcedureRule.CONFIRMED_COMMON_ARTICLE_30, calendar, ConfirmedTrigger(anchor, date))
    }

    override fun toString() = "DeadlineForm"

    private companion object {
        const val DATE_LENGTH = 8
        val format: DateTimeFormatter = DateTimeFormatter.ofPattern("ddMMuuuu", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)

        fun parseDate(input: String): LocalDate? = try {
            LocalDate.parse(input, format)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
