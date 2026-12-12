package dev.junta.firmamobile.vaultindex

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class VaultSnapshotTest {
    private val key = newVaultKey()
    private val empty = VaultIndex.empty(key)
    private val metadata = "privateSentinelResolución123"
    private val added = empty.add(key, metadata)

    @Test
    fun onlyOpaqueReferencesAndTagsPersistAndBuffersAreNotAliased() {
        val encoded = added.index.encode(key)
        val bytes = encoded.copyOf()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("privateSentinel", ignoreCase = true))
        val restored = VaultIndex.restore(key, empty.vaultId, bytes)
        bytes.fill(0)
        assertEquals(listOf(added.id), restored.fragmentCandidates(key, "resolucion"))
        assertArrayEquals(encoded, restored.encode(key))
        assertEquals(4, added.id.version())
        assertEquals(2, added.id.variant())
        assertEquals(1, restored.size)
        assertEquals(0, VaultIndex.restore(key, empty.vaultId, empty.encode(key)).size)
        assertFalse(added.index.toString().contains(metadata))
        assertFalse(added.toString().contains(metadata))
    }

    @Test
    fun failuresNeverMutateTheOriginalOrMixVaultIdentities() {
        val other = newVaultKey()
        val source = added.index
        val bytes = source.encode(key)
        reject { source.add(other, "doc") }
        reject { source.findWords(other, metadata) }
        reject { source.fragmentCandidates(other, metadata) }
        reject { source.encode(other) }
        reject { VaultIndex.restore(other, source.vaultId, bytes) }
        reject { VaultIndex.restore(key, VaultIndex.empty(key).vaultId, bytes) }
        reject { source.replace(other, added.id, "test") }
        reject { source.remove(other, added.id) }
        assertArrayEquals(bytes, source.encode(key))
    }

    @Test
    fun everySingleByteMutationAndTruncationAreRejected() {
        val index = empty.add(key, "IVA").index
        val bytes = index.encode(key)
        for (position in bytes.indices) {
            val altered = bytes.copyOf()
            altered[position] = (altered[position].toInt() xor 1).toByte()
            reject { VaultIndex.restore(key, index.vaultId, altered) }
            reject { VaultIndex.restore(key, index.vaultId, bytes.copyOf(position)) }
        }
        reject { VaultIndex.restore(key, index.vaultId, bytes + bytes) }
        reject { VaultIndex.restore(key, index.vaultId, ByteArray(2 * 1024 * 1024)) }
    }

    @Test
    fun authenticatedButInvalidCountsAndExtraBytesAreNotAccepted() {
        val tags = VaultTags(key, empty.vaultId)
        val bytes = empty.add(key, "AEAT").index.encode(key)
        val body = bytes.copyOf(bytes.size - VaultTag.SIZE)
        fun rejectBody(data: ByteArray) = reject { VaultIndex.restore(key, empty.vaultId, data + tags.seal(data)) }
        val countOffset = Int.SIZE_BYTES + ID_SIZE
        for (count in listOf(-1, 0, Int.MAX_VALUE)) {
            rejectBody(ByteBuffer.wrap(body.copyOf()).putInt(countOffset, count).array())
            rejectBody(ByteBuffer.wrap(body.copyOf()).putInt(2 * countOffset, count).array())
        }
        rejectBody(body + byteArrayOf(0))
        rejectBody(body.copyOf(body.size - 1))
        rejectBody(ByteBuffer.wrap(body.copyOf()).putInt(0, 2).array())
    }

    @Test
    fun addingUpdatingAndRemovingAreIndependentSnapshots() {
        val second = added.index.add(key, "Tasa")
        val before = second.index.encode(key)
        val changed = second.index.replace(key, added.id, "Tasa local")
        val after = changed.remove(key, second.id)
        assertEquals(listOf(added.id, second.id), changed.findWords(key, "Tasa"))
        assertEquals(listOf(added.id), after.findWords(key, "Tasa"))
        assertTrue(after.findWords(key, metadata).isEmpty())
        assertEquals(listOf(added.id), second.index.findWords(key, metadata))
        assertArrayEquals(before, second.index.encode(key))
        assertArrayEquals(empty.encode(key), after.remove(key, added.id).encode(key))
        reject { after.remove(key, second.id) }
        reject { after.replace(key, UUID.randomUUID(), "unlinked") }
    }

    @Test
    fun boundedSearchNeverReturnsAnAccidentalMatchAll() {
        val word = "a".repeat(VaultTerms.QUERY_LIMIT)
        val index = empty.add(key, word).index
        assertEquals(1, index.findWords(key, word).size)
        reject { index.findWords(key, word + "a") }
        reject { index.fragmentCandidates(key, word + "a") }
        reject { index.add(key, "e".repeat(VaultTerms.METADATA_LIMIT + 1)) }
        reject { index.add(key, "......") }
        reject { index.findWords(key, "p\uD800") }
        reject { index.add(key, "p\uDC00") }
        val full = empty.add(key, "q".repeat(VaultTerms.METADATA_LIMIT))
        assertEquals(listOf(full.id), full.index.fragmentCandidates(key, "qqq"))
    }

    @Test
    fun bothRowAndPostingLimitsAreAtomic() {
        var short = empty
        repeat(VaultIndex.MAX_DOCUMENTS) { short = short.add(key, "x").index }
        reject { short.add(key, "z") }
        assertEquals(VaultIndex.MAX_DOCUMENTS, short.findWords(key, "x").size)
        // 64 distinct whole short terms, no trigrams: exactly 64 postings per document.
        val words = (0 until 64).joinToString(" ")
        var dense = empty
        val first = dense.add(key, words)
        dense = first.index
        repeat(VaultIndex.MAX_POSTINGS / 64 - 1) { dense = dense.add(key, words).index }
        reject { dense.replace(key, first.id, "$words 64") }
        assertEquals(dense.size, VaultIndex.restore(key, dense.vaultId, dense.encode(key)).size)
    }

    @Test
    fun concurrentLookupsOnTheSameIndexNeverShareMacState() {
        val index = added.index.add(key, "otro").index
        val pool = Executors.newFixedThreadPool(4)
        try {
            val operations = List(64) {
                Callable { index.fragmentCandidates(key, "resolucion") to index.encode(key) }
            }
            val encoded = index.encode(key)
            for (future in pool.invokeAll(operations)) {
                val (found, snapshot) = future.get()
                assertEquals(listOf(added.id), found)
                assertArrayEquals(encoded, snapshot)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun reject(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }
}
