package dev.junta.firmamobile.docintel

import java.time.LocalDate

/** No inferred residence, registry, special-regime clearance or legal date. Each comes from the person. */
internal enum class ProcedureRule { CONFIRMED_COMMON_ARTICLE_30, SPECIAL_OR_UNKNOWN }
internal enum class AndalusianCity { CADIZ, JEREZ_DE_LA_FRONTERA, MALAGA, SEVILLA }

internal sealed interface JuntaCalendar {
    /** Junta de Andalucía Registro Electrónico Único only, not arbitrary electronic filing. */
    data object SingleElectronicRegistry : JuntaCalendar

    /** Both municipalities matter for in-person computation under article 30.6. */
    data class Counter(val residence: AndalusianCity, val authority: AndalusianCity) : JuntaCalendar
}

internal data class ConfirmedTrigger(val event: TermAnchor, val effectiveDate: LocalDate)

internal class DeadlineInputs(
    val rule: ProcedureRule,
    val calendar: JuntaCalendar?,
    val confirmed: ConfirmedTrigger?,
)

internal sealed interface DeadlineResult {
    enum class Unavailable : DeadlineResult {
        UNCONFIRMED_RULE, UNKNOWN_CALENDAR, AMBIGUOUS_TEXT, UNKNOWN_TRIGGER, UNKNOWN_UNIT,
    }

    /** A planning aid only. The official procedure and the operational registry control the deadline. */
    class Estimate(
        val date: LocalDate,
        val basis: ConfirmedTrigger,
        val calendar: JuntaCalendar,
        val unit: TermUnit,
        val amount: Int,
    ) : DeadlineResult
}
