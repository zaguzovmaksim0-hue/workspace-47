package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantSearchIndexTest {
    private val tools = AssistantToolRegistry.tools

    private val labels = mapOf(
        S.va_work to "Trabajo y nómina",
        S.va_salary to "Nómina mensual",
        S.va_unemployment to "Duración del paro",
        S.va_unemployment_words to "desempleo SEPE",
        S.va_example_benefit to "Estimar paro",
        S.va_illness_words to "baja temporal",
        S.va_tax to "Impuestos",
        S.va_tax_words to "impuestos IVA",
        S.va_models to "Modelos 130 y 303",
    )

    @Test fun taskHitsOutrankBroadTopicsRegardlessOfRegistryOrder() {
        val random = Random(82)
        repeat(64) {
            val order = tools.shuffled(random)
            val index = AssistantSearchIndex(order) { labels[it].orEmpty() }
            val salary = index.find("  nomiNA!")
            assertEquals("nominacheck", salary.first().id)
            assertEquals(order.filter { it.topic == Topic.WORK && it.id != "nominacheck" }, salary.drop(1))
            assertEquals("aeatmodelos", index.find("impuestos").first().id)
            assertEquals(order.filter { it.topic == Topic.WORK }, index.find("trabajo"))
        }
    }

    @Test fun shortcutsAndSynonymsFindOneRealTaskAndBlankInputCannotExposeAll() {
        val index = AssistantSearchIndex(tools) { labels[it].orEmpty() }
        listOf("paro", "SEPE", "  trabajo… DESEMPLEO", "estimar paro", "paro ESTIMAR").forEach { query ->
            assertEquals("parocalc", index.find(query).single().id)
        }
        listOf("", "...", "   ", "tarea inexistente", "paro 303", "age-sepe-sede-directa").forEach {
            assertTrue(index.find(it).isEmpty())
        }
    }

    @Test fun everyShortcutAndEveryRegisteredTitleCanBeFoundWithoutAnExternalLookup() {
        val byTitle = tools.associate { it.title to it.id }
        val shortcuts = assistantShortcuts.associate { (id, label) -> label to ("open " + id) }
        val index = AssistantSearchIndex(tools) { byTitle[it] ?: shortcuts[it].orEmpty() }
        tools.forEach { tool -> assertEquals(tool, index.find(tool.id).first()) }
        assistantShortcuts.forEach { (id, label) ->
            assertEquals(id, index.find(shortcuts.getValue(label)).first().id)
        }
    }
}
