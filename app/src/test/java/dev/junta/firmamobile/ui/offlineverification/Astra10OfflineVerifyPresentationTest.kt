package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.R
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Astra10OfflineVerifyPresentationTest {
    @Test
    fun everyOutcomeHasAnActionWithoutClaimingCertificateTrustOrAssumingTampering() {
        for (outcome in OfflineVerificationOutcome.entries) for (hasOriginal in listOf(false, true)) {
            val state = OfflineVerificationState(outcome = outcome, originalSelected = hasOriginal, verifiedSigners = 1)
            val view = checkNotNull(OfflineVerificationPresentation.from(state))
            assertEquals(outcome, view.nextStep)
            assertEquals(outcome == OfflineVerificationOutcome.VERIFIED, view.positive)
            assertEquals(R.string.signature_verification_scope, view.scopeRes)
            assertEquals(expectedHint(outcome, hasOriginal), view.hintRes)
        }
    }

    private fun expectedHint(outcome: OfflineVerificationOutcome, hasOriginal: Boolean): Int = when (outcome) {
        OfflineVerificationOutcome.VERIFIED -> R.string.astra10_verify_integrity_hint
        OfflineVerificationOutcome.INVALID -> if (hasOriginal) R.string.astra10_verify_original_hint
            else R.string.offline_verification_next_invalid
        OfflineVerificationOutcome.UNSUPPORTED -> R.string.astra10_verify_format_hint
        OfflineVerificationOutcome.LIMIT_EXCEEDED -> R.string.astra10_verify_limits_hint
        OfflineVerificationOutcome.READ_FAILED -> R.string.astra10_verify_read_hint
        OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED -> R.string.offline_verification_next_detached
    }

    @Test
    fun streamThatEndsDuringFormatDetectionIsNeverReadAfterEof() {
        val bytes = "%PDF-1.7\n".toByteArray()
        val source = ChunkedSource(bytes, 19, null, null)
        assertArrayEquals(bytes, BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {})
        assertEquals(1, source.eofs)
        assertEquals(1, source.closes)
    }

    @Test
    fun validLargeKnownLengthPdfNeedsOnlyBoundedProviderScratchAndDoesNotReturnIt() {
        val bytes = Random(37).nextBytes(512 * 1024)
        "%PDF-1.7\n".toByteArray().copyInto(bytes)
        val source = ChunkedSource(bytes, 39, bytes.size.toLong(), -1)
        val result = BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
        assertArrayEquals(bytes, result)
        assertNotSame(bytes, result)
        assertFalse(source.scratch.contains(result))
        assertTrue(source.scratch.sumOf { it.size } <= 128 * 1024)
        assertTrue(source.scratch.all { page -> page.all { it == 0.toByte() } })
        result.fill(0)
    }

    @Test
    fun seededPartialReadsAndInaccurateMetadataPreserveAllBytes() {
        val rng = Random(38_210_066)
        repeat(360) { i ->
            val length = when (i % 8) {
                0 -> 0
                1 -> 1
                2 -> 4095 + rng.nextInt(3)
                3 -> 8191 + rng.nextInt(3)
                4 -> 65_535 + rng.nextInt(3)
                else -> rng.nextInt(90_000)
            }
            val bytes = rng.nextBytes(length)
            val declared = listOf(null, -1L, 0L, length.toLong(), 66_000L, length + 7L).random(rng)
            val opened = if (rng.nextBoolean()) length.toLong() else null
            val source = ChunkedSource(bytes, rng.nextInt(), declared, opened)
            val result = BoundedOfflineDocument.read(source, OfflineInputKind.entries.random(rng)) {}
            assertArrayEquals("sample $i", bytes, result)
            assertEquals(1, source.closes)
            assertEquals(1, source.eofs)
            result.fill(0)
        }
    }

    @Test
    fun actualLimitMinusOneLimitAndOneBeyondDoNotDependOnAdvertisedSize() {
        val limit = OfflineInputKind.ORIGINAL.maxBytes
        for (length in listOf(0, 1, limit - 1, limit, limit + 1)) {
            val bytes = ByteArray(length) { 45 }
            val stream = object : ByteArrayInputStream(bytes) {
                var closes = 0
                override fun close() { closes++ }
            }
            val source = sourceOf(stream, limit.toLong())
            if (length > limit) {
                assertThrows(OfflineInputTooLargeException::class.java) {
                    BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
                }
            } else {
                val result = BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
                assertArrayEquals(bytes, result)
                result.fill(0)
            }
            assertEquals(1, stream.closes)
        }
    }

    @Test
    fun invalidProviderReadCountCannotMasqueradeAsEofOrZeroFilledContent() {
        for (bad in listOf(-2, Int.MAX_VALUE)) {
            val stream = object : InputStream() {
                var closes = 0
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int = bad
                override fun close() { closes++ }
            }
            assertThrows(IOException::class.java) {
                BoundedOfflineDocument.read(sourceOf(stream), OfflineInputKind.ORIGINAL) {}
            }
            assertEquals(1, stream.closes)
        }
    }

    @Test
    fun invalidSingleByteFallbackIsNotTreatedAsEofOrValidData() {
        for (bad in listOf(-2, 256)) {
            var closed = false
            val input = object : InputStream() {
                override fun read(b: ByteArray, off: Int, len: Int): Int = 0
                override fun read() = bad
                override fun close() { closed = true }
            }
            assertThrows(IOException::class.java) {
                BoundedOfflineDocument.read(sourceOf(input), OfflineInputKind.ORIGINAL) {}
            }
            assertTrue(closed)
        }
    }

    private fun sourceOf(stream: InputStream, size: Long? = null) = object : OfflineDocumentSource {
        override fun declaredSize() = size
        override fun open() = OfflineOpenedDocument(size, stream)
    }

    private class ChunkedSource(
        private val bytes: ByteArray,
        seed: Int,
        private val declared: Long?,
        private val opened: Long?,
    ) : OfflineDocumentSource {
        private val rng = Random(seed)
        private var offset = 0
        val scratch = mutableSetOf<ByteArray>()
        var eofs = 0
        var closes = 0
        override fun declaredSize() = declared
        override fun open() = OfflineOpenedDocument(opened, object : InputStream() {
            private fun eof(): Int {
                check(++eofs == 1) { "Read after EOF" }
                return -1
            }

            override fun read() = if (offset == bytes.size) eof() else bytes[offset++].toInt() and 0xff

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                scratch.add(b)
                return when {
                    offset == bytes.size -> eof()
                    rng.nextInt(9) == 0 -> 0
                    else -> {
                        val count = minOf(len, bytes.size - offset, rng.nextInt(1, 4097))
                        bytes.copyInto(b, off, offset, offset + count)
                        offset += count
                        count
                    }
                }
            }

            override fun close() { closes++ }
        })
    }
}
