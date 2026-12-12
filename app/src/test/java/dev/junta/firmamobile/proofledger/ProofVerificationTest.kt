package dev.junta.firmamobile.proofledger

import java.text.Normalizer
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofVerificationTest {
    private val start = ProofLedger.empty()
    private val first = start.record("a")
    private val second = first.record("b")
    private val third = second.record("c")

    @Test
    fun onlyExactIndependentHeadRestoresAnAppendableSnapshot() {
        val encoded = second.toUtf8()
        val restored = ProofLedger.verify(encoded, second.checkpoint) as ProofCheck.Match
        encoded.fill(0)
        assertArrayEquals(second.toUtf8(), restored.ledger.toUtf8())
        assertEquals(third.checkpoint, restored.ledger.record("c").checkpoint)
        assertEquals(ProofCheck.Unanchored, ProofLedger.verify(second.toUtf8()))
        assertTrue(ProofLedger.verify(byteArrayOf(), start.checkpoint) is ProofCheck.Match)
        assertEquals(ProofCheck.Unanchored, ProofLedger.verify(byteArrayOf()))
    }

    @Test
    fun aValidPrefixOrRecomputedHistoryIsUndetectableWithoutATrustedHead() {
        val replaced = first.record("different")
        assertNotEquals(second.checkpoint, replaced.checkpoint)
        for (candidate in listOf(start, first, replaced, third)) {
            assertEquals(ProofCheck.Unanchored, ProofLedger.verify(candidate.toUtf8()))
        }
        assertEquals(ProofCheck.Shorter, ProofLedger.verify(first.toUtf8(), second.checkpoint))
        assertEquals(ProofCheck.Shorter, ProofLedger.verify(start.toUtf8(), second.checkpoint))
        assertEquals(ProofCheck.HeadMismatch, ProofLedger.verify(replaced.toUtf8(), second.checkpoint))
        assertEquals(ProofCheck.HeadMismatch, ProofLedger.verify(third.toUtf8(), replaced.checkpoint))
        assertEquals(ProofCheck.ExtraEntries, ProofLedger.verify(third.toUtf8(), second.checkpoint))
        assertEquals(ProofCheck.ExtraEntries, ProofLedger.verify(third.toUtf8(), start.checkpoint))
    }

    @Test
    fun deletionReorderingDuplicationAndSplicingBreakLinksEvenWithoutCheckpoint() {
        val (a, b, c) = third.toUtf8().decodeToString().lines()
        val foreign = start.record("x").record("b").toUtf8().decodeToString().lines()[1]
        val changes = listOf(listOf(a, c), listOf(b, a, c), listOf(b, c), listOf(a, a, b), listOf(a, foreign))
        for (lines in changes) {
            val bytes = lines.joinToString(separator = "\n", postfix = "\n").toByteArray()
            assertEquals(ProofCheck.Invalid, ProofLedger.verify(bytes))
        }
    }

    @Test
    fun nonCanonicalSpellingUnknownFieldsAndBrokenUnicodeAreNeverSilentlyRepaired() {
        val json = first.toUtf8().decodeToString()
        val changes = listOf(
            json.dropLast(1),
            json + "\n",
            "\uFEFF$json",
            json.replace("\n", "\r\n"),
            json.replace(":", ": "),
            json.replace("ó", "\\u00f3"),
            Normalizer.normalize(json, Normalizer.Form.NFD),
            json.replace("ó", "\uD800"),
            json.replace("\"bytes\":1", "\"bytes\":01"),
            json.replace("\"bytes\":1", "\"bytes\":0"),
            json.replace("\"v\":1", "\"v\":1,\"v\":1"),
            json.replace("\"v\":1", "\"v\":2"),
            json.replace("\"v\":1", "\"other\":0,\"v\":1"),
            json.replace("\"timeMs\":0", "\"timeMs\":999999999999999"),
        )
        for (change in changes) {
            assertNotEquals(json, change)
            assertEquals(ProofCheck.Invalid, ProofLedger.verify(change.toByteArray()))
        }
        val malformed = first.toUtf8().apply { this[indexOf(0xc3.toByte())] = 0xff.toByte() }
        assertEquals(ProofCheck.Invalid, ProofLedger.verify(malformed))
    }

    @Test
    fun everySeededBitChangeIsDetectedWithinTheSerializedRecordSet() {
        val random = Random(2_612_027)
        val original = third.toUtf8()
        repeat(1_024) {
            val altered = original.copyOf()
            val index = random.nextInt(altered.size)
            altered[index] = (altered[index].toInt() xor (1 shl random.nextInt(8))).toByte()
            assertEquals(ProofCheck.Invalid, ProofLedger.verify(altered))
        }
    }

    @Test
    fun fullLedgerRoundTripsWithExactEntryCapAndNoPartialRestore() {
        var full = start
        repeat(ProofLedger.MAX_ENTRIES) { full = full.record("a") }
        val bytes = full.toUtf8()
        assertTrue(ProofLedger.verify(bytes, full.checkpoint) is ProofCheck.Match)
        assertEquals(ProofCheck.TooLarge, ProofLedger.verify(bytes + first.toUtf8()))
        assertEquals(ProofCheck.TooLarge, ProofLedger.verify(ByteArray(ProofLedger.MAX_SNAPSHOT_BYTES + 1)))
        assertThrows(IllegalStateException::class.java) { full.record("a") }
        assertFalse(full.entries.isEmpty())
    }

    @Test
    fun checkpointEncodingIsStrictlyBounded() {
        val head = first.checkpoint
        for (count in listOf(-1, 0, ProofLedger.MAX_ENTRIES + 1)) {
            assertThrows(IllegalArgumentException::class.java) { head.copy(count = count) }
        }
        for (hash in listOf("", head.headHash.uppercase(), "0".repeat(63), "a".repeat(65), "０".repeat(64))) {
            assertThrows(IllegalArgumentException::class.java) { head.copy(headHash = hash) }
        }
    }

    private fun ProofLedger.record(data: String): ProofLedger =
        append(ProofKind.SUBMISSION, 0, data.byteInputStream())
}
