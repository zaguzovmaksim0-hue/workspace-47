package dev.junta.firmamobile.catalog

import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogAsyncInitializerTest {
    @Test fun constructionReturnsBeforeLoadAndReadyWaitsForIndex() = runTest {
        val events = mutableListOf<String>()
        val finishIndex = CompletableDeferred<Unit>()
        val catalog = Any()
        val initializer = CatalogAsyncInitializer(
            backgroundScope,
            load = { events += "load"; catalog },
            index = { result ->
                assertSame(catalog, result)
                events += "index"
                finishIndex.await()
            },
            workerDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertTrue(events.isEmpty())
        events += "independent home action"
        runCurrent()
        assertEquals(listOf("independent home action", "load", "index"), events)
        assertTrue(initializer.state.value is CatalogInitialization.Loading)
        finishIndex.complete(Unit)
        runCurrent()
        assertEquals(CatalogInitialization.Ready(catalog), initializer.state.value)
        initializer.retry()
        runCurrent()
        assertEquals(3, events.size)
        initializer.cancel()
    }

    @Test fun indexFailureOffersRetryAndConcurrentCallersShareOneNewLoad() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var loads = 0
        var indexes = 0
        val initializer = CatalogAsyncInitializer(
            backgroundScope,
            load = { ++loads },
            index = { if (++indexes == 1) error("index unavailable") },
            workerDispatcher = dispatcher,
        )
        runCurrent()
        val failure = initializer.state.value as CatalogInitialization.Failed
        val gate = CompletableDeferred<Unit>()
        val callers = List(16) {
            async(Dispatchers.Default) { gate.await(); failure.retry() }
        }
        gate.complete(Unit)
        callers.awaitAll()
        runCurrent()
        assertEquals(2, loads)
        assertEquals(2, indexes)
        assertEquals(CatalogInitialization.Ready(2), initializer.state.value)
        initializer.cancel()
    }

    @Test fun seededDuplicateAndStaleRetrySignalsCannotStartExtraAttempts() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        repeat(24) { seed ->
            val random = Random(seed)
            val failures = random.nextInt(1, 7)
            var loads = 0
            var indexes = 0
            val initializer = CatalogAsyncInitializer(
                backgroundScope,
                load = { if (++loads <= failures) error("temporary failure") else seed },
                index = { indexes++ },
                workerDispatcher = dispatcher,
            )
            val stale = mutableListOf<CatalogInitialization.Failed>()
            runCurrent()
            repeat(failures) {
                val current = initializer.state.value as CatalogInitialization.Failed
                stale.shuffled(random).forEach { old -> old.retry() }
                assertSame("seed=$seed", current, initializer.state.value)
                repeat(random.nextInt(2, 20)) {
                    if (random.nextBoolean()) current.retry() else initializer.retry()
                }
                stale += current
                runCurrent()
            }
            stale.shuffled(random).forEach { old -> old.retry() }
            runCurrent()
            assertEquals("seed=$seed", failures + 1, loads)
            assertEquals("seed=$seed", 1, indexes)
            assertEquals("seed=$seed", CatalogInitialization.Ready(seed), initializer.state.value)
            initializer.cancel()
        }
    }

    @Test fun cancelFencesLateIndexCompletionAndCannotBeRetried() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val initializer = CatalogAsyncInitializer(
            backgroundScope,
            load = { ++loads },
            index = {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
            },
            workerDispatcher = StandardTestDispatcher(testScheduler),
        )
        runCurrent()
        assertTrue(entered.isCompleted)
        initializer.cancel()
        initializer.retry()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
        release.complete(Unit)
        runCurrent()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
        assertEquals(1, loads)
    }

    @Test fun cancellingOwnerPublishesTerminalStateBeforeUncooperativeIndexerCanFinish() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val owner = CoroutineScope(Job() + dispatcher)
        val release = CompletableDeferred<Unit>()
        var attempts = 0
        val initializer = CatalogAsyncInitializer(
            owner,
            load = { ++attempts },
            index = { withContext(NonCancellable) { release.await(); error("late index failure") } },
            workerDispatcher = dispatcher,
        )
        runCurrent()
        owner.cancel()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
        initializer.retry()
        release.complete(Unit)
        runCurrent()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
        assertEquals(1, attempts)
    }

    @Test fun ownerCancelledBeforeFirstDispatchDoesNotRunLoader() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val owner = CoroutineScope(Job() + dispatcher)
        var loads = 0
        val initializer = CatalogAsyncInitializer(owner, { ++loads }, {}, dispatcher)
        owner.cancel()
        runCurrent()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
        initializer.retry()
        runCurrent()
        assertEquals(0, loads)
    }

    @Test fun cancelledLoaderIsNotARecoverableFailure() = runTest {
        val initializer = CatalogAsyncInitializer<Int>(
            backgroundScope,
            load = { throw CancellationException("screen disposed") },
            index = { error("must not index") },
            workerDispatcher = StandardTestDispatcher(testScheduler),
        )
        runCurrent()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
        initializer.retry()
        runCurrent()
        assertSame(CatalogInitialization.Cancelled, initializer.state.value)
    }
}
