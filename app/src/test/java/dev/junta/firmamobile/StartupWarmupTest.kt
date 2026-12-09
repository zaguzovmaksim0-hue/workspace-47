package dev.junta.firmamobile

import dev.junta.firmamobile.signing.BundledBouncyCastle
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupWarmupTest {
    @Test
    fun defaultDispatcherWarmsTheExistingProviderOffCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        val warmup = StartupWarmup {
            assertNotSame(caller, Thread.currentThread())
            BundledBouncyCastle.provider
        }
        val warmed = warmup.get()
        assertSame(BundledBouncyCastle.provider, warmed)
        assertSame(warmed, warmup.get())
        assertSame(warmed, warmup.requireWarmed())
    }

    @Test
    fun catalogFailureDoesNotInvalidateSuccessfulProcessWarmup() = runTest {
        var loads = 0
        val dependency = Any()
        val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
            loads++
            delay(1)
            dependency
        }
        val warming = async { warmup.get() }
        assertTrue(runCatching { delay(5); error("catalog") }.isFailure)
        assertSame(dependency, warming.await())
        val results = List(10) { async { warmup.get() } }.awaitAll()
        assertEquals(1, loads)
        assertTrue(results.all { it === dependency })
    }

    @Test
    fun warmupFailureCanRetryWithoutPoisoningCache() = runTest {
        var loads = 0
        val dependency = Any()
        val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
            if (++loads == 1) error("warmup")
            dependency
        }
        assertTrue(runCatching { warmup.get() }.isFailure)
        assertTrue(runCatching { warmup.requireWarmed() }.isFailure)
        assertSame(dependency, warmup.get())
        assertSame(dependency, warmup.get())
        assertEquals(2, loads)
    }

    @Test
    fun cancelledActivityAllowsNewActivityToRetry() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val dependency = Any()
        val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
            loads++
            entered.complete(Unit)
            release.await()
            dependency
        }
        val attempt = launch { warmup.get() }
        entered.await()
        attempt.cancelAndJoin()
        assertTrue(attempt.isCancelled)
        assertTrue(runCatching { warmup.requireWarmed() }.isFailure)
        release.complete(Unit)
        assertSame(dependency, warmup.get())
        assertSame(dependency, warmup.get())
        assertEquals(2, loads)
    }

    @Test
    fun catalogPublishesWhileProviderIsHeld() = runTest {
        val release = CompletableDeferred<Unit>()
        val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
            release.await()
            Any()
        }
        val warming = async { warmup.get() }
        val catalog = async { delay(1); "catalog" }
        assertEquals("catalog", catalog.await())
        assertFalse(warming.isCompleted)
        assertTrue(runCatching { warmup.requireWarmed() }.isFailure)
        release.complete(Unit)
        assertSame(warming.await(), warmup.requireWarmed())
    }

    @Test
    fun seededIndependentCompletionFailureAndCancellationPermutations() = runTest {
        val random = Random(0x2401)
        repeat(120) {
            val catalogDelay = 2L * random.nextInt(1, 10)
            val warmupDelay = 2L * random.nextInt(1, 10) + 1
            val catalogFails = random.nextBoolean()
            val warmupFails = random.nextBoolean()
            val cancellation = random.nextLong(0, 24)
            var loads = 0
            var fail = warmupFails
            val dependency = Any()
            val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
                loads++
                delay(warmupDelay)
                check(!fail)
                dependency
            }
            val catalog = async { runCatching { delay(catalogDelay); check(!catalogFails); "catalog" } }
            val warming = async { runCatching { warmup.get() } }
            val canceller = launch { delay(cancellation); warming.cancel() }
            assertEquals(!catalogFails, catalog.await().isSuccess)
            val result = runCatching { warming.await() }.getOrNull()
            canceller.cancelAndJoin()
            if (cancellation > warmupDelay && !warmupFails) {
                assertSame(dependency, result?.getOrNull())
                assertSame(dependency, warmup.requireWarmed())
            }
            if (warmupFails) assertTrue(runCatching { warmup.requireWarmed() }.isFailure)
            fail = false
            assertSame(dependency, warmup.get())
            val successfulLoads = loads
            assertSame(dependency, warmup.get())
            assertEquals(successfulLoads, loads)
            assertTrue(loads in 1..2)
        }
    }
}
