package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_BYTES
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedOfflineDocumentPropertyTest {
    @Test
    fun partialAndZeroReadsReturnAnOwnedSnapshotAndWipeAllScratchBuffers() {
        val random = Random(0x47_C0DE)
        repeat(48) {
            val original = random.nextBytes(random.nextInt(1, 20_000))
            val source = PartialSource(original, random.nextInt(), null)
            val result = BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
            assertArrayEquals(original, result)
            result.fill(0)
            source.assertClean()
        }
    }

    @Test
    fun actualSizeBoundaryCannotBeBypassedByUnknownOrLyingMetadata() {
        val random = Random(0x47_C0DF)
        assertBoundary(OfflineInputKind.ORIGINAL, OfflineInputKind.ORIGINAL.maxBytes, random)
        assertBoundary(OfflineInputKind.CMS, OFFLINE_CMS_MAX_BYTES, random)
        assertBoundary(OfflineInputKind.CMS, OfflineInputKind.CMS.maxBytes, random, pdf = true)
    }

    private fun assertBoundary(kind: OfflineInputKind, limit: Int, random: Random, pdf: Boolean = false) {
        for (size in limit - 1..limit + 1) {
            val bytes = random.nextBytes(size)
            if (pdf) "%PDF-".toByteArray().copyInto(bytes) else bytes[0] = 0x30
            val source = PartialSource(bytes, random.nextInt(), if (size == limit) null else 1L)
            if (size > limit) {
                assertThrows(OfflineInputTooLargeException::class.java) {
                    BoundedOfflineDocument.read(source, kind) {}
                }
            } else {
                val result = BoundedOfflineDocument.read(source, kind) {}
                assertArrayEquals(bytes, result)
                result.fill(0)
            }
            source.assertClean()
        }
    }

    @Test
    fun seededReadFailureWipesAllPreviouslyExposedBuffers() {
        val random = Random(0x47_C0E0)
        repeat(24) {
            val source = PartialSource(random.nextBytes(20_000), random.nextInt(), null, random.nextInt(2, 5))
            assertThrows(IOException::class.java) {
                BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
            }
            source.assertClean()
        }
    }

    private class PartialSource(
        private val bytes: ByteArray,
        private val seed: Int,
        private val declared: Long?,
        private val failAt: Int? = null,
    ) : OfflineDocumentSource {
        private var closed = 0
        private val buffers = mutableListOf<ByteArray>()

        override fun declaredSize(): Long? = declared

        override fun open() = OfflineOpenedDocument(null, object : InputStream() {
            private val random = Random(seed)
            private var offset = 0
            private var calls = 0

            override fun read(): Int = if (offset == bytes.size) -1 else bytes[offset++].toUByte().toInt()

            override fun read(buffer: ByteArray, start: Int, length: Int): Int {
                if (buffers.none { it === buffer }) buffers.add(buffer)
                if (++calls == failAt) throw IOException("synthetic read failure")
                if (offset == bytes.size) return -1
                if (calls % 7 == 0) return 0
                val count = minOf(length, bytes.size - offset, random.nextInt(1, 4097))
                bytes.copyInto(buffer, start, offset, offset + count)
                offset += count
                return count
            }

            override fun close() { closed++ }
        })

        fun assertClean() {
            assertEquals(1, closed)
            assertTrue(buffers.isNotEmpty())
            assertTrue(buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        }
    }
}
