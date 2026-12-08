package dev.junta.firmamobile.ui

import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.JournalExportDestination
import dev.junta.firmamobile.ui.history.JournalExportStatus
import dev.junta.firmamobile.ui.history.JournalExportWriter
import dev.junta.firmamobile.ui.history.openEmptyJournalTarget
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.IDN
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalExportAndSiteDialogsPropertyTest {
    @Test
    fun onlyAProvenEmptySelectionAndAStillEmptyOpenedDescriptorMayReceiveJournalBytes() = runBlocking {
        val random = Random(0x5AFE)
        val sizes = listOf(null, -1L, 0L, 1L, Long.MAX_VALUE)
        for (declared in sizes) for (actual in sizes.filterNotNull()) checkTarget(declared, actual)
        repeat(128) {
            val actual = if (random.nextBoolean()) 0L else random.nextLong(1, Long.MAX_VALUE)
            checkTarget(if (random.nextBoolean()) actual else sizes.random(random), actual)
        }
    }

    private suspend fun checkTarget(declared: Long?, actual: Long) {
        val file = RecordingFile()
        var opens = 0
        var outputOpens = 0
        val data = byteArrayOf(21, 42)
        val destination = JournalExportDestination {
            openEmptyJournalTarget(declared, { opens++; file }, { actual }) { outputOpens++; it }
        }
        val mayOpen = declared == null || declared == 0L
        val allowed = mayOpen && actual == 0L
        val result = JournalExportWriter.write(data, destination)
        assertEquals(if (allowed) JournalExportStatus.EXPORTED else JournalExportStatus.FAILED, result)
        assertEquals(if (mayOpen) 1 else 0, opens)
        assertEquals(if (allowed) 1 else 0, outputOpens)
        assertEquals(opens, file.closes)
        assertArrayEquals(if (allowed) byteArrayOf(21, 42) else byteArrayOf(), file.toByteArray())
        assertArrayEquals(byteArrayOf(0, 0), data)
    }

    @Test
    fun emptyOwnedPayloadDoesNotOpenAnyDestination() = runBlocking {
        var opens = 0
        val target = JournalExportDestination { opens++; RecordingFile() }
        assertEquals(JournalExportStatus.FAILED, JournalExportWriter.write(byteArrayOf(), target))
        assertEquals(0, opens)
    }

    @Test
    fun descriptorOwnershipIsReleasedWhenStatOrStreamCreationFails() = runBlocking {
        for (failStat in listOf(false, true)) {
            val file = RecordingFile()
            val bytes = byteArrayOf(3, 5)
            val target = JournalExportDestination {
                openEmptyJournalTarget(0, { file }, { if (failStat) throw IOException() else 0L }) {
                    throw IOException()
                }
            }
            assertEquals(JournalExportStatus.FAILED, JournalExportWriter.write(bytes, target))
            assertEquals(1, file.closes)
            assertEquals(0, file.size())
            assertArrayEquals(byteArrayOf(0, 0), bytes)
        }
    }

    @Test
    fun exportsContainOnlyTheFourCoarseTypedFieldsForEveryGeneratedEntry() {
        val random = Random(7391)
        repeat(24) {
            val journal = InMemoryOperationJournal()
            repeat(random.nextInt(1, 50)) {
                journal.append(OperationKind.entries.random(random), LocalOutcome.entries.random(random),
                    Instant.ofEpochSecond(random.nextLong(0, 2_000_000_000)))
            }
            val snapshot = journal.snapshot()
            val expected = snapshot.entries.joinToString(",") { e ->
                """{"sequence":${e.sequence},"occurredAt":"${e.occurredAt}",""" +
                    """"kind":"${e.kind}","outcome":"${e.outcome}"}"""
            }
            val bytes = OperationJournalJson.toUtf8(snapshot)
            assertEquals("{\"schemaVersion\":1,\"entries\":[$expected]}\n", bytes.decodeToString())
        }
    }

    @Test
    fun genuineLabelsAndSpanishInternationalizedHostsRemainReadable() {
        val spanish = "Deputación, sol·licitud, España y Agència"
        assertEquals(spanish, ConsentDisplayText.label(spanish))
        assertEquals("Solicitud 📄", ConsentDisplayText.label("Solicitud 📄"))
        assertEquals(IDN.toASCII("españa.es"), ConsentDisplayText.host("ESPAÑA.es"))
        val details = ExternalAppConsentDetails("SEDE.example.es", "mailto", null, "boe.example.es",
            "ayuda@example.es", spanish)
        assertTrue(details.canOpenApp)
        assertEquals("sede.example.es", details.sourceHost)
        assertEquals("boe.example.es", details.fallbackHost)
        assertEquals(spanish, details.contactSubject)
    }

    @Test
    fun ambiguousControlAndDirectionCharactersAreNeverRemovedToManufactureAnIdentity() {
        val random = Random(56799)
        val markers = listOf("\u0000", "\n", "\u0085", "\u200e", "\u2029", "\u202e",
            "\u2067", "\u2028", "\uD800", String(Character.toChars(0xE0001)))
        val base = "sede.example.es"
        for (marker in markers) repeat(16) {
            val at = random.nextInt(base.length + 1)
            val ambiguous = base.substring(0, at) + marker + base.substring(at)
            assertNull(ConsentDisplayText.label(ambiguous))
            assertNull(ConsentDisplayText.host(ambiguous))
            val invalidSource = ExternalAppConsentDetails(ambiguous, "tel", null, base)
            assertFalse(invalidSource.canOpenApp)
            assertNull(invalidSource.fallbackHost)
            val invalidSubject = ExternalAppConsentDetails(base, "mailto", null, null, "ayuda@example.es", ambiguous)
            assertFalse(invalidSubject.canOpenApp)
            assertNull(invalidSubject.contactSubject)
        }
        assertNull(ConsentDisplayText.label("a".repeat(257)))
        assertNull(ExternalAppConsentDetails(base, "tel", null, "bad\n.example").fallbackHost)
    }

    private class RecordingFile : ByteArrayOutputStream() {
        var closes = 0
        override fun close() { closes++; super.close() }
    }
}
