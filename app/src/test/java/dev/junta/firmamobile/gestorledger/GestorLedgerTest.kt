package dev.junta.firmamobile.gestorledger

import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GestorLedgerTest {
    private val time = Instant.parse("2026-03-29T01:00:00.123456789Z")
    private val key = FilingKey("persona", "2026/0045")
    private val item = FiledProcedure(
        key, time, "Oficina municipal", "Alta en el padrón", FilingStatus.SUBMITTED, BigDecimal("12.30"), "CSV-XY_9",
    )

    @Test
    fun sameReferenceInDifferentProfilesIsIndependentEvenForUpdatesAndRemoval() {
        val ledger = GestorLedger()
        val otherKey = key.copy(profileId = "empresa")
        ledger.record(item)
        ledger.record(item.copy(key = otherKey, procedure = "Declaración", verificationCode = "OtroCodigo"))
        val snapshot = ledger.report("persona", includeVerificationCodes = true)
        assertEquals(listOf(item), snapshot.entries)
        assertFalse(snapshot.toCsvUtf8().decodeToString().contains("OtroCodigo"))
        assertFalse(snapshot.toJsonUtf8().decodeToString().contains("Declaración"))
        assertTrue(ledger.changeStatus(key, FilingStatus.SUBMITTED, FilingStatus.ACTION_REQUIRED))
        assertFalse(ledger.changeStatus(key, FilingStatus.SUBMITTED, FilingStatus.ACCEPTED))
        assertEquals(FilingStatus.ACTION_REQUIRED, ledger.report("persona").entries.single().status)
        assertEquals(FilingStatus.SUBMITTED, ledger.report("empresa").entries.single().status)
        assertTrue(ledger.remove(key))
        assertFalse(ledger.remove(key))
        assertFalse(ledger.changeStatus(key, FilingStatus.REJECTED, FilingStatus.ACCEPTED))
        assertTrue(ledger.report("persona").entries.isEmpty())
        assertEquals(otherKey, ledger.report("empresa").entries.single().key)
        assertEquals(listOf(item), snapshot.entries)
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.entries as MutableList).clear() }
    }

    @Test
    fun addingOrRemovingALaterVerificationCodeCannotChangeStatusOrAReleasedSnapshot() {
        val ledger = GestorLedger()
        ledger.record(item.copy(verificationCode = null))
        val before = ledger.report("persona", true)
        assertTrue(ledger.changeVerificationCode(key, null, "NEW-9"))
        assertFalse(ledger.changeVerificationCode(key, null, "STALE"))
        assertFalse(ledger.changeVerificationCode(key.copy(profileId = "unknown"), null, "OTHER"))
        assertThrows(IllegalArgumentException::class.java) { ledger.changeVerificationCode(key, "NEW-9", "bad code") }
        assertEquals(item.copy(verificationCode = "NEW-9"), ledger.report("persona", true).entries.single())
        assertEquals(null, before.entries.single().verificationCode)
        assertTrue(ledger.changeVerificationCode(key, "NEW-9", null))
        assertEquals(before.entries, ledger.report("persona", true).entries)
    }

    @Test
    fun codesRequireOptInAndNeverInferAnOutcome() {
        val ledger = GestorLedger()
        ledger.record(item.copy(status = FilingStatus.UNKNOWN))
        val report = ledger.report("persona")
        assertEquals(item.copy(status = FilingStatus.UNKNOWN, verificationCode = null), report.entries.single())
        assertFalse(report.toJsonUtf8().decodeToString().contains("CSV-XY_9"))
        assertFalse(report.toCsvUtf8().decodeToString().contains("CSV-XY_9"))
        assertEquals("CSV-XY_9", ledger.report("persona", true).entries.single().verificationCode)
        assertTrue(ledger.report("Persona").entries.isEmpty())
        assertEquals("FilingKey(redacted)", key.toString())
        assertEquals("FiledProcedure(redacted)", item.toString())
        assertFalse(report.toString().contains("persona"))
    }

    @Test
    fun invalidAndOversizeFieldsFailWithoutSilentlyRoundingOrDroppingData() {
        val invalid = listOf("", "\u200B ", "a\u0000b", "x\u001B", "a\uD800", "\uDC10", "a".repeat(257))
        for (text in invalid) {
            assertThrows(IllegalArgumentException::class.java) { item.copy(procedure = text) }
            assertThrows(IllegalArgumentException::class.java) { item.copy(authority = text) }
        }
        for (text in listOf(" a", "x\n", "@x", " ", "a".repeat(97))) {
            assertThrows(IllegalArgumentException::class.java) { key.copy(reference = text) }
            assertThrows(IllegalArgumentException::class.java) { item.copy(verificationCode = text) }
            assertThrows(IllegalArgumentException::class.java) { GestorLedger().report(text) }
        }
        for (value in listOf("0.001", "1E+100000000", "1E-100000000", "1000000000000")) {
            assertThrows(IllegalArgumentException::class.java) { item.copy(amountEur = BigDecimal(value)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            GestorLedger().report("persona", fromInclusive = time, untilExclusive = time)
        }
    }

    @Test
    fun capacityAndDuplicateCannotEvictAnExistingRecord() {
        val ledger = GestorLedger()
        ledger.record(item)
        assertThrows(IllegalArgumentException::class.java) { ledger.record(item.copy(status = FilingStatus.ACCEPTED)) }
        repeat(GestorLedger.MAX_ENTRIES - 1) { ledger.record(item.copy(key = key.copy(reference = "ID-$it"))) }
        val extra = item.copy(key = key.copy(reference = "extra"))
        assertThrows(IllegalStateException::class.java) { ledger.record(extra) }
        assertEquals(GestorLedger.MAX_ENTRIES, ledger.report("persona").entries.size)
        assertEquals(item, ledger.report("persona", true).entries.first())
        assertTrue(ledger.remove(key))
        ledger.record(extra)
        assertEquals(extra, ledger.report("persona", true).entries.last())
    }

    @Test
    fun fixedSeedReportsAreChronologicalScopeBoundAndIndependentOfAppendOrder() {
        val random = Random(4501)
        val source = List(400) { i ->
            item.copy(
                key = FilingKey("p${random.nextInt(6)}", "R-$i"),
                submittedAt = time.plusSeconds(random.nextLong(8)),
                status = FilingStatus.entries.random(random),
            )
        }
        val ledger = GestorLedger()
        val reversed = GestorLedger()
        source.forEach(ledger::record)
        source.asReversed().forEach(reversed::record)
        repeat(80) {
            val id = "p${random.nextInt(6)}"
            val from = time.plusSeconds(random.nextLong(6))
            val until = from.plusSeconds(random.nextLong(1, 5))
            val expected = source.filter { it.key.profileId == id && it.submittedAt >= from && it.submittedAt < until }
                .sortedWith(compareBy({ it.submittedAt }, { it.key.reference }))
            val first = ledger.report(id, true, from, until)
            val second = reversed.report(id, true, from, until)
            assertEquals(expected, first.entries)
            assertArrayEquals(first.toCsvUtf8(), second.toCsvUtf8())
            assertArrayEquals(first.toJsonUtf8(), second.toJsonUtf8())
        }
    }

    @Test
    fun competingStatusChangesCannotBothOverwriteTheSameObservation() {
        val ledger = GestorLedger()
        ledger.record(item)
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val updates = listOf(FilingStatus.ACCEPTED, FilingStatus.REJECTED).map { next ->
                pool.submit<Boolean> {
                    gate.await()
                    ledger.changeStatus(key, FilingStatus.SUBMITTED, next)
                }
            }
            gate.countDown()
            assertEquals(1, updates.count { it.get(5, TimeUnit.SECONDS) })
        } finally {
            pool.shutdownNow()
        }
    }
}
