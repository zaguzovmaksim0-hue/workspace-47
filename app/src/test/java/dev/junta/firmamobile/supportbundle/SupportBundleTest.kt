package dev.junta.firmamobile.supportbundle

import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportBundleTest {
    @Test
    fun loggerAndJournalSnapshotsProduceOnlyTheFixedSchemaAndAggregateCounts() {
        val journal = InMemoryOperationJournal()
        journal.append(OperationKind.SIGN, LocalOutcome.FAILED, Instant.MIN)
        journal.append(OperationKind.SIGN, LocalOutcome.FAILED, Instant.MAX)
        val lines = listOf(
            "timestamp=2026-12-12T06:04:05Z event=NETWORK_ERROR host=external",
            "timestamp=2026-12-12T07:05:06.507Z event=NETWORK_ERROR",
            "event=UNKNOWN customer=private",
        )
        val report = SupportBundle.generate(36, journal.snapshot(), lines)
        val expected = """{"schemaVersion":1,"androidApi":36,"localOperations":[""" +
            """{"kind":"SIGN","outcome":"FAILED","count":2}],"browserEvents":{"NETWORK_ERROR":2},"omittedRecords":1}"""
        assertEquals(expected + "\n", report.json)
        assertEquals(
            """
            # Firma Mobile · Informe de soporte

            - API de Android: 36

            ## Operaciones locales

            El resultado local no confirma la entrega al portal.

            - Firma: fallo (2)

            ## Navegador

            - Error de red (2)
            - Registros omitidos: 1
            """.trimIndent() + "\n",
            report.markdown,
        )
        assertEquals("SupportBundle(redacted)", report.toString())
    }

    @Test
    fun absentSourcesAreDistinctFromEmptySnapshots() {
        assertEquals("{\"schemaVersion\":1}\n", SupportBundle.generate().json)
        val empty = SupportBundle.generate(journal = InMemoryOperationJournal().snapshot(), records = emptyList())
        assertEquals("{\"schemaVersion\":1,\"localOperations\":[],\"browserEvents\":{},\"omittedRecords\":0}\n",
            empty.json)
        assertTrue("Sin operaciones registradas." in empty.markdown)
        assertTrue("Registros omitidos: 0" in empty.markdown)
    }

    @Test
    fun apiLevelCannotCarryArbitraryNumericIdentifiers() {
        for (invalid in listOf(Int.MIN_VALUE, -1, 0, 25, 100, Int.MAX_VALUE)) {
            val report = SupportBundle.generate(androidApi = invalid)
            assertEquals(SupportBundle.generate().json, report.json)
            assertEquals(SupportBundle.generate().markdown, report.markdown)
        }
        for (level in listOf(26, 36, 99)) {
            assertEquals("{\"schemaVersion\":1,\"androidApi\":$level}\n", SupportBundle.generate(level).json)
        }
    }

    @Test
    fun allCombinationsAtCapacityStayBoundedAndIndependentOfOrderAndMetadata() {
        val pairs = OperationKind.entries.flatMap { kind -> LocalOutcome.entries.map { kind to it } }
        val operations = List(InMemoryOperationJournal.MAX_CAPACITY) { pairs[it % pairs.size] }
        val lines = List(SupportBundle.MAX_RECORDS) {
            "event=${BrowserSignal.entries[it % BrowserSignal.entries.size]} host=external"
        }
        val original = InMemoryOperationJournal(operations.size)
        val reverse = InMemoryOperationJournal(operations.size)
        operations.forEach { original.append(it.first, it.second, Instant.MIN) }
        operations.reversed().forEach { reverse.append(it.first, it.second, Instant.MAX) }
        val a = SupportBundle.generate(36, original.snapshot(), lines)
        val b = SupportBundle.generate(36, reverse.snapshot(), lines.reversed())
        assertEquals(a.json, b.json)
        assertEquals(a.markdown, b.markdown)
        for (text in listOf(a.json, a.markdown)) {
            assertTrue(text.toByteArray().size <= SupportBundle.MAX_EXPORT_BYTES)
            assertFalse("external" in text)
        }
        for ((kind, outcome) in pairs) {
            val count = operations.count { it == (kind to outcome) }
            assertTrue("""{"kind":"$kind","outcome":"$outcome","count":$count}""" in a.json)
        }
        for (signal in BrowserSignal.entries) {
            val count = lines.count { it.startsWith("event=$signal ") }
            assertTrue("\"$signal\":$count" in a.json)
            assertTrue("- ${signal.description} ($count)" in a.markdown)
        }
        assertEquals(operations.size, original.snapshot().entries.size)
    }

    @Test
    fun anOversizedRecordIsDroppedInFullWithoutDiscardingItsNeighbours() {
        val exact = "event=NETWORK_ERROR cause=".padEnd(SupportBundle.MAX_RECORD_UNITS, 'k')
        val records = mutableListOf(exact, exact + "x", "event=NETWORK_ERROR")
        val result = SupportBundle.generate(records = records)
        records.clear()
        assertEquals(
            """{"schemaVersion":1,"browserEvents":{"NETWORK_ERROR":2},"omittedRecords":1}""" + "\n",
            result.json,
        )
    }

    @Test
    fun totalBudgetIsInclusiveAndOverBudgetNeverYieldsAPartialEventCount() {
        val row = "event=NETWORK_ERROR message=".padEnd(SupportBundle.MAX_RECORD_UNITS, 'z')
        val exact = List(SupportBundle.MAX_TOTAL_UNITS / row.length) { row }
        val result = SupportBundle.generate(records = exact)
        assertTrue("\"NETWORK_ERROR\":${exact.size}" in result.json)
        val tooLarge = SupportBundle.generate(36, records = exact + "z")
        assertEquals("{\"schemaVersion\":1,\"androidApi\":36,\"diagnosticsOmitted\":true}\n", tooLarge.json)
        assertTrue("por su tamaño" in tooLarge.markdown)
        assertFalse("Error de red" in tooLarge.markdown)
    }

    @Test
    fun recordCountIsCappedBeforeReadingAnyData() {
        val tooMany = object : AbstractList<String>() {
            override val size = SupportBundle.MAX_RECORDS + 1
            override fun get(index: Int): String = error("Should not inspect this batch")
        }
        assertEquals("{\"schemaVersion\":1,\"diagnosticsOmitted\":true}\n",
            SupportBundle.generate(records = tooMany).json)
    }
}
