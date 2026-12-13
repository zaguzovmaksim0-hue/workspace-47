package dev.junta.firmamobile.gestorledger

import java.math.BigDecimal
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GestorReportTest {
    private val key = FilingKey("gestoria", "DOC-45")
    private val record = FiledProcedure(
        key, Instant.EPOCH, "Junta", "Inscripción", FilingStatus.UNKNOWN, null, "000045XY",
    )
    private val header = listOf(
        "Perfil", "Referencia", "Presentación (UTC)", "Organismo", "Trámite", "Estado", "Importe (EUR)",
        "Código seguro de verificación",
    )

    @Test
    fun emptySnapshotIsMachineReadableAndOnlyCsvHasTheBom() {
        val report = GestorLedger().report("gestoria")
        val json = "{\"schemaVersion\":1,\"profileId\":\"gestoria\",\"entries\":[]}\n"
        assertArrayEquals(json.toByteArray(Charsets.UTF_8), report.toJsonUtf8())
        val bytes = report.toCsvUtf8()
        assertArrayEquals(byteArrayOf(-17, -69, -65), bytes.copyOf(3))
        assertEquals(listOf(header), readCsv(bytes))
        bytes.fill(0)
        assertEquals(listOf(header), readCsv(report.toCsvUtf8()))
    }

    @Test
    fun quotedSpanishLabelsAndLineBreaksRemainInsideOneRecord() {
        val entry = record.copy(
            authority = "Oficina, \"Sur\"",
            procedure = "Tasa \\ modelo\r\n790\t📄",
            amountEur = BigDecimal("131.400"),
        )
        val snapshot = report(entry)
        val expected = """{"schemaVersion":1,"profileId":"gestoria","entries":[{"reference":"DOC-45",""" +
            """"submittedAt":"1970-01-01T00:00:00Z","authority":"Oficina, \"Sur\"",""" +
            """"procedure":"Tasa \\ modelo\r\n790\t📄","status":"UNKNOWN",""" +
            """"amountEur":"131.40","verificationCode":"000045XY"}]}""" + "\n"
        assertEquals(expected, snapshot.toJsonUtf8().decodeToString())
        val cells = listOf(
            "gestoria", "DOC-45", Instant.EPOCH.toString(), entry.authority, entry.procedure,
            "Sin confirmar", "131.40", "000045XY",
        )
        assertEquals(listOf(header, cells), readCsv(snapshot.toCsvUtf8()))
    }

    @Test
    fun unknownAndZeroAndCreditAreDistinctWithLocaleIndependentCents() {
        val missing = report(record.copy(verificationCode = null))
        val noPayment = report(record.copy(amountEur = BigDecimal.ZERO))
        val credit = report(record.copy(amountEur = BigDecimal("-17.5")))
        assertTrue(missing.toJsonUtf8().decodeToString().contains("\"amountEur\":null,\"verificationCode\":null"))
        assertTrue(noPayment.toJsonUtf8().decodeToString().contains("\"amountEur\":\"0.00\""))
        assertTrue(credit.toJsonUtf8().decodeToString().contains("\"amountEur\":\"-17.50\""))
        assertEquals(listOf("", ""), readCsv(missing.toCsvUtf8()).last().takeLast(2))
        assertEquals("0.00", readCsv(noPayment.toCsvUtf8()).last()[6])
        assertEquals("'-17.50", readCsv(credit.toCsvUtf8()).last()[6])
    }

    @Test
    fun dangerousPrefixesAreGuardedAfterLeadingInvisibleCharactersInBothFreeTextColumns() {
        for (prefix in listOf("", "\uFEFF ", "\u00A0\u200B", "\u3000", "\u2060", "  ")) {
            for (sign in "=+-@\t\r\n＝＋－＠﹦﹢﹣﹫−") {
                val text = prefix + sign + "Texto, \"documento\""
                val result = report(record.copy(authority = text, procedure = text))
                val row = readCsv(result.toCsvUtf8()).last()
                assertEquals("'" + text, row[3])
                assertEquals("'" + text, row[4])
                assertFalse(result.toJsonUtf8().decodeToString().contains("\"authority\":\"'"))
            }
        }
    }

    @Test
    fun seededRoundTripPreservesEveryFieldAfterCsvEscaping() {
        val random = Random(4513)
        val fragments = listOf(",", ";", "ñ", "\"", "¿", "\n", "\r", "\r\n", "\t", "'@", " \\ ", "📎", "中")
        val ledger = GestorLedger()
        val expected = mutableListOf(header)
        repeat(512) { i ->
            val authority = "Sede " + List(12) { fragments.random(random) }.joinToString("")
            val procedure = "Gestión " + List(24) { fragments.random(random) }.joinToString("")
            val amount = BigDecimal.valueOf(random.nextLong(0, 1_000_000_000), 2)
            val state = FilingStatus.entries.random(random)
            val time = Instant.EPOCH.plusNanos(i.toLong())
            val ref = "REG/" + i
            ledger.record(
                FiledProcedure(FilingKey("gestoria", ref), time, authority, procedure, state, amount, "COD-" + i),
            )
            expected += listOf(
                "gestoria", ref, time.toString(), authority, procedure, state.spanish,
                amount.toPlainString(), "COD-" + i,
            )
        }
        assertEquals(expected, readCsv(ledger.report("gestoria", true).toCsvUtf8()))
    }

    @Test
    fun directSnapshotCannotSmuggleAnotherProfileThroughAnAliasedList() {
        val selected = mutableListOf(record)
        val snapshot = GestorReport("gestoria", selected)
        selected += record.copy(key = key.copy(profileId = "otro"))
        assertEquals(listOf(record), snapshot.entries)
        assertThrows(IllegalArgumentException::class.java) { GestorReport("gestoria", selected) }
    }

    private fun report(entry: FiledProcedure) = GestorLedger().apply { record(entry) }.report("gestoria", true)

    // Independent strict reader: a row separator or comma is structural only outside quoted fields.
    private fun readCsv(bytes: ByteArray): List<List<String>> {
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        assertTrue(text.startsWith('\uFEFF'))
        val result = mutableListOf<List<String>>()
        var pos = 1
        while (pos < text.length) {
            val row = mutableListOf<String>()
            do {
                assertEquals('"', text[pos++])
                val cell = StringBuilder()
                while (true) {
                    val next = text[pos++]
                    if (next == '"') {
                        if (text[pos] != '"') break
                        pos++
                    }
                    cell.append(next)
                }
                row.add(cell.toString())
            } while (text[pos++] == ',')
            assertEquals("\r\n", text.substring(pos - 1, pos + 1))
            pos++
            result.add(row)
        }
        return result
    }
}
