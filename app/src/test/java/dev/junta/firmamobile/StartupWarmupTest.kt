package dev.junta.firmamobile

import dev.junta.firmamobile.signing.BundledBouncyCastle
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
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
    fun successfulWarmupIsReusedAfterCatalogFailureAndConcurrentRetry() = runTest {
        var loads = 0
        val dependency = Any()
        val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
            loads++
            delay(1)
            dependency
        }
        assertTrue(runCatching {
            loadStartup(
                loadCatalog = { delay(5); error("catalog") },
                warmup = warmup::get,
            )
        }.isFailure)
        val results = List(10) {
            async { loadStartup({ "catalog" }, warmup::get) }
        }.awaitAll()
        assertEquals(1, loads)
        assertTrue(results.all { it.first == "catalog" && it.second === dependency })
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
        assertSame(dependency, warmup.get())
        assertSame(dependency, warmup.get())
        assertEquals(2, loads)
    }

    @Test
    fun cancellationPropagatesAndAllowsNewActivityToRetry() = runTest {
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
        var published = false
        val attempt = launch {
            loadStartup({ "catalog" }, warmup::get)
            published = true
        }
        entered.await()
        attempt.cancelAndJoin()
        assertTrue(attempt.isCancelled)
        assertFalse(published)
        release.complete(Unit)
        assertSame(dependency, warmup.get())
        assertEquals(2, loads)
    }

    @Test
    fun selfCancelledWarmupCancelsCatalogWithoutWaitingForIt() = runTest {
        val catalogEntered = CompletableDeferred<Unit>()
        var catalogExited = false
        val failure = runCatching {
            loadStartup(
                loadCatalog = {
                    catalogEntered.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        catalogExited = true
                    }
                },
                warmup = {
                    catalogEntered.await()
                    throw CancellationException("warmup cancelled")
                },
            )
        }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        assertTrue(catalogExited)
    }

    @Test
    fun seededTimingPermutationsPublishOnlyAfterBothDependenciesSucceed() = runTest {
        val random = Random(0x1105)
        repeat(120) {
            val catalogDelay = 2L * random.nextInt(1, 10)
            val warmupDelay = 2L * random.nextInt(1, 10) + 1
            val catalogFails = random.nextBoolean()
            val warmupFails = random.nextBoolean()
            val cancellation = if (random.nextBoolean()) random.nextLong(0, 24) else null
            val dependency = Any()
            val warmup = StartupWarmup(StandardTestDispatcher(testScheduler)) {
                delay(warmupDelay)
                check(!warmupFails)
                dependency
            }
            supervisorScope {
                var publications = 0
                val attempt = async {
                    val ready = loadStartup(
                        loadCatalog = { delay(catalogDelay); check(!catalogFails); "catalog" },
                        warmup = warmup::get,
                    )
                    assertEquals("catalog", ready.first)
                    assertSame(dependency, ready.second)
                    publications++
                }
                val canceller = cancellation?.let { at ->
                    launch { delay(at); attempt.cancel() }
                }
                val result = runCatching { attempt.await() }
                canceller?.cancelAndJoin()
                val lastCompletion = maxOf(catalogDelay, warmupDelay)
                val definitelyCancelled = cancellation != null && cancellation < lastCompletion
                val definitelyReady = cancellation == null || cancellation > lastCompletion
                if (catalogFails || warmupFails || definitelyCancelled) {
                    assertTrue(result.isFailure)
                    assertEquals(0, publications)
                } else if (definitelyReady) {
                    assertTrue(result.isSuccess)
                    assertEquals(1, publications)
                }
                assertEquals(result.isSuccess, publications == 1)
                if (attempt.isCancelled && !catalogFails && !warmupFails) {
                    assertTrue(result.exceptionOrNull() is CancellationException)
                }
            }
        }
    }
}
