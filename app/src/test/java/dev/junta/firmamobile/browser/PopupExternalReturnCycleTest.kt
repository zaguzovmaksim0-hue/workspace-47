package dev.junta.firmamobile.browser

import java.time.Duration
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PopupExternalReturnCycleTest {
    @Test
    fun downloadAndDocumentsUiReturnSurvivesBothObserverOrdersAtEveryDepth() {
        for (depth in 1..MAX_POPUP_DEPTH) {
            for (rootFirst in listOf(true, false)) {
                val order = (0..depth).toList().let { if (rootFirst) it else it.reversed() }
                exercise(depth, order, order.reversed(), launch = true, invalidate = false)
                exercise(depth, order, order, launch = false, invalidate = false)
            }
        }
    }

    @Test
    fun seededObserverPermutationsCannotDuplicateOrTransferAnExternalReturn() {
        val random = Random(0xC0FFEE)
        repeat(300) {
            val depth = random.nextInt(1, MAX_POPUP_DEPTH + 1)
            val frames = (0..depth).toList()
            exercise(depth, frames.shuffled(random), frames.shuffled(random),
                launch = random.nextBoolean(), invalidate = random.nextBoolean())
        }
    }

    private fun exercise(
        depth: Int, stopOrder: List<Int>, startOrder: List<Int>,
        launch: Boolean, invalidate: Boolean,
    ) {
        val stack = BrowserPopupStack()
        val owners = List(depth + 1) { Any() }
        repeat(depth) { index ->
            assertTrue(stack.push(stack.tokens.lastOrNull(), UUID(0, index.toLong() + 1)) {})
        }
        val lease = BrowserExternalReturnLease<Any> { 100L }
        var owner = owners.last()
        var epoch = 41L
        val token = if (launch) lease.begin(owner, epoch) else null
        var departures = 0
        var returns = 0
        val retained = MutableList(depth + 1) { true }

        fun stop() = stack.externalReturn.onStop {
            departures++
            lease.markDeparture(owner, epoch)
        }
        fun start() = stack.externalReturn.onStart {
            returns++
            lease.consume(owner, epoch)
        }

        stopOrder.forEach { frame ->
            val decision = stop()
            retained[frame] = decision
            if (!decision && frame == 0) stack.clear()
        }
        assertEquals(1, departures)
        assertEquals(List(depth + 1) { launch }, retained)
        assertEquals(if (launch) depth else 0, stack.tokens.size)
        token?.let(lease::finish)
        if (invalidate) {
            owner = Any()
            epoch++
        }
        startOrder.forEach { frame ->
            val decision = start()
            assertEquals(launch && !invalidate, decision)
            retained[frame] = retained[frame] && decision
        }
        assertEquals(if (launch) 1 else 0, returns)
        assertEquals(List(depth + 1) { launch && !invalidate }, retained)
        // No subsequent unrelated background cycle can reuse the completed handoff.
        stopOrder.forEach { assertFalse(stop()) }
        startOrder.forEach { assertFalse(start()) }
        assertEquals(2, departures)
        assertEquals(if (launch) 1 else 0, returns)
    }

    @Test
    fun observationsDoNotRevokeTheExactOwnerAndExpiredReturnFailsClosed() {
        var now = 100L
        val owner = Any()
        val lease = BrowserExternalReturnLease<Any> { now }
        val cycle = PopupExternalReturnCycle()
        lease.begin(owner, 5)
        assertFalse(lease.matches(Any(), 5))
        assertFalse(lease.matches(owner, 6))
        assertTrue(lease.matches(owner, 5))
        assertTrue(cycle.onStop { lease.markDeparture(owner, 5) })
        now += Duration.ofMinutes(5).toNanos()
        assertFalse(cycle.onStart { lease.consume(owner, 5) })
        assertFalse(cycle.onStart { error("return was already resolved") })
    }
}
