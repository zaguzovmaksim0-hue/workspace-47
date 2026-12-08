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
        val prefix = if (pdf) "%PDF-".toByteArray() else byteArrayOf(0x30)
        for (size in limit - 1..limit + 1) {
            val fill = (0x21 + (size and 0x3F)).toByte()
            val source = StreamingPartialSource(size, prefix, fill, random.nextInt(), if (size == limit) null else 1L)
            if (size > limit) {
                assertThrows(OfflineInputTooLargeException::class.java) {
                    BoundedOfflineDocument.read(source, kind) {}
                }
            } else {
                val result = BoundedOfflineDocument.read(source, kind) {}
                assertEquals(size, result.size)
                for (i in prefix.indices) assertEquals(prefix[i], result[i])
                assertEquals(fill, result[prefix.size])
                assertEquals(fill, result[size / 2])
                assertEquals(fill, result[size - 1])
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

    private class StreamingPartialSource(
        private val size: Int,
        private val prefix: ByteArray,
        private val fillByte: Byte,
        private val seed: Int,
        private val declared: Long?,
    ) : OfflineDocumentSource {
        private var closed = 0
        private val buffers = mutableListOf<ByteArray>()

        override fun declaredSize(): Long? = declared

        override fun open() = OfflineOpenedDocument(null, object : InputStream() {
            private val random = Random(seed)
            private var offset = 0
            private var calls = 0

            override fun read(): Int {
                if (offset == size) return -1
                val value = if (offset < prefix.size) prefix[offset] else fillByte
                offset++
                return value.toUByte().toInt()
            }

            override fun read(buffer: ByteArray, start: Int, length: Int): Int {
                if (buffers.none { it === buffer }) buffers.add(buffer)
                if (offset == size) return -1
                if (++calls % 7 == 0) return 0
                val count = minOf(length, size - offset, random.nextInt(1, 32_769))
                var written = 0
                while (written < count && offset < prefix.size) {
                    buffer[start + written] = prefix[offset]
                    written++
                    offset++
                }
                if (written < count) {
                    buffer.fill(fillByte, start + written, start + count)
                    offset += count - written
                }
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
