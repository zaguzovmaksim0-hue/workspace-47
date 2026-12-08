package dev.junta.firmamobile.ui.offlineverification

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Random
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedOfflineDocumentFailureTest {
    @Test
    fun declaredOversizeIsRejectedBeforeOpeningForBothKinds() {
        for (kind in OfflineInputKind.entries) {
            for (size in listOf(kind.maxBytes.toLong() + 1, Long.MAX_VALUE)) {
                val source = SyntheticOfflineDocument(byteArrayOf(), size)
                assertThrows(OfflineInputTooLargeException::class.java) {
                    BoundedOfflineDocument.read(source, kind) {}
                }
                assertEquals(0, source.opens)
            }
        }
    }

    @Test
    fun descriptorOversizeClosesBeforeReading() {
        for (kind in OfflineInputKind.entries) {
            val source = SyntheticOfflineDocument(byteArrayOf(), null, kind.maxBytes.toLong() + 1)
            assertThrows(OfflineInputTooLargeException::class.java) {
                BoundedOfflineDocument.read(source, kind) {}
            }
            assertEquals(1, source.closes)
            assertTrue(source.buffers.isEmpty())
        }
    }

    @Test
    fun unknownNegativeAndLyingDeclaredSizesCannotBypassActualLimit() {
        for (kind in OfflineInputKind.entries) {
            for (size in listOf(null, -1L, 0L)) {
                val source = StreamingOfflineDocument(length = kind.maxBytes + 19, fillByte = 23, size = size)
                assertThrows(OfflineInputTooLargeException::class.java) {
                    BoundedOfflineDocument.read(source, kind) {}
                }
                assertEquals(1, source.closes)
                assertTrue(source.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
            }
        }
    }

    @Test
    fun signatureInputUsesFormatSpecificLimitsAndEmptyOriginalRemainsPresent() {
        val pdfLimit = OfflineInputKind.CMS.maxBytes
        val pdfPrefix = "%PDF-".toByteArray()
        assertExactLimitRead(pdfLimit, pdfPrefix, 19)
        // The entire header may end at byte 1024, but not one byte later.
        assertExactLimitRead(pdfLimit, ByteArray(1019) + pdfPrefix, 19)
        val cmsLimit = dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_BYTES
        assertExactLimitRead(cmsLimit, byteArrayOf(), 7)
        assertOversizeRejected(cmsLimit + 1, byteArrayOf())
        assertOversizeRejected(pdfLimit + 1, pdfPrefix)
        val xmlLimit = dev.junta.firmamobile.signing.XsigVerifier.MAX_XSIG_BYTES
        val random = Random(260608L)
        repeat(8) {
            val prefix = ByteArray(random.nextInt(64)) { 32 } + "<root>".toByteArray()
            assertExactLimitRead(xmlLimit, prefix, 19)
            assertOversizeRejected(xmlLimit + 1, prefix)
        }
        val xmlWithPdfMarker = "<root>%PDF-".toByteArray()
        assertExactLimitRead(xmlLimit, xmlWithPdfMarker, 19)
        assertOversizeRejected(xmlLimit + 1, xmlWithPdfMarker)
        val empty = BoundedOfflineDocument.read(SyntheticOfflineDocument(byteArrayOf()), OfflineInputKind.ORIGINAL) {}
        assertArrayEquals(byteArrayOf(), empty)
    }

    @Test
    fun chunkedReadsReconstructExactBytesAndZeroAllBuffersAcrossSplitBoundaries() {
        val rng = Random(47_668L)
        val edgeSizes = listOf(0, 1, 4, 5, 6, 8_191, 8_192, 8_193, 73_727, 73_728, 73_729, 140_000)
        val seededSizes = List(20) { rng.nextInt(180_000) }
        for (length in edgeSizes + seededSizes) {
            val expected = ByteArray(length).also(rng::nextBytes)
            val buffers = mutableListOf<ByteArray>()
            val source = object : OfflineDocumentSource {
                override fun declaredSize(): Long? = null
                override fun open() = OfflineOpenedDocument(null, object : InputStream() {
                    private var pos = 0
                    override fun read(): Int = if (pos < expected.size) expected[pos++].toInt() and 0xFF else -1
                    override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
                        if (buffers.none { it === buffer }) buffers.add(buffer)
                        if (pos >= expected.size) return -1
                        if (rng.nextInt(10) == 0) return 0
                        val chunk = minOf(count, expected.size - pos, 1 + rng.nextInt(maxOf(1, minOf(count, 4096))))
                        expected.copyInto(buffer, offset, pos, pos + chunk)
                        pos += chunk
                        return chunk
                    }
                })
            }
            val actual = BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
            assertArrayEquals("Mismatch for length=$length", expected, actual)
            assertTrue("Scratch buffer leaked bytes for length=$length", buffers.all { b -> b.all { it == 0.toByte() } })
            actual.fill(0)
        }
    }

    private fun assertExactLimitRead(length: Int, prefix: ByteArray, fillByte: Byte) {
        val source = StreamingOfflineDocument(length = length, prefix = prefix, fillByte = fillByte, size = null)
        val read = BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
        assertEquals(length, read.size)
        for (i in prefix.indices) assertEquals(prefix[i], read[i])
        if (length > prefix.size) assertEquals(fillByte, read[length - 1])
        read.fill(0)
        assertEquals(1, source.closes)
        assertTrue(source.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
    }

    private fun assertOversizeRejected(length: Int, prefix: ByteArray) {
        val source = StreamingOfflineDocument(length = length, prefix = prefix, fillByte = 19, size = null)
        assertThrows(OfflineInputTooLargeException::class.java) {
            BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
        }
        assertEquals(1, source.closes)
        assertTrue(source.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
    }

    @Test
    fun readFailureAndCancellationCloseStreamAndClearPreviouslyReadBytes() {
        for (failure in listOf(IOException("synthetic private canary"), CancellationException("cancelled"))) {
            var reads = 0
            val source = SyntheticOfflineDocument(byteArrayOf(31, 32, 33), beforeRead = {
                if (++reads == 2) throw failure
            })
            assertThrows(failure.javaClass) {
                BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
            }
            assertEquals(1, source.closes)
            assertTrue(source.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        }
    }

    @Test
    fun closeFailureDoesNotLeakAnUnreturnedSnapshot() {
        var scratch: ByteArray? = null
        val source = object : OfflineDocumentSource {
            override fun declaredSize(): Long? = null
            override fun open() = OfflineOpenedDocument(null, object : ByteArrayInputStream(byteArrayOf(42)) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    scratch = buffer
                    return super.read(buffer, offset, length)
                }
                override fun close() { throw IOException("synthetic close canary") }
            })
        }
        assertThrows(IOException::class.java) { BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {} }
        assertTrue(scratch!!.all { it == 0.toByte() })
    }

    @Test
    fun zeroProgressProviderIsHandledWithoutSpinning() {
        var next = 11
        var closed = false
        val source = object : OfflineDocumentSource {
            override fun declaredSize(): Long? = null
            override fun open() = OfflineOpenedDocument(null, object : InputStream() {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
                override fun read(): Int = if (next < 13) next++ else -1
                override fun close() { closed = true }
            })
        }
        val result = BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
        assertArrayEquals(byteArrayOf(11, 12), result)
        assertTrue(closed)
        result.fill(0)
    }

    @Test
    fun cancellationBeforeOpeningDoesNotTouchStream() {
        val source = SyntheticOfflineDocument(byteArrayOf(1))
        assertThrows(CancellationException::class.java) {
            BoundedOfflineDocument.read(source, OfflineInputKind.CMS) { throw CancellationException() }
        }
        assertEquals(0, source.opens)
    }
}

private class StreamingOfflineDocument(
    private val length: Int,
    private val prefix: ByteArray = byteArrayOf(),
    private val fillByte: Byte = 0,
    private val size: Long? = length.toLong(),
) : OfflineDocumentSource {
    var closes = 0
    val buffers = mutableListOf<ByteArray>()

    override fun declaredSize(): Long? = size

    override fun open(): OfflineOpenedDocument = OfflineOpenedDocument(
        null,
        object : InputStream() {
            private var pos = 0

            override fun read(): Int {
                if (pos >= length) return -1
                val value = if (pos < prefix.size) prefix[pos] else fillByte
                pos++
                return value.toInt() and 0xFF
            }

            override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
                if (buffers.none { it === buffer }) buffers.add(buffer)
                if (pos >= length) return -1
                val toRead = minOf(count, length - pos)
                var written = 0
                while (written < toRead && pos < prefix.size) {
                    buffer[offset + written] = prefix[pos]
                    written++
                    pos++
                }
                if (written < toRead) {
                    buffer.fill(fillByte, offset + written, offset + toRead)
                    pos += toRead - written
                }
                return toRead
            }

            override fun close() {
                closes++
            }
        },
    )
}
