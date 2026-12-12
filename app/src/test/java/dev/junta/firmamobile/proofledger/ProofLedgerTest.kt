package dev.junta.firmamobile.proofledger

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofLedgerTest {
    @Test
    fun utf8WireMatchesIndependentVectorsEvenWhenLocalClockMovesBackwards() {
        // Python hashlib + json.dumps(sort_keys=True, separators=(',', ':'), ensure_ascii=False).
        val empty = ProofLedger.empty()
        val first = empty.append(ProofKind.SUBMISSION, TIME, "abc".byteInputStream())
        val second = first.append(ProofKind.RECEIPT, TIME - 1, byteArrayOf(0, -1, 1, 4).inputStream())
        val expected = """{"entry":{"action":"presentación","bytes":3,"fileHash":"$ABC","prevHash":"$ROOT",""" +
            """"sequence":1,"timeMs":1767225600000,"v":1},"hash":"$FIRST"}""" + "\n" +
            """{"entry":{"action":"justificante","bytes":4,"fileHash":"$OTHER","prevHash":"$FIRST",""" +
            """"sequence":2,"timeMs":1767225599999,"v":1},"hash":"$SECOND"}""" + "\n"
        assertEquals(ProofCheckpoint(0, ROOT), empty.checkpoint)
        assertEquals(ProofCheckpoint(1, FIRST), first.checkpoint)
        assertEquals(ProofCheckpoint(2, SECOND), second.checkpoint)
        assertArrayEquals(expected.toByteArray(), second.toUtf8())
        assertEquals(ProofKind.RECEIPT, second.entries.last().kind)
        assertEquals(TIME - 1, second.entries.last().observedAtMillis)
        assertEquals(FIRST, second.entries.last().prevHash)
        assertEquals(ABC, second.entries.first().fileHash)
        assertEquals(4, second.entries.last().byteCount)
    }

    @Test
    fun snapshotsDoNotAliasFileBuffersOrExposedListsAndDoNotLogCommitments() {
        val content = "abc".toByteArray()
        val ledger = ProofLedger.empty().append(ProofKind.SUBMISSION, TIME, content.inputStream())
        val entry = ledger.entries.single()
        val encoded = ledger.toUtf8()
        encoded.fill(0)
        content.fill(0)
        assertThrows(UnsupportedOperationException::class.java) {
            (ledger.entries as MutableList).clear()
        }
        assertNotEquals(ledger.checkpoint, ProofLedger.empty().checkpoint)
        assertTrue(entry.matchesFile("abc".byteInputStream()))
        assertFalse(entry.matchesFile("abd".byteInputStream()))
        assertFalse(entry.matchesFile("abcd".byteInputStream()))
        assertTrue(ledger.toUtf8().decodeToString().contains(FIRST))
        for (value in listOf(ledger, ledger.checkpoint, entry)) {
            assertFalse(value.toString().contains(ABC))
            assertFalse(value.toString().contains(FIRST))
        }
    }

    private companion object {
        const val TIME = 1_767_225_600_000L
        const val ROOT = "2e6d0d0edadebcf85d6344279a4c7fadf2138c40959bb3cf248a898f7235c64c"
        const val ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        const val OTHER = "a15b85eff136a1323923a364c35d072edf416b0ab7b43ae527dbd191617cff2a"
        const val FIRST = "b6f12fdb953dfa20413864656a86ad71e46711f7ae2e441ef521a374a2235864"
        const val SECOND = "a10bbb8529edf61ded65e337bee7ec4bdb27eced20cbb7cabd68009a7a3759cb"
    }
}
