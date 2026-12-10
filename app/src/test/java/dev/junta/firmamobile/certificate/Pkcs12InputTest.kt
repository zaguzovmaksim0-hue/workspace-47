package dev.junta.firmamobile.certificate

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Pkcs12InputTest {
    @Test
    fun readsEmptyStreamToEmptyArray() {
        val result = readBounded(ByteArrayInputStream(ByteArray(0)))

        assertNotNull(result)
        assertEquals(0, result?.size)
    }

    @Test
    fun readsPayloadsAcrossBufferGrowthBoundaries() {
        val sizes = listOf(
            1,
            DEFAULT_BUFFER_SIZE - 1,
            DEFAULT_BUFFER_SIZE,
            DEFAULT_BUFFER_SIZE + 1,
            DEFAULT_BUFFER_SIZE * 3 + 17,
        )
        for (size in sizes) {
            val expected = ByteArray(size) { index -> ((index * PATTERN_MUL + PATTERN_ADD) and BYTE_MASK).toByte() }
            val actual = readBounded(ByteArrayInputStream(expected))
            assertArrayEquals("Mismatch for size $size", expected, actual)
        }
    }

    @Test
    fun acceptsExactMaxInputBytesBoundary() {
        val stream = SyntheticPatternStream(Pkcs12Loader.MAX_INPUT_BYTES)

        val result = readBounded(stream)

        assertNotNull(result)
        val bytes = checkNotNull(result)
        assertEquals(Pkcs12Loader.MAX_INPUT_BYTES, bytes.size)
        assertEquals(patternByte(0), bytes[0])
        assertEquals(patternByte(DEFAULT_BUFFER_SIZE), bytes[DEFAULT_BUFFER_SIZE])
        assertEquals(patternByte(Pkcs12Loader.MAX_INPUT_BYTES / 2), bytes[Pkcs12Loader.MAX_INPUT_BYTES / 2])
        assertEquals(patternByte(Pkcs12Loader.MAX_INPUT_BYTES - 1), bytes[Pkcs12Loader.MAX_INPUT_BYTES - 1])
    }

    @Test
    fun rejectsOversizeStreamAndStopsReadingImmediately() {
        val stream = SyntheticPatternStream(Pkcs12Loader.MAX_INPUT_BYTES + EXTRA_OVERSIZE_BYTES)

        val result = readBounded(stream)

        assertNull(result)
        assertTrue(
            "Reader must stop once MAX_INPUT_BYTES is exceeded, produced=${stream.bytesProduced}",
            stream.bytesProduced <= Pkcs12Loader.MAX_INPUT_BYTES + DEFAULT_BUFFER_SIZE,
        )
    }

    @Test
    fun handlesZeroLengthBulkReadsIncludingUnsignedHighBitByteAndEof() {
        val payload = byteArrayOf(0x00, 0x01, 0x7F, 0x80.toByte(), 0xFF.toByte(), 0x42)
        val stream = ZeroBulkReadStream(payload)

        val result = readBounded(stream)

        assertArrayEquals(payload, result)
        assertTrue(stream.singleByteReads >= payload.size)

        val emptyZeroStream = ZeroBulkReadStream(ByteArray(0))
        val emptyResult = readBounded(emptyZeroStream)
        assertArrayEquals(ByteArray(0), emptyResult)
        assertEquals(1, emptyZeroStream.singleByteReads)
    }

    @Test
    fun zeroesInternalReadBufferOnSuccessOversizeAndIoException() {
        val successStream = BufferCapturingStream(totalBytes = 128, failAfter = null)
        val successBytes = readBounded(successStream)
        assertNotNull(successBytes)
        assertEquals(128, successBytes?.size)
        assertBufferZeroed("Buffer not zeroed after success", successStream.capturedBuffer)

        val oversizeStream = BufferCapturingStream(
            totalBytes = Pkcs12Loader.MAX_INPUT_BYTES + DEFAULT_BUFFER_SIZE,
            failAfter = null,
        )
        assertNull(readBounded(oversizeStream))
        assertBufferZeroed("Buffer not zeroed after oversize", oversizeStream.capturedBuffer)

        val failingStream = BufferCapturingStream(totalBytes = 4096, failAfter = 64)
        val failure = runCatching { readBounded(failingStream) }.exceptionOrNull()
        assertTrue("Expected IOException", failure is IOException)
        assertBufferZeroed("Buffer not zeroed after IOException", failingStream.capturedBuffer)
    }

    private fun assertBufferZeroed(message: String, buffer: ByteArray?) {
        assertTrue(message, checkNotNull(buffer).all { it == 0.toByte() })
    }

    @Test
    fun seededPropertyRandomChunkingAndZeroBulkReadsAlwaysPreservePayload() {
        val random = Random(SEED)

        repeat(PROPERTY_TRIALS) {
            val length = random.nextInt(0, MAX_PROPERTY_LENGTH)
            val expected = random.nextBytes(length)
            val stream = AdversarialChunkedStream(expected, random)

            val actual = readBounded(stream)

            assertArrayEquals("Payload mismatch for length $length", expected, actual)
            val captured = stream.capturedBuffer
            if (captured != null) {
                assertTrue("Internal buffer leaked non-zero bytes", captured.all { it == 0.toByte() })
            }
        }
    }

    private class SyntheticPatternStream(private val totalBytes: Int) : InputStream() {
        var bytesProduced: Int = 0
            private set

        override fun read(): Int {
            if (bytesProduced >= totalBytes) return -1
            return patternByte(bytesProduced++).toInt() and BYTE_MASK
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (bytesProduced >= totalBytes) return -1
            val count = minOf(len, totalBytes - bytesProduced)
            for (i in 0 until count) {
                b[off + i] = patternByte(bytesProduced + i)
            }
            bytesProduced += count
            return count
        }
    }

    private class ZeroBulkReadStream(private val data: ByteArray) : InputStream() {
        private var pos = 0
        private var mustCallSingle = false
        var singleByteReads = 0
            private set

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check(!mustCallSingle) { "Bulk read spun without calling single-byte read()" }
            mustCallSingle = true
            return 0
        }

        override fun read(): Int {
            mustCallSingle = false
            singleByteReads++
            return if (pos < data.size) data[pos++].toInt() and BYTE_MASK else -1
        }
    }

    private class BufferCapturingStream(
        private val totalBytes: Int,
        private val failAfter: Int?,
    ) : InputStream() {
        private var produced = 0
        var capturedBuffer: ByteArray? = null
            private set

        override fun read(): Int {
            if (failAfter != null && produced >= failAfter) throw IOException("Simulated failure")
            if (produced >= totalBytes) return -1
            produced++
            return NON_ZERO_FILL.toInt() and BYTE_MASK
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            capturedBuffer = b
            if (failAfter != null && produced >= failAfter) throw IOException("Simulated failure")
            if (produced >= totalBytes) return -1
            val remaining = totalBytes - produced
            val limit = if (failAfter != null) minOf(remaining, maxOf(1, failAfter - produced)) else remaining
            val count = minOf(len, limit)
            for (i in 0 until count) {
                b[off + i] = NON_ZERO_FILL
            }
            produced += count
            return count
        }
    }

    private class AdversarialChunkedStream(
        private val data: ByteArray,
        private val random: Random,
    ) : InputStream() {
        private var pos = 0
        private var awaitingSingleByte = false
        var capturedBuffer: ByteArray? = null
            private set

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            capturedBuffer = b
            check(!awaitingSingleByte) { "Bulk reader spun after returning 0" }
            if (random.nextInt(ZERO_BULK_DIVISOR) == 0) {
                awaitingSingleByte = true
                return 0
            }
            if (pos >= data.size) return -1
            val chunk = minOf(len, data.size - pos, random.nextInt(1, MAX_CHUNK_SIZE))
            data.copyInto(b, destinationOffset = off, startIndex = pos, endIndex = pos + chunk)
            pos += chunk
            return chunk
        }

        override fun read(): Int {
            awaitingSingleByte = false
            return if (pos < data.size) data[pos++].toInt() and BYTE_MASK else -1
        }
    }

    private companion object {
        const val SEED = 13026
        const val PROPERTY_TRIALS = 64
        const val MAX_PROPERTY_LENGTH = 32_768
        const val MAX_CHUNK_SIZE = 4_096
        const val ZERO_BULK_DIVISOR = 4
        const val EXTRA_OVERSIZE_BYTES = 1_000_000
        const val PATTERN_MUL = 31
        const val PATTERN_ADD = 7
        const val BYTE_MASK = 0xFF
        const val NON_ZERO_FILL: Byte = 0x5A

        fun patternByte(index: Int): Byte = ((index * PATTERN_MUL + PATTERN_ADD) and BYTE_MASK).toByte()
    }
}
