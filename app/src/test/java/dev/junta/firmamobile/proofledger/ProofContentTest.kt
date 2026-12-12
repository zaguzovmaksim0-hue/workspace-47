package dev.junta.firmamobile.proofledger

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofContentTest {
    private val empty = ProofLedger.empty()

    @Test
    fun partialAndZeroLengthReadsHaveSameDigestAsContiguousBytes() {
        val random = Random(0x58_27)
        repeat(512) {
            val bytes = random.nextBytes(random.nextInt(1, 16_385))
            val stream = object : ByteArrayInputStream(bytes) {
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    if (random.nextBoolean()) 0 else super.read(b, off, minOf(len, random.nextInt(1, 129)))
            }
            val record = empty.append(ProofKind.RECEIPT, ProofEntry.LAST_MILLIS, stream).entries.single()
            val reference = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            assertEquals(reference, record.fileHash)
            assertEquals(bytes.size, record.byteCount)
            assertTrue(record.matchesFile(bytes.inputStream()))
        }
    }

    @Test
    fun fileSizeLimitIsInclusiveAndOverrunReadsOnlyOneByte() {
        val limit = ProofContent.MAX_FILE_BYTES
        val exact = CountingStream(limit)
        val over = CountingStream(limit + 256)
        assertEquals(limit, empty.append(ProofKind.RECEIPT, 0, exact).entries.single().byteCount)
        assertThrows(IOException::class.java) { empty.append(ProofKind.RECEIPT, 0, over) }
        assertEquals(limit + 1, over.consumed)
        assertEquals(1, exact.closed)
        assertEquals(1, over.closed)
        assertTrue(over.scratch!!.all { it == 0.toByte() })
        assertTrue(exact.scratch!!.all { it == 0.toByte() })
    }

    @Test
    fun invalidReadsEmptyInputAndIoFailureNeverBecomeEvidence() {
        val entry = empty.append(ProofKind.RECEIPT, 0, "test".byteInputStream()).entries.single()
        val streams = listOf(
            CountingStream(0),
            object : CountingStream(1) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = len + 1
            },
            object : CountingStream(1) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = -2
            },
            object : CountingStream(1) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = 0
                override fun read(): Int = 256
            },
            object : CountingStream(1) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException()
            },
            object : CountingStream(1) {
                override fun close() {
                    super.close()
                    throw IOException()
                }
            },
        )
        for (stream in streams) {
            assertThrows(IOException::class.java) { empty.append(ProofKind.SUBMISSION, 0, stream) }
            assertEquals(1, stream.closed)
        }
        assertThrows(IOException::class.java) { entry.matchesFile(CountingStream(0)) }
        assertEquals(ProofCheckpoint.EMPTY, empty.checkpoint)
    }

    @Test
    fun invalidTimeStillClosesInputWithoutReading() {
        for (time in listOf(-1, ProofEntry.LAST_MILLIS + 1, Long.MAX_VALUE)) {
            val file = CountingStream(1)
            assertThrows(IllegalArgumentException::class.java) { empty.append(ProofKind.RECEIPT, time, file) }
            assertEquals(1, file.closed)
            assertEquals(0, file.consumed)
        }
    }

    private open class CountingStream(private val size: Int) : InputStream() {
        var consumed = 0
        var closed = 0
        var scratch: ByteArray? = null

        override fun read(): Int = error("Unexpected one-byte read")

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (consumed == size) return -1
            val n = minOf(size - consumed, len)
            b.fill(7, off, off + n)
            scratch = b
            consumed += n
            return n
        }

        override fun close() {
            closed++
        }
    }
}
