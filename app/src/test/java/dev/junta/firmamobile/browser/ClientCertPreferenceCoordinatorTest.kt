package dev.junta.firmamobile.browser

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientCertPreferenceCoordinatorTest {
    private var nowMillis = 10_000L
    private val clearer = FakeClearer()
    private val scheduler = FakeScheduler { nowMillis }
    private val coordinator = ClientCertPreferenceCoordinator(
        clearer = clearer,
        scheduler = scheduler,
        barrier = ClientCertPreferenceBarrier(monotonicMillis = { nowMillis }),
    )

    @Test
    fun callbackIsRequiredBeforeGlobalStateReturnsToIdle() {
        val results = mutableListOf<ClientCertPreferenceClearResult>()

        coordinator.requestClear { _, result -> results += result }

        assertEquals(ClientCertPreferenceBarrierState.CLEARING, coordinator.state.value)
        assertTrue(results.isEmpty())
        clearer.complete(0)
        assertEquals(listOf(ClientCertPreferenceClearResult.CLEARED), results)
        assertEquals(ClientCertPreferenceBarrierState.IDLE, coordinator.state.value)
        assertEquals(0, scheduler.activeTasks())
    }

    @Test
    fun timeoutLeavesProcessBlockedAndLateCallbackCannotUnblockIt() {
        val results = mutableListOf<ClientCertPreferenceClearResult>()
        coordinator.requestClear { _, result -> results += result }

        scheduler.advanceBy(ClientCertPreferenceBarrier.CLEAR_TIMEOUT.toMillis())

        assertEquals(listOf(ClientCertPreferenceClearResult.FAILED), results)
        assertEquals(ClientCertPreferenceBarrierState.FAILED, coordinator.state.value)
        clearer.complete(0)
        assertEquals(listOf(ClientCertPreferenceClearResult.FAILED), results)
        assertEquals(ClientCertPreferenceBarrierState.FAILED, coordinator.state.value)
    }

    @Test
    fun successfulRetryClearsAPreviousFailureButOldCallbackStaysStale() {
        val results = mutableListOf<String>()
        coordinator.requestClear { _, result -> results += "old:$result" }
        scheduler.advanceBy(ClientCertPreferenceBarrier.CLEAR_TIMEOUT.toMillis())

        coordinator.requestClear { _, result -> results += "new:$result" }
        assertEquals(ClientCertPreferenceBarrierState.CLEARING, coordinator.state.value)
        clearer.complete(0)
        assertEquals(listOf("old:FAILED"), results)
        assertEquals(ClientCertPreferenceBarrierState.CLEARING, coordinator.state.value)

        clearer.complete(1)
        assertEquals(listOf("old:FAILED", "new:CLEARED"), results)
        assertEquals(ClientCertPreferenceBarrierState.IDLE, coordinator.state.value)
    }

    @Test
    fun cancellingUiCallbackDoesNotCancelTheProcessWideClear() {
        val results = mutableListOf<ClientCertPreferenceClearResult>()
        val request = coordinator.requestClear { _, result -> results += result }

        coordinator.cancelCallback(request)
        clearer.complete(0)

        assertTrue(results.isEmpty())
        assertEquals(ClientCertPreferenceBarrierState.IDLE, coordinator.state.value)
    }

    @Test
    fun newerRequestSettlesOlderListenerWithoutGrantingItSuccess() {
        val results = mutableListOf<String>()
        coordinator.requestClear { _, result -> results += "old:$result" }
        coordinator.requestClear { _, result -> results += "new:$result" }

        clearer.complete(0)
        assertEquals(listOf("old:SUPERSEDED"), results)
        assertEquals(ClientCertPreferenceBarrierState.CLEARING, coordinator.state.value)

        clearer.complete(1)
        assertEquals(listOf("old:SUPERSEDED", "new:CLEARED"), results)
        assertEquals(ClientCertPreferenceBarrierState.IDLE, coordinator.state.value)
    }

    @Test
    fun supersededRecoverySettlesWhenReplacementSucceeds() {
        assertSupersededRecovery(replacementSucceeds = true, staleFirst = true)
    }

    @Test
    fun supersededRecoverySettlesWhenReplacementFails() {
        assertSupersededRecovery(replacementSucceeds = false, staleFirst = false)
    }

    @Test
    fun seededSupersededRecoveryStateMachine() {
        val random = Random(20261207)
        repeat(128) {
            assertSupersededRecovery(random.nextBoolean(), random.nextBoolean())
        }
    }

    private fun assertSupersededRecovery(replacementSucceeds: Boolean, staleFirst: Boolean) {
        val initialIndex = clearer.callbacks.size
        coordinator.requestClear()
        scheduler.advanceBy(ClientCertPreferenceBarrier.CLEAR_TIMEOUT.toMillis())
        assertEquals(ClientCertPreferenceBarrierState.FAILED, coordinator.state.value)

        // Model BrowserScreen's owned recovery lease: any terminal callback
        // releases preparing; only CLEARED may authorize explicit recreation.
        var preparing = true
        var recreations = 0
        val outcomes = mutableListOf<ClientCertPreferenceClearResult>()
        fun webViewBlocked() = preparing || coordinator.state.value != ClientCertPreferenceBarrierState.IDLE
        fun retryVisible() = !preparing && coordinator.state.value == ClientCertPreferenceBarrierState.FAILED

        val recovery = coordinator.requestClear { _, result ->
            preparing = false
            outcomes += result
            if (result == ClientCertPreferenceClearResult.CLEARED &&
                coordinator.state.value == ClientCertPreferenceBarrierState.IDLE
            ) recreations++
        }
        assertTrue(webViewBlocked())
        coordinator.requestClear()
        assertFalse(preparing)
        assertEquals(listOf(ClientCertPreferenceClearResult.SUPERSEDED), outcomes)
        assertTrue(webViewBlocked())
        assertFalse(retryVisible())
        if (staleFirst) clearer.complete(initialIndex + 1)
        assertTrue(webViewBlocked())

        if (replacementSucceeds) {
            clearer.complete(initialIndex + 2)
        } else {
            scheduler.advanceBy(ClientCertPreferenceBarrier.CLEAR_TIMEOUT.toMillis())
        }
        // Both old and replacement platform callbacks can arrive late.
        clearer.complete(initialIndex)
        clearer.complete(initialIndex + 1)
        clearer.complete(initialIndex + 2)
        coordinator.cancelCallback(recovery)

        assertEquals(listOf(ClientCertPreferenceClearResult.SUPERSEDED), outcomes)
        assertFalse(preparing)
        assertEquals(0, recreations)
        assertEquals(!replacementSucceeds, webViewBlocked())
        assertEquals(!replacementSucceeds, retryVisible())
        assertEquals(0, scheduler.activeTasks())
    }

    @Test
    fun clearerExceptionFailsClosedAndCanBeRetried() {
        val results = mutableListOf<ClientCertPreferenceClearResult>()
        clearer.throwOnNext = true

        coordinator.requestClear { _, result -> results += result }

        assertEquals(listOf(ClientCertPreferenceClearResult.FAILED), results)
        assertEquals(ClientCertPreferenceBarrierState.FAILED, coordinator.state.value)
        coordinator.requestClear { _, result -> results += result }
        clearer.complete(0)
        assertEquals(
            listOf(ClientCertPreferenceClearResult.FAILED, ClientCertPreferenceClearResult.CLEARED),
            results,
        )
        assertEquals(ClientCertPreferenceBarrierState.IDLE, coordinator.state.value)
    }

    @Test
    fun synchronousPlatformCallbackIsHandledWithoutLeavingATimeoutBehind() {
        val synchronous = ClientCertPreferenceClearer { callback -> callback() }
        val local = ClientCertPreferenceCoordinator(
            clearer = synchronous,
            scheduler = scheduler,
            barrier = ClientCertPreferenceBarrier(monotonicMillis = { nowMillis }),
        )
        val results = mutableListOf<ClientCertPreferenceClearResult>()

        local.requestClear { _, result -> results += result }

        assertEquals(listOf(ClientCertPreferenceClearResult.CLEARED), results)
        assertEquals(ClientCertPreferenceBarrierState.IDLE, local.state.value)
        assertEquals(0, scheduler.activeTasks())
    }

    @Test
    fun retryForProfiledAndUnboundPortalsWaitsForSuccessfulProcessClear() {
        for (profiled in listOf(false, true)) {
            val localClearer = FakeClearer()
            val local = ClientCertPreferenceCoordinator(
                clearer = localClearer,
                scheduler = scheduler,
                barrier = ClientCertPreferenceBarrier(monotonicMillis = { nowMillis }),
            )
            local.requestClear()
            scheduler.advanceBy(ClientCertPreferenceBarrier.CLEAR_TIMEOUT.toMillis())
            var completePreparation: ((Boolean) -> Unit)? = null
            recoverClientCertPreferences(
                prepareProfileSession = if (profiled) { result -> completePreparation = result } else null,
                clearPreferences = { local.requestClear() },
                onPreparationFailure = { error("unexpected preparation failure") },
            )
            if (profiled) {
                assertEquals(ClientCertPreferenceBarrierState.FAILED, local.state.value)
                completePreparation?.invoke(true)
            }
            assertEquals(ClientCertPreferenceBarrierState.CLEARING, local.state.value)
            localClearer.complete(0)
            assertEquals(ClientCertPreferenceBarrierState.CLEARING, local.state.value)
            localClearer.complete(1)
            assertEquals(ClientCertPreferenceBarrierState.IDLE, local.state.value)
        }
    }

    @Test
    fun failedProfilePreparationCannotLiftFailedProcessBarrier() {
        coordinator.requestClear()
        scheduler.advanceBy(ClientCertPreferenceBarrier.CLEAR_TIMEOUT.toMillis())
        var failed = false
        recoverClientCertPreferences(
            prepareProfileSession = { result -> result(false) },
            clearPreferences = { error("must not clear preferences on failed preparation") },
            onPreparationFailure = { failed = true },
        )
        assertTrue(failed)
        assertEquals(ClientCertPreferenceBarrierState.FAILED, coordinator.state.value)
    }

    @Test
    fun supersededUnboundRecoveryPreservesNestedPopupUntilReplacementSettles() {
        val stack = BrowserPopupStack()
        val lease = PopupClearGeneration()
        repeat(MAX_POPUP_DEPTH) { index ->
            assertTrue(stack.push(stack.tokens.lastOrNull(), java.util.UUID(0, index.toLong() + 1)) {
                error("active popup must not be retired by a preference clear")
            })
        }
        val expected = stack.tokens
        val generation = lease.begin()
        var localPreparing = true
        recoverClientCertPreferences(
            prepareProfileSession = null,
            clearPreferences = {
                coordinator.requestClear { _, result ->
                    localPreparing = false
                    if (result == ClientCertPreferenceClearResult.CLEARED) lease.complete(generation)
                }
            },
            onPreparationFailure = { error("unbound recovery has no profile preparation") },
        )
        coordinator.requestClear()
        assertFalse(localPreparing)
        assertEquals(ClientCertPreferenceBarrierState.CLEARING, coordinator.state.value)
        assertTrue(lease.preserving)
        clearer.complete(0)
        assertTrue(lease.preserving)
        assertEquals(expected, stack.tokens)
        clearer.complete(1)
        assertEquals(ClientCertPreferenceBarrierState.IDLE, coordinator.state.value)
        assertTrue(lease.completeCurrent())
        assertFalse(lease.preserving)
        assertEquals(expected, stack.tokens)
    }

    private class FakeClearer : ClientCertPreferenceClearer {
        val callbacks = mutableListOf<() -> Unit>()
        var throwOnNext = false

        override fun clear(onCleared: () -> Unit) {
            if (throwOnNext) {
                throwOnNext = false
                error("clear unavailable")
            }
            callbacks += onCleared
        }

        fun complete(index: Int) = callbacks[index].invoke()
    }

    private data class ScheduledTask(
        val dueAt: Long,
        val action: () -> Unit,
        var cancelled: Boolean = false,
    )

    private inner class FakeScheduler(
        private val now: () -> Long,
    ) : ClientCertPreferenceTimeoutScheduler {
        private val tasks = mutableListOf<ScheduledTask>()

        override fun schedule(delayMillis: Long, action: () -> Unit): ClientCertPreferenceTimeoutHandle {
            val task = ScheduledTask(now() + delayMillis, action)
            tasks += task
            return ClientCertPreferenceTimeoutHandle { task.cancelled = true }
        }

        fun advanceBy(durationMillis: Long) {
            val target = now() + durationMillis
            while (true) {
                val next = tasks
                    .filter { !it.cancelled && it.dueAt <= target }
                    .minByOrNull(ScheduledTask::dueAt)
                    ?: break
                nowMillis = next.dueAt
                next.cancelled = true
                next.action()
            }
            nowMillis = target
        }

        fun activeTasks(): Int = tasks.count { !it.cancelled }
    }
}
