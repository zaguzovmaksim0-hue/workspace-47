package dev.junta.firmamobile.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Wave36HomeCertificateClockTest {
    @Test
    fun eventsInterruptOldDelayAndPreserveInclusiveExpiry() = clockTest { fixture, _ ->
        assertEquals(CertificateValidityStatus.NOT_YET_VALID, fixture.status)
        jump(fixture, START)
        assertEquals(CertificateValidityStatus.VALID, fixture.status)
        jump(fixture, END)
        assertEquals(CertificateValidityStatus.EXPIRING_SOON, fixture.status)
        assertEquals(0L, testScheduler.currentTime)

        // No broadcast: the freshly scheduled inclusive boundary must fire after one millisecond.
        fixture.clock = CertificateClockSnapshot(END.plusMillis(1), ZoneOffset.UTC)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(CertificateValidityStatus.EXPIRED, fixture.status)
        jump(fixture, START.minusNanos(1))
        assertEquals(CertificateValidityStatus.NOT_YET_VALID, fixture.status)
    }

    @Test
    fun seededForwardBackwardAndZoneJumpsNeedNoTimerAdvance() = clockTest { fixture, _ ->
        val random = Random(3605)
        repeat(128) {
            val seconds = random.nextLong(1, 1000)
            jump(fixture, START.minusSeconds(seconds))
            assertEquals(CertificateValidityStatus.NOT_YET_VALID, fixture.status)
            jump(fixture, END.plusSeconds(seconds))
            assertEquals(CertificateValidityStatus.EXPIRED, fixture.status)
            jump(fixture, END.minusSeconds(seconds))
            assertEquals(CertificateValidityStatus.EXPIRING_SOON, fixture.status)
            jump(fixture, START.plusSeconds(seconds))
            assertEquals(CertificateValidityStatus.VALID, fixture.status)
            val beforeMidnight = END.minusSeconds(1200 + seconds)
            jump(fixture, beforeMidnight)
            assertEquals(1L, fixture.published.last().validity(SUMMARY).daysRemaining)
            jump(fixture, beforeMidnight, ZoneOffset.ofHours(1))
            assertEquals(0L, fixture.published.last().validity(SUMMARY).daysRemaining)
            jump(fixture, beforeMidnight)
            assertEquals(1L, fixture.published.last().validity(SUMMARY).daysRemaining)
        }
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(1, fixture.subscriptions)
    }

    @Test
    fun pauseUnsubscribesAndResumeResamplesWithoutBroadcast() = clockTest { fixture, _ ->
        val old = fixture.published.last()
        fixture.lifecycle.currentState = Lifecycle.State.STARTED
        runCurrent()
        assertNull(fixture.listener)
        assertEquals(1, fixture.cleanups)
        fixture.clock = CertificateClockSnapshot(END.plusSeconds(10), ZoneOffset.UTC)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(old, fixture.published.last())
        fixture.lifecycle.currentState = Lifecycle.State.RESUMED
        runCurrent()
        assertEquals(CertificateValidityStatus.EXPIRED, fixture.status)
        assertEquals(2, fixture.subscriptions)
    }

    @Test
    fun destroyRemovesSubscriptionAndRejectsLateCallback() = clockTest { fixture, _ ->
        val lateCallback = checkNotNull(fixture.listener)
        val count = fixture.published.size
        fixture.lifecycle.currentState = Lifecycle.State.DESTROYED
        runCurrent()
        assertNull(fixture.listener)
        assertEquals(1, fixture.cleanups)
        lateCallback()
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(count, fixture.published.size)
    }

    @Test
    fun disposalWhileResumedUnsubscribesAndIgnoresLateEvents() = clockTest { fixture, job ->
        val lateCallback = checkNotNull(fixture.listener)
        val count = fixture.published.size
        job.cancelAndJoin()
        assertEquals(Lifecycle.State.RESUMED, fixture.lifecycle.currentState)
        assertNull(fixture.listener)
        assertEquals(1, fixture.cleanups)
        fixture.clock = CertificateClockSnapshot(END.plusSeconds(20), ZoneOffset.UTC)
        lateCallback()
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(count, fixture.published.size)
    }

    private fun clockTest(block: suspend TestScope.(Fixture, Job) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        val job = launch {
            observeCertificateClock(fixture.lifecycle, SUMMARY, { fixture.clock }, fixture.events) {
                fixture.published += it
            }
        }
        try {
            fixture.lifecycle.currentState = Lifecycle.State.RESUMED
            runCurrent()
            block(fixture, job)
        } finally {
            job.cancelAndJoin()
            Dispatchers.resetMain()
        }
        assertNull(fixture.listener)
        assertEquals(fixture.subscriptions, fixture.cleanups)
    }

    private fun TestScope.jump(fixture: Fixture, now: Instant, zone: ZoneOffset = ZoneOffset.UTC) {
        fixture.clock = CertificateClockSnapshot(now, zone)
        checkNotNull(fixture.listener).invoke()
        runCurrent()
        assertEquals(fixture.clock, fixture.published.last())
    }

    private class Fixture : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
        var clock = CertificateClockSnapshot(START.minusSeconds(10), ZoneOffset.UTC)
        val published = mutableListOf<CertificateClockSnapshot>()
        var listener: (() -> Unit)? = null
        var subscriptions = 0
        var cleanups = 0
        val status get() = published.last().validity(SUMMARY).status
        val events = CertificateClockEvents { callback ->
            check(listener == null)
            subscriptions++
            listener = callback
            val unsubscribe: () -> Unit = {
                check(listener === callback)
                listener = null
                cleanups++
            }
            unsubscribe
        }
    }

    private companion object {
        val START: Instant = Instant.parse("2026-10-01T12:00:00Z")
        val END: Instant = Instant.parse("2026-12-15T00:10:00Z")
        val SUMMARY = CertificateSummary("Fixture", "Fixture CA", START, END)
    }
}
