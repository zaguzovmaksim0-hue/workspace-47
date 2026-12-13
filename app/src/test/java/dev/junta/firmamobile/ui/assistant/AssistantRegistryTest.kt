package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantRegistryTest {
    private val tools = AssistantToolRegistry.tools
    private val instant = Instant.parse("2026-07-31T12:00:00Z")

    @Test fun fiveSmallGroupsCoverEveryTaskExactlyOnce() {
        assertEquals(listOf(5, 5, 6, 5, 8), Topic.entries.map { topic -> tools.count { it.topic == topic } })
        assertEquals(29, tools.map { it.id }.distinct().size)
        tools.forEach { tool ->
            assertEquals(tool.fields.size, tool.fields.map { it.label }.distinct().size)
            assertTrue(tool.portal.matches(Regex("[a-z0-9-]+")))
            assertNull(tool.evaluate(emptyMap(), instant))
        }
    }

    @Test fun caseAccentsPunctuationAndTermOrderDoNotHideSearchResults() {
        assertTrue(matchesTask("  nomina,   trabajo ?", "Trabajo y nómina"))
        assertTrue(matchesTask("  303", "IVA · 130/303"))
        assertFalse(matchesTask("123", "IVA · 130/303"))
        assertFalse(matchesTask("...", "Trabajo y nómina"))
    }

    @Test fun seededHistoryKeepsOnlyBoundedTaskIdsAndNeverRawInput() {
        val random = Random(51923)
        val seen = mutableListOf<String>()
        var recent = emptyList<String>()
        repeat(500) {
            val id = tools.random(random).id
            seen += id
            recent = rememberTaskId(recent, id)
            assertEquals(seen.asReversed().distinct().take(3), recent)
            assertEquals(recent, rememberTaskId(recent, "not-a-task"))
        }
    }

    @Test fun changingBranchesAndOversizePastesInvalidateThePreviousAnswers() {
        val tool = tools.single { it.id == "aeatmodelos" }
        val model = tool.fields.first()
        val onIncome = tool.revise(emptyMap(), model, R.string.va_130.toString())
        val income = tool.activeFields(onIncome).single { it.label == R.string.va_income }
        val filled = tool.revise(onIncome, income, "750")
        assertEquals("750", filled[income.label])
        val tooLong = tool.revise(filled, income, "1".repeat(income.maxLength + 1))
        assertFalse(income.accepts(tooLong[income.label].orEmpty()))
        val changed = tool.revise(filled, model, R.string.va_303.toString())
        assertFalse(income.label in changed)
        val restored = tool.revise(changed, model, R.string.va_130.toString())
        assertFalse(income.label in restored)
    }

    @Test fun identifiersAreNeverEchoedAndNrcNeverMeansPaymentConfirmed() {
        val nrc = "1".repeat(13) + "A".repeat(9)
        listOf("aeatnrc", "spainid").forEach { id ->
            val tool = tools.single { it.id == id }
            val raw = tool.fields.associate {
                it.label to if (it.options.isEmpty()) nrc else it.options.last().toString()
            }
            val report = requireNotNull(tool.evaluate(raw, instant))
            assertEquals(R.string.va_nrc_scope, report.note)
            assertFalse(report.lines.toString().contains(nrc))
            assertFalse(report.toString().contains(nrc))
        }
    }
}
