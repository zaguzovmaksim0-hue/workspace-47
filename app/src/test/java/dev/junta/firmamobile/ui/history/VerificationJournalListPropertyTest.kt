package dev.junta.firmamobile.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class VerificationJournalListPropertyTest {
    @Test
    fun seedPreservesMembershipOrderDateHeadingsAndFullSnapshotCounts() {
        val random = Random(0x112026)
        val anchor = Instant.parse("2026-10-25T01:00:00Z")
        val zones = listOf("Europe/Madrid", "Atlantic/Canary", "Pacific/Kiritimati", "America/New_York")
        repeat(250) {
            val journal = InMemoryOperationJournal()
            repeat(random.nextInt(0, 80)) {
                journal.append(OperationKind.VERIFY, LocalOutcome.entries.random(random),
                    anchor.plusSeconds(random.nextLong(-172_800, 172_801)))
            }
            val snapshot = journal.snapshot()
            val zone = ZoneId.of(zones.random(random))
            for (filter in VerificationJournalFilter.entries) {
                val list = presentJournalList(snapshot, filter, zone)
                val expected = snapshot.entries.filter(filter::matches).sortedByDescending { it.sequence }
                assertEquals(expected, list.rows.map { it.entry })
                assertEquals(expected.size, list.rows.map { it.entry.sequence }.distinct().size)
                val days = expected.map { it.occurredAt.atZone(zone).toLocalDate() }
                assertEquals(days.distinct(), list.rows.mapNotNull { it.heading })
                for (category in VerificationJournalFilter.entries) {
                    assertEquals(snapshot.entries.count(category::matches), list.counts.getValue(category))
                }
            }
        }
    }

    @Test
    fun clockRollbackKeepsAppendOrderAndRepeatedDayIsShownInlineWithoutDuplicateHeading() {
        val journal = InMemoryOperationJournal()
        val a = Instant.parse("2026-12-06T23:00:00Z")
        val b = Instant.parse("2026-12-07T00:05:00Z")
        for (time in listOf(a, b, a)) journal.append(OperationKind.VERIFY, LocalOutcome.COMPLETED, time)
        val rows = presentJournalList(journal.snapshot(), VerificationJournalFilter.ALL, ZoneId.of("UTC")).rows
        assertEquals(listOf(3L, 2L, 1L), rows.map { it.entry.sequence })
        assertNotNull(rows[0].heading)
        assertNotNull(rows[1].heading)
        assertFalse(rows[0].repeatDate)
        assertNull(rows[2].heading)
        assertTrue(rows[2].repeatDate)
    }

    @Test
    fun timesOutsideTheCivilCalendarDoNotCrashTheJournalOrInventDates() {
        val journal = InMemoryOperationJournal()
        for (time in listOf(Instant.MIN, Instant.MAX)) journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, time)
        val rows = presentJournalList(journal.snapshot(), VerificationJournalFilter.ALL, ZoneId.of("Europe/Madrid")).rows
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.localTime == null && it.heading == null })
    }

    @Test
    fun exportWhileFilteringContainsTheEntireDetachedSessionInOriginalOrder() = runBlocking {
        val journal = InMemoryOperationJournal()
        LocalOutcome.entries.forEach { journal.append(OperationKind.VERIFY, it, Instant.EPOCH) }
        val controller = VerificationJournalController(journal, this, Dispatchers.Unconfined)
        controller.use {
            val snapshot = controller.state.value.snapshot
            val filtered = presentJournalList(snapshot, VerificationJournalFilter.FAILED, ZoneId.of("UTC"))
            assertEquals(1, filtered.rows.size)
            assertEquals(3, filtered.counts.getValue(VerificationJournalFilter.ALL))
            val bytes = ByteArrayOutputStream()
            val ticket = requireNotNull(controller.beginExport())
            controller.exportTo(ticket, JournalExportDestination { bytes })
            kotlinx.coroutines.yield()
            assertEquals(JournalExportStatus.EXPORTED, controller.state.value.exportStatus)
            assertArrayEquals(OperationJournalJson.toUtf8(snapshot), bytes.toByteArray())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class VerificationJournalLazyListTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun longJournalAtDoubleFontSizeComposesRowsOnDemandAndCanScrollBySequence() {
        val journal = InMemoryOperationJournal(InMemoryOperationJournal.MAX_CAPACITY)
        repeat(InMemoryOperationJournal.MAX_CAPACITY) { i ->
            journal.append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH.plusSeconds(i.toLong()))
        }
        val state = VerificationJournalState(journal.snapshot())
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    Box(Modifier.size(300.dp, 360.dp)) { verificationJournalContent(state, {}, { false }) }
                }
            }
        }
        rule.onNodeWithTag("verification-journal-row-1").assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-list").performScrollToKey(1L)
        rule.onNodeWithTag("verification-journal-row-1").assertExists()
        rule.onNodeWithTag("verification-journal-row-64").assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-list").performScrollToKey(64L)
        rule.onNodeWithTag("verification-journal-row-64").assertExists()
    }
}
