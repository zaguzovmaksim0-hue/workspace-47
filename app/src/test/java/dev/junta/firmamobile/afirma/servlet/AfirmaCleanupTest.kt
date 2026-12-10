package dev.junta.firmamobile.afirma.servlet

import kotlin.random.Random
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AfirmaCleanupTest {
    @Test
    fun runsCleanupExactlyOnceOnActiveScope() = runTest {
        val scope = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        var runs = 0

        scope.launchAfirmaCleanup { runs++ }
        assertEquals(0, runs)

        runCurrent()
        assertEquals(1, runs)
        scope.cancel()
    }

    @Test
    fun runsCleanupEvenWhenScopeIsAlreadyCancelledUnlikeDefaultLaunch() = runTest {
        val scope = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        scope.cancel()

        var defaultRuns = 0
        var cleanupRuns = 0
        scope.launch { defaultRuns++ }
        scope.launchAfirmaCleanup { cleanupRuns++ }

        runCurrent()
        assertEquals(0, defaultRuns)
        assertEquals(1, cleanupRuns)
    }

    @Test
    fun runsCleanupWhenScopeIsCancelledAfterSchedulingBeforeDispatch() = runTest {
        val scope = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        var runs = 0

        scope.launchAfirmaCleanup { runs++ }
        scope.cancel()
        assertEquals(0, runs)

        runCurrent()
        assertEquals(1, runs)
    }

    @Test
    fun executesImmediatelyOnCancelledUnconfinedScope() = runTest {
        val scope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))
        scope.cancel()

        var runs = 0
        scope.launchAfirmaCleanup { runs++ }
        assertEquals(1, runs)
    }

    @Test
    fun isolatesThrowingCleanupOnSupervisorScopeAndRunsSubsequentCleanups() = runTest {
        val caught = mutableListOf<Throwable>()
        val handler = CoroutineExceptionHandler { _, throwable -> caught += throwable }
        val scope = CoroutineScope(SupervisorJob() + handler + StandardTestDispatcher(testScheduler))
        scope.cancel()

        val executed = mutableListOf<String>()
        scope.launchAfirmaCleanup {
            executed += "first"
            throw IllegalStateException("cleanup-boom")
        }
        scope.launchAfirmaCleanup {
            executed += "second"
        }

        runCurrent()
        assertEquals(listOf("first", "second"), executed)
        assertEquals(1, caught.size)
        assertTrue(caught.single() is IllegalStateException)
        assertEquals("cleanup-boom", caught.single().message)
    }

    @Test
    fun seededPropertyAlwaysExecutesEveryCleanupExactlyOnceRegardlessOfCancellationTiming() = runTest {
        val random = Random(13028)
        repeat(60) {
            val job = if (random.nextBoolean()) Job() else SupervisorJob()
            val scope = CoroutineScope(job + StandardTestDispatcher(testScheduler))
            val cancelMode = random.nextInt(3)
            val count = random.nextInt(1, 8)
            val cancelAt = if (cancelMode == 1) random.nextInt(0, count + 1) else -1
            val observed = mutableListOf<Int>()

            if (cancelMode == 0) {
                scope.cancel()
            }
            for (index in 0 until count) {
                if (index == cancelAt) {
                    scope.cancel()
                }
                scope.launchAfirmaCleanup { observed += index }
            }
            if (cancelMode == 1 && cancelAt == count) {
                scope.cancel()
            }

            runCurrent()
            assertEquals((0 until count).toList(), observed)
            scope.cancel()
        }
    }
}
