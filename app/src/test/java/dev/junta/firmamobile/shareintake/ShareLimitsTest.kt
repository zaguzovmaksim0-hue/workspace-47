package dev.junta.firmamobile.shareintake

import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLimitsTest {
    private val single = ShareRequest(VIEW, PDF, true, dataUri = FIRST)
    private val batch = ShareRequest(MULTIPLE, "*/*", true, streams = listOf(FIRST, SECOND))

    @Test
    fun enforceExactAndOneOverAtItemCountFileAndBatchBoundaries() {
        val size = pdf().size
        val input = LocalShares()
        rejects(ShareIssue.INVALID_COUNT, planShare(batch, input, ShareLimits(items = 1)))
        assertTrue(input.queried.isEmpty())
        val limits = ShareLimits(items = 2, itemBytes = size, totalBytes = 2 * size)
        assertEquals(2, review(planShare(batch, input, limits)).size)
        rejects(ShareIssue.ITEM_LIMIT, planShare(single, input, ShareLimits(itemBytes = size - 1)))
        rejects(ShareIssue.BATCH_LIMIT, planShare(batch, input, ShareLimits(totalBytes = 2 * size - 1)))
        input.stream = { byteArrayOf().inputStream() }
        rejects(ShareIssue.EMPTY, planShare(single, input))
    }

    @Test
    fun anUntrustedSizeCannotOverflowArithmeticOrAuthorizeMoreBytes() {
        val input = LocalShares()
        for (value in listOf(Long.MAX_VALUE, 100_000_000_000L)) {
            input.metadata = { ShareMetadata(null, null, value) }
            rejects(ShareIssue.ITEM_LIMIT, planShare(single, input))
        }
        assertTrue(input.opened.isEmpty())
        val size = pdf().size.toLong()
        for (value in listOf(-1L, 0L, size - 1, size + 1)) {
            input.metadata = { ShareMetadata(null, null, value) }
            rejects(ShareIssue.SIZE_CHANGED, planShare(single, input))
        }
    }

    @Test
    fun malformedReadAndIoFailureBothCloseTheStream() {
        repeat(2) { mode ->
            val source = object : ByteArrayInputStream(pdf()) {
                var closed = false
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (mode == 0) throw IOException()
                    return length + 1
                }

                override fun close() {
                    closed = true
                }
            }
            rejects(ShareIssue.UNREADABLE, planShare(single, LocalShares(stream = { source })))
            assertTrue(source.closed)
        }
    }

    @Test
    fun seededPartialAndZeroProgressReadsStopAfterAtMostOneExtraByte() {
        val random = Random(47_2026)
        repeat(320) {
            val bytes = pdf("x".repeat(random.nextInt(1, 2048)))
            val source = Partial(bytes, random)
            val input = LocalShares(stream = { source })
            val item = bytes.size + random.nextInt(-2, 3)
            val batch = bytes.size + random.nextInt(-2, 3)
            val result = planShare(single, input, ShareLimits(itemBytes = item, totalBytes = batch))
            when {
                bytes.size <= minOf(item, batch) -> assertEquals(bytes.size, review(result).single().size)
                item <= batch -> rejects(ShareIssue.ITEM_LIMIT, result)
                else -> rejects(ShareIssue.BATCH_LIMIT, result)
            }
            assertEquals(minOf(bytes.size, minOf(item, batch) + 1), source.seen)
            assertEquals(1, source.closes)
        }
    }

    private class Partial(bytes: ByteArray, val random: Random) : ByteArrayInputStream(bytes) {
        var closes = 0
        val seen get() = pos

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val chunk = random.nextInt(0, 47)
            return if (chunk == 0) 0 else super.read(buffer, offset, minOf(chunk, length))
        }

        override fun close() {
            closes++
        }
    }
}
