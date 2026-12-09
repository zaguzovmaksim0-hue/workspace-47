package dev.junta.firmamobile.signing

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class Wave27PdfPreviewReleaseTest {
    @Test fun seededReaderCloseInterleavingsReleaseExactlyOnce() {
        val random = Random(2704)
        val pool = Executors.newFixedThreadPool(3)
        try {
            repeat(300) {
                val phase = Phase.entries.random(random)
                Exercise(phase, random.nextInt(1, 5)).run(pool)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private enum class Phase {
        LOADING, LOADER_ERROR, INVALID_BYTES, CONSUMING, CONSUMER_ERROR, AFTER_READ, BEFORE_READ;

        val holdsLoader: Boolean
            get() = this in setOf(LOADING, LOADER_ERROR, INVALID_BYTES)

        val holdsConsumer: Boolean
            get() = this in setOf(CONSUMING, CONSUMER_ERROR)
    }

    private class Exercise(private val phase: Phase, private val repeats: Int) {
        private val expected = "%PDF-1.7\nlease".encodeToByteArray()
        private val owned = expected.copyOf()
        private val entered = CountDownLatch(1)
        private val resume = CountDownLatch(1)
        private val admissions = AtomicInteger()
        private val deliveries = AtomicInteger()
        private val releases = AtomicInteger()
        private var transient: ByteArray? = null
        private val source = PdfPreviewSource(expected.size, release = {
            assertTrue(transient?.all { it == 0.toByte() } ?: true)
            assertArrayEquals(expected, owned)
            releases.incrementAndGet()
            owned.fill(0)
        }, load = ::load)

        private fun barrier() {
            entered.countDown()
            check(resume.await(15, TimeUnit.SECONDS))
            assertArrayEquals(expected, owned)
            assertEquals(0, releases.get())
        }

        private fun load(): ByteArray {
            admissions.incrementAndGet()
            if (phase == Phase.LOADER_ERROR) {
                barrier()
                error("loader failure")
            }
            val bytes = if (phase == Phase.INVALID_BYTES) ByteArray(expected.size) { 1 } else owned.copyOf()
            transient = bytes
            if (phase.holdsLoader) barrier()
            return bytes
        }

        private fun consume(bytes: ByteArray) {
            deliveries.incrementAndGet()
            assertArrayEquals(expected, bytes)
            if (phase.holdsConsumer) {
                barrier()
                assertArrayEquals(expected, bytes)
            }
            if (phase == Phase.CONSUMER_ERROR) error("consumer failure")
        }

        private fun read() {
            when (phase) {
                Phase.LOADING, Phase.LOADER_ERROR, Phase.CONSUMER_ERROR ->
                    assertThrows(IllegalStateException::class.java) { source.withBytes(::consume) }
                Phase.INVALID_BYTES ->
                    assertThrows(IllegalArgumentException::class.java) { source.withBytes(::consume) }
                else -> source.withBytes(::consume)
            }
        }

        private fun closeTogether(pool: ExecutorService) {
            val start = CountDownLatch(1)
            val first = pool.submit {
                check(start.await(5, TimeUnit.SECONDS))
                repeat(repeats) { source.close() }
            }
            val second = pool.submit {
                check(start.await(5, TimeUnit.SECONDS))
                repeat(repeats) { source.close() }
            }
            start.countDown()
            first.get(5, TimeUnit.SECONDS)
            second.get(5, TimeUnit.SECONDS)
        }

        fun run(pool: ExecutorService) {
            try {
                val reading = if (phase == Phase.BEFORE_READ) null else pool.submit { read() }
                val active = phase.holdsLoader || phase.holdsConsumer
                if (active) {
                    assertTrue(entered.await(5, TimeUnit.SECONDS))
                    assertThrows(IllegalStateException::class.java) { source.withBytes {} }
                    assertEquals(1, admissions.get())
                } else {
                    reading?.get(5, TimeUnit.SECONDS)
                }
                closeTogether(pool)
                assertEquals(if (active) 0 else 1, releases.get())
                if (active) assertArrayEquals(expected, owned)
                assertThrows(IllegalStateException::class.java) { source.withBytes {} }
                resume.countDown()
                reading?.get(5, TimeUnit.SECONDS)
                repeat(repeats) { source.close() }
                assertThrows(IllegalStateException::class.java) { source.withBytes {} }
                assertEquals(if (phase == Phase.BEFORE_READ) 0 else 1, admissions.get())
                assertEquals(if (phase.holdsConsumer || phase == Phase.AFTER_READ) 1 else 0, deliveries.get())
                assertEquals(1, releases.get())
                assertTrue(owned.all { it == 0.toByte() })
                assertTrue(transient?.all { it == 0.toByte() } ?: true)
            } finally {
                resume.countDown()
                source.close()
            }
        }
    }
}
