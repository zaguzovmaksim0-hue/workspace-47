package dev.junta.firmamobile.verifactuchain

import dev.junta.firmamobile.verifactuchain.Fixtures.chain
import dev.junta.firmamobile.verifactuchain.Fixtures.full
import dev.junta.firmamobile.verifactuchain.Fixtures.id
import dev.junta.firmamobile.verifactuchain.Fixtures.simple
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class VeriFactuChainTest {
    private fun journal() = chain().apply {
        append(full)
        append(simple)
        append(Anulacion(id))
        append(full.copy(id = id.copy(serial = "A/0002")))
    }

    @Test fun independentPythonHashlibVectorsIncludeCancellationOfANonAdjacentInvoice() {
        val journal = journal()
        val records = journal.records()
        assertEquals(
            listOf(
                "2AE33890921C98F082AB3670B477905D16CCBC2AE916D49E8EEDA20F1FF9FED7",
                "71B44340781C79D6EEA2899D95C6F5DB2D2C7BFD4F347FB137FB48A8817FF18F",
                "8F4A9737ABB57B68BEAC51207CDBCD35076BDFA090F774D0B197203C787153E9",
                "5B1BA76A21FC75231EC7A9C714D552FBC3DFD7431CD21C1BF4E2E305D1790401",
            ),
            records.map { it.huella },
        )
        assertNull(records.first().previous)
        records.zipWithNext { a, b -> assertEquals(RecordLink(a.event.id, a.huella), b.previous) }
        assertEquals(InvoiceState.CANCELLED, journal.status(id))
        assertEquals(InvoiceState.ACTIVE, journal.status(simple.id))
        assertEquals(InvoiceState.UNKNOWN, journal.status(id.copy(issued = id.issued.minusDays(1))))
        assertEquals(ChainCheck(ChainStatus.MATCHES_ANCHOR), chain().audit(records, journal.anchor()))
        assertEquals("[fiscal data redacted]", records.first().toString())
    }

    @Test fun invalidEditsDoNotMutatePriorHistoryAndCancelledNumbersCannotBeReused() {
        val source = journal()
        val before = source.anchor()
        listOf(
            full, simple, Anulacion(id), Anulacion(simple.id.copy(issued = id.issued.minusDays(1))),
            Anulacion(id.copy(serial = "UNKNOWN")), full.copy(id = id.copy(issuerNif = "Y0000000Z")),
            full.copy(id = id.copy(serial = "A/003", issued = id.issued.plusDays(1))),
            full.copy(id = id.copy(serial = "A/003", issued = LocalDate.of(2024, 10, 27))),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { source.append(invalid) }
            assertEquals(before, source.anchor())
        }
        assertThrows(IllegalArgumentException::class.java) { source.qr(id) }
        assertThrows(IllegalArgumentException::class.java) { source.qr(id.copy(serial = "UNKNOWN")) }
        assertThrows(IllegalArgumentException::class.java) { chain().append(Anulacion(id)) }
    }

    @Test fun reportsFirstBrokenLinkOrFieldAndSeparatesUnpinnedConsistencyFromIntegrity() {
        val source = journal()
        val r = source.records()
        val reader = chain()
        val anchor = source.anchor()
        fun altered(record: JournalRecord) = listOf(r[0], record, r[2], r[3])
        fun changed(record: JournalRecord, reason: ChainStatus) {
            assertEquals(ChainCheck(reason, 1), reader.audit(altered(record), anchor))
        }
        changed(r[1].copy(previous = null), ChainStatus.LINK)
        changed(r[1].copy(previous = RecordLink(simple.id, r[0].huella)), ChainStatus.LINK)
        changed(r[1].copy(previous = RecordLink(id, r[1].huella)), ChainStatus.LINK)
        changed(r[1].copy(huella = r[1].huella.lowercase()), ChainStatus.HASH)
        changed(r[1].copy(event = simple.copy(line = full.line)), ChainStatus.HASH)
        changed(r[1].copy(generatedAt = r[1].generatedAt.minusSeconds(1)), ChainStatus.TIME)
        changed(r[1].copy(generatedAt = r[1].generatedAt.plusSeconds(1)), ChainStatus.TIME)
        changed(r[1].copy(generatedAt = r[1].generatedAt.withOffsetSameInstant(ZoneOffset.UTC)), ChainStatus.TIME)
        changed(r[1].copy(generatedAt = r[1].generatedAt.plusNanos(1)), ChainStatus.TIME)
        changed(r[1].copy(profile = Fixtures.profile.copy(system = Fixtures.system.copy(version = "2"))), ChainStatus.SCOPE)
        changed(r[1].copy(event = full), ChainStatus.DUPLICATE)
        changed(r[1].copy(event = Anulacion(simple.id)), ChainStatus.MISSING_ACTIVE)
        assertEquals(ChainCheck(ChainStatus.LINK, 0), reader.audit(r.drop(1)))
        assertEquals(ChainCheck(ChainStatus.LINK, 1), reader.audit(listOf(r[0], r[2], r[1], r[3])))
        assertEquals(ChainCheck(ChainStatus.LINK, 1), reader.audit(listOf(r[0], r[2], r[3])))
        assertEquals(ChainCheck(ChainStatus.SIZE), reader.audit(emptyList()))
        assertEquals(ChainCheck(ChainStatus.SIZE), reader.audit(List(1001) { r[0] }))

        // Description is NOT an AEAT hash input. Nor can a chain alone detect a removed suffix.
        val edits = altered(r[1].copy(event = simple.copy(description = "Changed")))
        for (candidate in listOf(edits, r.dropLast(1))) {
            assertEquals(ChainCheck(ChainStatus.LINKS_ONLY), reader.audit(candidate))
            assertEquals(ChainCheck(ChainStatus.ANCHOR), reader.audit(candidate, anchor))
        }
    }

    @Test fun mandatesExplicitPeninsularClockAndValidGenerationDateIncludingOrderBoundary() {
        assertThrows(IllegalArgumentException::class.java) { chain(Clock.fixed(Fixtures.winter, ZoneOffset.UTC)) }
        for (day in listOf("2024-01-01", "2024-10-27", "2024-10-28")) {
            val date = LocalDate.parse(day)
            val c = chain(Clock.fixed(date.atStartOfDay(Fixtures.madrid).toInstant(), Fixtures.madrid))
            val event = full.copy(id = id.copy(issued = date))
            if (day == "2024-10-28") c.append(event)
            else assertThrows(IllegalArgumentException::class.java) { c.append(event) }
        }
    }

    @Test fun issueDateWindowIsInclusiveAndReplayedAtGenerationNotAuditTime() {
        val first = LocalDate.of(2024, 10, 28)
        val source = AdjustableClock(Instant.parse("2026-07-10T22:00:00Z"))
        val journal = chain(source)
        val local = LocalDate.of(2026, 7, 11) // Midnight in Madrid, not UTC.
        fun event(date: LocalDate) = full.copy(id = id.copy(issued = date, serial = "F/$date"))
        val row = journal.append(event(first))
        assertEquals(local, row.generatedAt.toLocalDate())
        journal.append(event(local.minusDays(1)))
        journal.append(event(local))
        val before = journal.anchor()
        val invalid = listOf(first.minusDays(1), local.plusDays(1))
        for (date in invalid) {
            assertThrows(IllegalArgumentException::class.java) { journal.append(event(date)) }
            assertEquals(before, journal.anchor())
        }
        source.current = Instant.parse("2028-07-12T10:00:00Z")
        assertEquals(ChainCheck(ChainStatus.MATCHES_ANCHOR), journal.audit(journal.records(), before))
        for (date in invalid) {
            val changed = row.copy(event = event(date))
            assertEquals(ChainCheck(ChainStatus.TIME, 0), journal.audit(listOf(changed)))
        }
    }

    @Test fun comparesInstantsAcrossDstOverlapAndRejectsActualClockRegression() {
        val source = AdjustableClock(Instant.parse("2026-10-25T00:59:59Z"))
        val c = chain(source)
        val today = LocalDate.now(source)
        val invoice = full.copy(id = id.copy(issued = today))
        assertEquals("2026-10-25T02:59:59+02:00", c.append(invoice).generatedAt.aeatTime())
        source.current = source.current.plusSeconds(1)
        assertEquals("2026-10-25T02:00:00+01:00", c.append(Anulacion(invoice.id)).generatedAt.aeatTime())
        assertEquals(ChainCheck(ChainStatus.MATCHES_ANCHOR), c.audit(c.records(), c.anchor()))
        source.current = source.current.minusSeconds(1)
        assertThrows(IllegalArgumentException::class.java) {
            c.append(simple.copy(id = simple.id.copy(issued = today)))
        }
        assertEquals(2, c.records().size)
    }

    @Test fun laterCancellationKeepsTheIssueDateAndCanPrecedeAnotherAlta() {
        val source = AdjustableClock(Fixtures.winter)
        val c = chain(source)
        c.append(full)
        source.current = source.current.plusSeconds(86400)
        val cancellation = c.append(Anulacion(id))
        assertEquals(id.issued.plusDays(1), cancellation.generatedAt.toLocalDate())
        assertEquals(id.issued, cancellation.event.id.issued)
        val later = c.append(simple.copy(id = simple.id.copy(issued = id.issued.plusDays(1))))
        assertEquals(RecordLink(id, cancellation.huella), later.previous)
        assertThrows(IllegalArgumentException::class.java) {
            c.append(full.copy(id = id.copy(issued = id.issued.plusDays(1))))
        }
        assertEquals(ChainCheck(ChainStatus.MATCHES_ANCHOR), c.audit(c.records(), c.anchor()))
    }

    private class AdjustableClock(var current: Instant) : Clock() {
        override fun getZone(): ZoneId = Fixtures.madrid
        override fun withZone(zone: ZoneId): Clock = fixed(current, zone)
        override fun instant(): Instant = current
    }
}
