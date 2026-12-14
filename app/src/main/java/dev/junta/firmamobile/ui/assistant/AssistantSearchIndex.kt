package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S

internal val assistantShortcuts = listOf(
    "nominacheck" to S.va_example_pay,
    "parocalc" to S.va_example_benefit,
    "alquilerlau" to S.va_example_rent,
    "padronkit" to S.va_example_register,
)

private val searchWords = mapOf(
    "nominacheck" to S.va_salary_words,
    "finiquito" to S.va_settlement_words,
    "parocalc" to S.va_unemployment_words,
    "bajamedica" to S.va_illness_words,
    "alquilerlau" to S.va_rent_words,
    "tietimeline" to S.va_residence_words,
    "aeatmodelos" to S.va_tax_words,
    "padronkit" to S.va_housing_words,
    "puntosdgt" to S.va_licence_words,
    "recursos" to S.va_appeal_words,
    "dehu" to S.va_notice_words,
    "spainid" to S.va_id_words,
)

/** Only translated registry labels enter the index; never keep a query, answer or portal URL. */
internal class AssistantSearchIndex(tools: List<AssistantTool>, label: (Int) -> String) {
    private enum class Hit { TITLE, ACTION, TOPIC }

    private class Entry(val tool: AssistantTool, val title: String, val action: String, val topic: String) {
        fun hit(tokens: List<String>) = when {
            tokens.all { it in title } -> Hit.TITLE
            tokens.all { it in action } -> Hit.ACTION
            tokens.all { it in topic } -> Hit.TOPIC
            else -> null
        }
    }

    private val entries = tools.map { tool ->
        val title = searchable(label(tool.title))
        val alias = searchWords[tool.id]?.let(label).orEmpty()
        val action = assistantShortcuts.firstOrNull { it.first == tool.id }?.second?.let(label).orEmpty()
        val words = searchable(listOf(title, action, alias).joinToString(" "))
        val all = words + " " + searchable(label(tool.topic.title))
        Entry(tool, title, words, all)
    }

    /** A specific task or synonym beats a broad topic; preserve registry order within each band. */
    fun find(query: String): List<AssistantTool> {
        val normalized = searchable(query)
        if (normalized.isBlank()) return emptyList()
        val tokens = normalized.split(' ')
        return entries.mapNotNull { entry ->
            entry.hit(tokens)?.let { entry.tool to it }
        }.sortedBy { it.second }.map { it.first }
    }
}
