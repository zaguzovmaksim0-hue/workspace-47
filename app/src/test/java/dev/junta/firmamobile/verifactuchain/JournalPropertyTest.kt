package dev.junta.firmamobile.verifactuchain

import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JournalPropertyTest {
    @Test fun fixedSeedMixedJournalMatchesIndependentCentAndDigestOraclesAndStopsAtItsBound() {
        val rng = Random(0x56465231L)
        val chain = Fixtures.chain()
        val open = mutableListOf<InvoiceId>()
        var last = ""
        var serialNumber = 0
        repeat(1000) {
            val expectedInput: String
            val row: JournalRecord
            if (open.isNotEmpty() && rng.nextInt(3) == 0) {
                val id = open.removeAt(rng.nextInt(open.size))
                row = chain.append(Anulacion(id))
                expectedInput = "IDEmisorFacturaAnulada=89890001K&NumSerieFacturaAnulada=" + id.serial +
                    "&FechaExpedicionFacturaAnulada=12-01-2026"
                assertEquals(InvoiceState.CANCELLED, chain.status(id))
            } else {
                val base = rng.nextInt(30000) + 1
                val (rate, perHundred) = listOf(
                    VatRate.SUPER_REDUCED to 4, VatRate.REDUCED to 10, VatRate.STANDARD to 21,
                )[rng.nextInt(3)]
                val tax = (base * perHundred + 50) / 100
                val template = if (rng.nextBoolean()) Fixtures.simple else Fixtures.full
                val type = if (template.recipient == null) "F2" else "F1"
                val serial = type + " + &%/#? " + (++serialNumber)
                val id = template.id.copy(serial = serial)
                val line = VatLine("EUR", cents(base), rate, cents(tax), cents(base + tax))
                open.add(id)
                row = chain.append(template.copy(id = id, line = line))
                expectedInput = "IDEmisorFactura=89890001K&NumSerieFactura=" + serial +
                    "&FechaExpedicionFactura=12-01-2026&TipoFactura=" + type +
                    "&CuotaTotal=" + cents(tax) + "&ImporteTotal=" + cents(tax + base)
                val query = URI(chain.qr(id).revealUrl()).rawQuery.split('&')
                assertEquals(4, query.size)
                assertEquals(serial, URLDecoder.decode(query[1].substringAfter('='), "UTF-8"))
                assertEquals("importe=" + cents(tax + base), query[3])
            }
            val input = expectedInput + "&Huella=" + last + "&FechaHoraHusoGenRegistro=2026-01-12T12:22:33+01:00"
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            last = BigInteger(1, bytes).toString(16).uppercase().padStart(64, '0')
            assertEquals(last, row.huella)
        }

        val checkpoint = chain.anchor()
        val reader = Fixtures.chain()
        val rows = chain.records()
        assertEquals(ChainCheck(ChainStatus.MATCHES_ANCHOR), reader.audit(rows, checkpoint))
        repeat(25) {
            val index = rng.nextInt(rows.size)
            val edit = rows.toMutableList()
            edit[index] = edit[index].copy(huella = "0".repeat(64))
            assertEquals(ChainCheck(ChainStatus.HASH, index), reader.audit(edit, checkpoint))
        }
        assertThrows(IllegalArgumentException::class.java) { chain.append(Fixtures.full) }
        assertEquals(checkpoint, chain.anchor())
    }

    @Test fun duplicateConcurrentAddsHaveASingleWinnerAndNoInvisibleFork() {
        val c = Fixtures.chain()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = List(32) { Callable { runCatching { c.append(Fixtures.full) } } }
            val results = pool.invokeAll(tasks).map { it.get() }
            assertEquals(1, results.count { it.isSuccess })
            assertEquals(31, results.count { it.exceptionOrNull() is IllegalArgumentException })
            assertEquals(1, c.records().size)
            c.append(Anulacion(Fixtures.id))
            assertEquals(ChainCheck(ChainStatus.MATCHES_ANCHOR), c.audit(c.records(), c.anchor()))
        } finally {
            pool.shutdownNow()
        }
    }

    private fun cents(value: Int) = (value / 100).toString() + "." + (value % 100).toString().padStart(2, '0')
}
