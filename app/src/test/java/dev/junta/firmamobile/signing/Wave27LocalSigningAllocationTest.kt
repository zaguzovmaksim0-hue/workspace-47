package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.TestCertificateFactory
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave27LocalSigningAllocationTest {
    private val limit = BouncyCastleCadesSigner.MAX_INPUT_BYTES

    @Test
    fun seededChunkPlansMatchOriginalReaderAndController() {
        val random = Random(2702)
        val boundaries = listOf(0, 1, 4096, 16384, limit - 1, limit, limit + 1)
        val session = CertificateSession(clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC))
        session.unlock(syntheticIdentity())
        val controller = LocalFileSigningController(session)
        try {
            repeat(500) { index ->
                val size = boundaries[index % boundaries.size]
                val plan = Plan(
                    bytes = random.nextBytes(size),
                    chunks = List(5) { random.nextInt(1, DEFAULT_BUFFER_SIZE + 1) },
                    zeroAt = if (index % 5 == 0) random.nextInt(1, 5) else null,
                    cancelAt = if (index % 7 == 0) random.nextInt(1, 5) else null,
                    hint = when (index % 6) {
                        0 -> null
                        1 -> 0L
                        2 -> -1L
                        3 -> size.toLong()
                        4 -> limit.toLong()
                        else -> limit + 1L
                    },
                )
                verifyPlan(controller, plan)
            }
        } finally {
            controller.close()
            session.lock()
        }
    }

    @Test
    fun smallInputsStayWithin64KiBIncludingExactCopyAndWipeAllTemporaryArrays() {
        for (size in listOf(4096, 8192, 8193, 16384)) {
            val bytes = ByteArray(size) { 0x5a }
            val allocations = Allocations()
            val result = checkNotNull(readLocalSigningBytes(bytes.inputStream(), allocations::allocate) {})
            assertArrayEquals(bytes, result)
            assertTrue(allocations.buffers.first().size <= 16 * 1024)
            assertTrue(allocations.buffers.sumOf { it.size } + result.size <= 64 * 1024)
            allocations.assertCleared()
            result.fill(0)
        }
    }

    @Test
    fun cancellationOversizeZeroReadAndProviderErrorClearEveryAllocatedArray() {
        val plan = Plan(ByteArray(limit + 1) { 0x5a }, listOf(DEFAULT_BUFFER_SIZE), null, null, null)
        val oversized = PlannedStream(plan)
        val oversizeAllocations = Allocations()
        assertNull(readLocalSigningBytes(oversized, oversizeAllocations::allocate) {})
        assertEquals(limit + 1, oversized.position)
        assertTrue(oversizeAllocations.buffers.all { it.size <= limit })
        oversizeAllocations.assertCleared()

        for (failure in listOf(CancellationException(), IOException("provider"))) {
            val allocations = Allocations()
            val stream = PlannedStream(plan) {
                if (it == 3 && failure is IOException) throw failure
            }
            val outcome = runCatching {
                readLocalSigningBytes(stream, allocations::allocate) {
                    if (stream.reads == 3 && failure is CancellationException) throw failure
                }
            }
            assertTrue(outcome.exceptionOrNull() === failure)
            assertEquals(3 * DEFAULT_BUFFER_SIZE, stream.position)
            assertTrue(allocations.buffers.size > 2)
            allocations.assertCleared()
        }

        val zeroAllocations = Allocations()
        val zeroStream = PlannedStream(plan.copy(zeroAt = 4))
        val zeroOutcome = runCatching { readLocalSigningBytes(zeroStream, zeroAllocations::allocate) {} }
        assertTrue(zeroOutcome.exceptionOrNull() is IllegalStateException)
        zeroAllocations.assertCleared()
    }

    private fun verifyPlan(controller: LocalFileSigningController, plan: Plan) {
        val reference = PlannedStream(plan)
        val expected = runCatching { referenceRead(reference) { authorize(plan, reference) } }
        val stream = PlannedStream(plan)
        val actual = runCatching { readLocalSigningBytes(stream) { authorize(plan, stream) } }
        assertEquals(expected.exceptionOrNull()?.javaClass, actual.exceptionOrNull()?.javaClass)
        assertArrayEquals(expected.getOrNull(), actual.getOrNull())
        assertEquals(reference.position, stream.position)
        assertEquals(reference.reads, stream.reads)
        assertEquals(reference.requests, stream.requests)

        val token = controller.begin()
        val provider = PlannedStream(plan) { if (it == plan.cancelAt) controller.close() }
        controller.load(token, "chunk-plan", plan.hint) { provider }
        verifyControllerOutcome(controller, plan, reference, expected, provider)
        expected.getOrNull()?.fill(0)
        actual.getOrNull()?.fill(0)
    }

    private fun verifyControllerOutcome(
        controller: LocalFileSigningController,
        plan: Plan,
        reference: PlannedStream,
        expected: Result<ByteArray?>,
        provider: PlannedStream,
    ) {
        val state = controller.state.value
        if (plan.hint != null && plan.hint > limit) {
            assertEquals(LocalSigningFailure.FileTooLarge, (state as LocalFileSigningState.Failed).reason)
            assertEquals(0, provider.reads)
            assertFalse(provider.closed)
            return
        }
        assertTrue(provider.closed)
        assertEquals(reference.position, provider.position)
        assertEquals(reference.reads, provider.reads)
        assertEquals(reference.requests, provider.requests)
        when {
            plan.cancelAt != null && reference.reads >= plan.cancelAt ->
                assertTrue(state is LocalFileSigningState.Idle)
            expected.isFailure ->
                assertEquals(LocalSigningFailure.ReadFailed, (state as LocalFileSigningState.Failed).reason)
            expected.getOrNull() == null ->
                assertEquals(LocalSigningFailure.FileTooLarge, (state as LocalFileSigningState.Failed).reason)
            else -> {
                val bytes = checkNotNull(expected.getOrNull())
                val review = state as LocalFileSigningState.Review
                assertEquals(bytes.size, review.document.byteCount)
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                assertEquals(digest, review.document.sha256ForDisplay())
            }
        }
    }

    // Characterization of the old fixed-capacity reader, including its exact read requests.
    private fun referenceRead(input: InputStream, authorize: () -> Unit): ByteArray? {
        val buffer = ByteArray(limit + 1)
        try {
            var size = 0
            while (size < buffer.size) {
                authorize()
                val count = input.read(buffer, size, minOf(DEFAULT_BUFFER_SIZE, buffer.size - size))
                if (count < 0) break
                check(count > 0)
                size += count
            }
            return if (size <= limit) buffer.copyOf(size) else null
        } finally {
            buffer.fill(0)
        }
    }

    private fun authorize(plan: Plan, stream: PlannedStream) {
        if (stream.reads == plan.cancelAt) throw CancellationException()
    }

    private data class Plan(
        val bytes: ByteArray,
        val chunks: List<Int>,
        val zeroAt: Int?,
        val cancelAt: Int?,
        val hint: Long?,
    )

    private class PlannedStream(
        private val plan: Plan,
        private val afterRead: (Int) -> Unit = {},
    ) : InputStream() {
        val requests = mutableListOf<Int>()
        var position = 0
            private set
        var reads = 0
            private set
        var closed = false
            private set

        override fun read(): Int = error("Expected bulk read")

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            requests += len
            val chunk = plan.chunks[reads % plan.chunks.size]
            reads++
            val count = when {
                reads == plan.zeroAt -> 0
                position == plan.bytes.size -> -1
                else -> minOf(chunk, len, plan.bytes.size - position)
            }
            if (count > 0) {
                plan.bytes.copyInto(b, off, position, position + count)
                position += count
            }
            afterRead(reads)
            return count
        }

        override fun close() { closed = true }
    }

    private class Allocations {
        val buffers = mutableListOf<ByteArray>()
        fun allocate(size: Int): ByteArray = ByteArray(size).also { buffers += it }
        fun assertCleared() {
            assertTrue(buffers.isNotEmpty())
            assertTrue(buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        }
    }
}
