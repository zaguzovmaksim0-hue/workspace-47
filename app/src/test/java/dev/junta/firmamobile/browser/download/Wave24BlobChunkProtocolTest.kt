package dev.junta.firmamobile.browser.download

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Wave24BlobChunkProtocolTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun seededBoundariesHaveExactLengthAndDigest() {
        val chunk = DownloadPageScript.CHUNK_BYTES
        val random = Random(2404)
        val boundaries = listOf(0, 1, 2, 3, chunk - 2, chunk - 1, chunk, chunk + 1, chunk + 2,
            1024 * 1024, 16 * 1024 * 1024, DocumentDownloadPlan.MAX_BYTES.toInt())
        val sizes = boundaries + List(16) { random.nextInt(4 * chunk) }
        for (size in sizes) {
            val bytes = ByteArray(size).also(random::nextBytes)
            val directory = temporary.newFolder()
            BlobChunkStaging(directory, AtomicBoolean()).use { staging ->
                staging.open(size.toLong())
                var offset = 0
                while (offset < size) {
                    val length = BlobChunkProtocol.length(offset.toLong(), size.toLong())
                    assertTrue(length in 1..chunk)
                    staging.append(callback(bytes, offset, length))
                    offset += length
                }
                staging.finish().use { staged ->
                    assertEquals(size.toLong(), staged.bytes)
                    assertEquals(hash(bytes), staged.sha256)
                    assertArrayEquals(bytes, staged.file.readBytes())
                }
            }
            assertEmpty(directory)
        }
    }

    @Test fun malformedAndOutOfOrderCallbacksCannotAdvanceWriter() {
        val chunk = DownloadPageScript.CHUNK_BYTES
        val bytes = ByteArray(chunk + 2).also(Random(12)::nextBytes)
        val directory = temporary.newFolder()
        BlobChunkStaging(directory, AtomicBoolean()).use { staging ->
            staging.open(bytes.size.toLong())
            val first = callback(bytes, 0, chunk)
            val last = callback(bytes, chunk, 2)
            rejects { staging.append(last) }
            rejects { staging.append(first.dropLast(1)) }
            rejects { staging.append(first.replaceFirst("chunk:", "error:")) }
            rejects { staging.append(first.replaceFirst("chunk:0:", "chunk:1:")) }
            staging.append(first)
            rejects { staging.append(first) }
            rejects { staging.finish() }
            rejects { staging.append("chunk:$chunk:2:AB?=") }
            staging.append(last)
            rejects { staging.append(last) }
            staging.finish().use { assertEquals(hash(bytes), it.sha256) }
        }
        assertEmpty(directory)
    }

    @Test fun oversizeAndCancellationBeforeOrAfterOpenLeaveNoFile() {
        val directory = temporary.newFolder()
        BlobChunkStaging(directory, AtomicBoolean()).use {
            rejects { it.open(DocumentDownloadPlan.MAX_BYTES + 1) }
        }
        rejects { BlobChunkProtocol.length(0, DocumentDownloadPlan.MAX_BYTES + 1) }
        assertEmpty(directory)
        val stopped = AtomicBoolean(true)
        BlobChunkStaging(directory, stopped).use { rejects { it.open(1) } }
        assertEmpty(directory)
        stopped.set(false)
        BlobChunkStaging(directory, stopped).use { staging ->
            staging.open(2)
            assertEquals(1, directory.listFiles().orEmpty().size)
            stopped.set(true)
            rejects { staging.append(callback(byteArrayOf(1, 2), 0, 2)) }
            rejects { staging.finish() }
        }
        assertEmpty(directory)
        stopped.set(false)
        BlobChunkStaging(directory, stopped).use { staging ->
            staging.open(1)
            staging.append(callback(byteArrayOf(42), 0, 1))
            stopped.set(true)
            rejects { staging.finish() }
        }
        assertEmpty(directory)
    }

    private fun callback(bytes: ByteArray, offset: Int, length: Int): String =
        "chunk:$offset:$length:" + Base64.getEncoder().encodeToString(bytes.copyOfRange(offset, offset + length))

    private fun rejects(block: () -> Unit) {
        assertTrue("Expected protocol rejection", runCatching(block).isFailure)
    }

    private fun assertEmpty(directory: File) {
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
