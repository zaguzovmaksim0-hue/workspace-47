package dev.junta.firmamobile.expediente

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExpedienteFailureTest {
    @get:Rule val cache = TemporaryFolder()
    private val archive get() = ExpedienteArchive(cache.root)

    private fun source(size: Long? = null, open: () -> InputStream) =
        ExpedienteDocument(ExpedienteDocument.Kind.DOCUMENT, "original.pdf", size, open = open)

    private fun <T : Throwable> reject(
        type: Class<T>,
        documents: List<ExpedienteDocument>,
        cancelled: () -> Boolean = { false },
    ): T {
        val failure = assertThrows(type) {
            archive.withVerifiedArchive<Unit>(documents, cancelled) { _, _ -> error("Incomplete ZIP exposed") }
        }
        assertTrue(cache.root.listFiles()!!.isEmpty())
        return failure
    }

    @Test fun inadmissibleSelectionsOpenNothing() {
        fun unopened(size: Long?) = source(size) { error("Opened before validation") }
        val maximum = ExpedienteArchive.MAX_FILE_BYTES
        listOf(
            emptyList(),
            List(ExpedienteArchive.MAX_FILES + 1) { unopened(null) },
            listOf(unopened(0)),
            listOf(unopened(-1)),
            listOf(unopened(maximum + 1)),
            listOf(unopened(Long.MAX_VALUE), unopened(Long.MAX_VALUE)),
            listOf(unopened(maximum), unopened(maximum), unopened(1)),
            listOf(unopened(maximum), unopened(maximum), unopened(null)),
        ).forEach { reject(IllegalArgumentException::class.java, it) }
    }

    @Test fun shortOrSurplusKnownLengthAndEmptyUnknownLengthFailClosed() {
        for ((declared, actual) in listOf(17L to 16L, 17L to 50L, null to 0L)) {
            val input = Generated(actual)
            reject(IOException::class.java, listOf(source(declared) { input }))
            assertEquals(minOf(actual, (declared ?: 0L) + 1), input.readBytes)
            assertTrue(input.closed)
        }
    }

    @Test fun malformedAndStalledReadsDoNotSpin() {
        for (result in listOf(-2, 0, Int.MAX_VALUE)) {
            var attempts = 0
            val bad = source {
                object : InputStream() {
                    override fun read(): Int = error("Not a buffered read")
                    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                        check(++attempts == 1)
                        return result
                    }
                }
            }
            reject(IOException::class.java, listOf(bad))
            assertEquals(1, attempts)
        }
        val slow = Generated(1_000_000, maxChunk = 1)
        reject(IOException::class.java, listOf(source { slow }))
        assertTrue(slow.readBytes in 1 until 1_000_000L)
        assertTrue(slow.closed)
    }

    @Test fun failedOpenReadOrCloseNeverExposesEarlierDocumentsOrProviderIdentifiers() {
        for (step in listOf("open", "read", "close")) {
            val previous = Generated(13_333)
            var closed = false
            val failed = source {
                if (step == "open") throw SecurityException("private-source-id")
                object : ByteArrayInputStream(ByteArray(18_000)) {
                    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                        if (step == "read" && pos > 0) throw IOException("private-source-id")
                        return super.read(bytes, off, len)
                    }
                    override fun close() {
                        closed = true
                        if (step == "close") throw IOException("private-source-id")
                    }
                }
            }
            val failure = reject(IOException::class.java,
                listOf(source { previous }, failed, source { error("Read beyond failure") }))
            assertTrue(previous.closed)
            assertEquals(step != "open", closed)
            assertFalse(failure.stackTraceToString().contains("private-source-id"))
        }
    }

    @Test fun cancellationBeforeOpeningMidReadAndAfterZipClosePreventsHandoff() {
        reject(CancellationException::class.java, listOf(source { error("Opened while cancelled") })) { true }
        val input = Generated(23_000, maxChunk = 43)
        reject(CancellationException::class.java, listOf(source { input })) { input.readBytes > 0 }
        assertEquals(43L, input.readBytes)
        assertTrue(input.closed)
        val justClosed = Generated(12)
        reject(CancellationException::class.java, listOf(source { justClosed })) {
            justClosed.closed && cache.root.listFiles()!!.single().length() > 0
        }
    }

    @Test fun readBackRejectsSameSizeSubstitutionInSyntheticStagingFile() {
        var replaced = false
        val input = Generated(15)
        reject(IOException::class.java, listOf(source { input })) {
            if (input.closed && !replaced) {
                val stage = cache.root.listFiles()!!.single()
                if (stage.length() > 0) {
                    val manifest = ZipFile(stage).use { zip ->
                        zip.getInputStream(zip.getEntry("manifiesto.txt")).use { it.readBytes() }
                    }
                    val originalSize = stage.length()
                    ZipOutputStream(stage.outputStream()).use { zip ->
                        zip.setLevel(Deflater.NO_COMPRESSION)
                        zip.putNextEntry(ZipEntry("documento-001.pdf"))
                        zip.write(ByteArray(15) { 1 })
                        zip.closeEntry()
                        zip.putNextEntry(ZipEntry("manifiesto.txt"))
                        zip.write(manifest)
                        zip.closeEntry()
                    }
                    assertEquals(originalSize, stage.length())
                    replaced = true
                }
            }
            false
        }
        assertTrue(replaced)
    }

    @Test fun borrowedStreamExpiresAndOnlyOwnedScratchIsDeletedEvenOnConsumerFailure() {
        val original = File(cache.root, "original.pdf").apply { writeBytes(byteArrayOf(2, 3, 4)) }
        val unrelated = File(cache.root, "expediente-other.part").apply { writeText("keep") }
        var borrowed: InputStream? = null
        val consumerFailure = assertThrows(IOException::class.java) {
            archive.withVerifiedArchive<Unit>(listOf(source { original.inputStream() })) { stream, _ ->
                borrowed = stream
                assertTrue(stream.read() >= 0)
                throw IOException("consumer failed")
            }
        }
        assertEquals("consumer failed", consumerFailure.message)
        assertThrows(IOException::class.java) { checkNotNull(borrowed).read() }
        assertArrayEquals(byteArrayOf(2, 3, 4), original.readBytes())
        assertEquals("keep", unrelated.readText())
        assertEquals(setOf(original, unrelated), cache.root.listFiles()!!.toSet())
    }

    @Test fun unknownLengthLimitsAreEnforcedOnActualBytesAndProbeOnlyOneExtraByte() {
        val limit = ExpedienteArchive.MAX_FILE_BYTES
        val tooBig = Generated(limit + 4096)
        reject(IOException::class.java, listOf(source { tooBig }))
        assertEquals(limit + 1, tooBig.readBytes)
        assertTrue(tooBig.closed)

        val extra = Generated(8000)
        reject(IOException::class.java, listOf(
            source { Generated(limit) },
            source { Generated(ExpedienteArchive.MAX_TOTAL_BYTES - limit - 1) },
            source { extra },
        ))
        assertEquals(2L, extra.readBytes)
        assertTrue(extra.closed)
    }

    @Test fun unknownSourcesCannotConsumeBytesReservedForLaterDeclaredDocuments() {
        val limit = ExpedienteArchive.MAX_FILE_BYTES
        val first = Generated(10_000)
        reject(IOException::class.java, listOf(
            source { first },
            source(limit) { error("Opening a later document after overflow") },
            source(limit - 5) { error("Opening a later document after overflow") },
        ))
        assertEquals(6L, first.readBytes)
        assertTrue(first.closed)
    }

    @Test fun exactFileAndCombinedLimitStreamWithoutBufferingWholeInputs() {
        val count = ExpedienteArchive.MAX_FILE_BYTES
        val first = Generated(count)
        val second = Generated(ExpedienteArchive.MAX_TOTAL_BYTES - count)
        archive.withVerifiedArchive(listOf(source(count) { first }, source { second })) { zip, size ->
            assertTrue(size > 0)
            assertTrue(first.closed && second.closed)
            assertEquals(ExpedienteArchive.MAX_TOTAL_BYTES, first.readBytes + second.readBytes)
            assertTrue(zip.read() >= 0)
        }
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    private class Generated(private val size: Long, private val maxChunk: Int = Int.MAX_VALUE) : InputStream() {
        var closed = false
        var readBytes = 0L
        override fun read(): Int = error("Unbuffered read")
        override fun read(bytes: ByteArray, off: Int, len: Int): Int {
            check(!closed)
            if (readBytes == size) return -1
            val count = minOf(len.toLong(), size - readBytes, maxChunk.toLong()).toInt()
            bytes.fill(0, off, off + count)
            readBytes += count
            return count
        }
        override fun close() {
            check(!closed)
            closed = true
        }
    }
}
