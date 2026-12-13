package dev.junta.firmamobile.proofledger

import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofCheckpointMacTest {
    private val key = KeyGenerator.getInstance("HmacSHA256").apply { init(256) }.generateKey().encoded
    private val first = ProofLedger.empty().record("a")
    private val second = first.record("b")

    @Test
    fun recomputingAnEntireLedgerAndSubstitutingItsCheckpointCannotRestoreIt() {
        val real = ProofCheckpointMac.sign(second, key)
        val replacement = first.record("c")
        val forged = ProofCheckpointMac(replacement.checkpoint, real.tagBytes())
        val bytes = replacement.toUtf8()
        // An unsigned checkpoint supplied by the same untrusted source gives no such protection.
        assertTrue(ProofLedger.verify(bytes, replacement.checkpoint) is ProofCheck.Match)
        assertEquals(ProofCheck.Invalid, ProofLedger.verifyAuthenticated(bytes, forged, key))
        assertEquals(ProofCheck.HeadMismatch, ProofLedger.verifyAuthenticated(bytes, real, key))
        assertEquals(ProofCheck.Invalid, ProofLedger.verifyAuthenticated(bytes, null, key))
    }

    @Test
    fun exactTrustedMacRestoresTheLedgerButNotATruncationOrUnanchoredExtension() {
        val real = ProofCheckpointMac.sign(second, key)
        val result = ProofLedger.verifyAuthenticated(second.toUtf8(), real, key) as ProofCheck.Match
        assertEquals(second.checkpoint, result.ledger.checkpoint)
        assertEquals(ProofCheck.Shorter, ProofLedger.verifyAuthenticated(first.toUtf8(), real, key))
        assertEquals(ProofCheck.ExtraEntries, ProofLedger.verifyAuthenticated(second.record("c").toUtf8(), real, key))
        val malformed = second.toUtf8().let { it.copyOf(it.size - 1) }
        assertEquals(ProofCheck.Invalid, ProofLedger.verifyAuthenticated(malformed, real, key))
        val empty = ProofCheckpointMac.sign(ProofLedger.empty(), key)
        assertTrue(ProofLedger.verifyAuthenticated(byteArrayOf(), empty, key) is ProofCheck.Match)
    }

    @Test
    fun wireFormatSeparatesPurposeAndVersionAndNeverAliasesMutableInputs() {
        val head = second.checkpoint
        val reference = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(key, "HmacSHA256"))
            update("dev.junta.firmamobile.proofledger/v1/checkpoint".toByteArray(Charsets.US_ASCII))
            update(0.toByte())
            update('2'.code.toByte())
            update(0.toByte())
        }.doFinal(head.headHash.toByteArray(Charsets.US_ASCII))
        val inputKey = key.copyOf()
        val signed = ProofCheckpointMac.sign(second, inputKey)
        assertTrue(key.contentEquals(inputKey))
        inputKey.fill(0)
        assertArrayEquals(reference, signed.tagBytes())
        val tag = signed.tagBytes()
        val detached = ProofCheckpointMac(head, tag)
        tag.fill(0)
        detached.tagBytes().fill(0)
        assertTrue(detached.verifies(key))
        assertEquals("ProofCheckpointMac(count=2)", detached.toString())
    }

    @Test
    fun wrongOrShortKeysAndMalformedTagsNeverFallBackToPlainVerification() {
        val signed = ProofCheckpointMac.sign(first, key)
        val wrongKey = key.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val bytes = first.toUtf8()
        assertEquals(ProofCheck.Invalid, ProofLedger.verifyAuthenticated(bytes, signed, wrongKey))
        for (size in listOf(0, 1, 31)) {
            val short = key.copyOf(size)
            assertThrows(IllegalArgumentException::class.java) { ProofCheckpointMac.sign(first, short) }
            assertEquals(ProofCheck.Invalid, ProofLedger.verifyAuthenticated(bytes, signed, short))
        }
        for (size in listOf(0, 1, 31, 33, 64)) {
            val malformed = signed.tagBytes().copyOf(size)
            assertThrows(IllegalArgumentException::class.java) { ProofCheckpointMac(first.checkpoint, malformed) }
        }
    }

    @Test
    fun seededHistoriesRejectModifiedCountHeadAndEachBitOfTheFullTag() {
        val random = Random(0x27_2026)
        var ledger = ProofLedger.empty()
        repeat(256) { bit ->
            ledger = ledger.record(random.nextInt().toString())
            val signed = ProofCheckpointMac.sign(ledger, key)
            val head = ledger.checkpoint
            val otherCount = head.copy(count = head.count + random.nextInt(1, 1_000))
            val otherHash = head.copy(headHash = random.nextBytes(32).toHexString())
            val tag = signed.tagBytes()
            assertTrue(signed.verifies(key))
            assertFalse(ProofCheckpointMac(otherCount, tag).verifies(key))
            assertFalse(ProofCheckpointMac(otherHash, tag).verifies(key))
            tag[bit / 8] = (tag[bit / 8].toInt() xor (1 shl (bit % 8))).toByte()
            assertFalse(ProofCheckpointMac(head, tag).verifies(key))
        }
    }

    private fun ProofLedger.record(value: String): ProofLedger =
        append(ProofKind.RECEIPT, 0, value.byteInputStream())
}
