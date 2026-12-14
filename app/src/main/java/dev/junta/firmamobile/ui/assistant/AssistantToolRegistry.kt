package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import java.text.Normalizer
import java.time.DateTimeException
import java.time.Instant
import java.util.Locale

internal enum class Topic(val title: Int, val hint: Int) {
    WORK(S.va_work, S.va_work_hint),
    HOME(S.va_home, S.va_home_hint),
    TAX(S.va_tax, S.va_tax_hint),
    RESIDENCE(S.va_residence, S.va_residence_hint),
    ADMIN(S.va_admin, S.va_admin_hint),
}

internal object AssistantToolRegistry {
    val tools = workTasks() + housingTasks() + taxTasks() + residenceTasks() + administrationTasks()
}

internal class AssistantTool(
    val id: String,
    val topic: Topic,
    val title: Int,
    val portal: String,
    val fields: List<InputField>,
    private val assess: Answers.() -> Report,
) {
    fun activeFields(input: Map<Int, String>): List<InputField> = fields.filter { field ->
        field.onlyFor?.let { (label, value) -> input[label] == value.toString() } ?: true
    }

    /** Don't silently retain the old answer after an oversized paste or a change of route. */
    fun revise(input: Map<Int, String>, field: InputField, raw: String): Map<Int, String> {
        val updated = input + (field.label to raw.takeIf { it.length <= field.maxLength }.orEmpty())
        val visible = activeFields(updated).map { it.label }
        return updated.filterKeys { it in visible }
    }

    /** Invalid, incomplete or unsupported input never falls back to guessed amounts, dates or choices. */
    fun evaluate(input: Map<Int, String>, now: Instant): Report? = try {
        val active = activeFields(input)
        require(active.all { it.accepts(input[it.label].orEmpty()) })
        Answers(input.filterKeys { key -> active.any { it.label == key } }, now).assess()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: DateTimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

private const val RECENT_LIMIT = 3
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val accents = Regex("\\p{M}+")

internal fun searchable(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(accents, "").replace(separators, " ").trim()

internal fun matchesTask(query: String, title: String): Boolean {
    val needle = searchable(query)
    val haystack = searchable(title)
    return needle.isNotEmpty() && needle.split(' ').all { it in haystack }
}

/** Only registry IDs may enter the recent list. No form fields, search text or output. */
internal fun rememberTaskId(recent: List<String>, id: String): List<String> {
    val known = AssistantToolRegistry.tools.map { it.id }
    return (listOf(id) + recent).filter { it in known }.distinct().take(RECENT_LIMIT)
}
