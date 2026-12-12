package dev.junta.firmamobile.ui.dnie

import dev.junta.firmamobile.certificate.dnie.DnieCertificateDates
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReport
import dev.junta.firmamobile.certificate.dnie.DnieFailure
import dev.junta.firmamobile.certificate.dnie.DnieLink
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DnieTapControllerTest {
    @Test fun canIsEnteredLocallyOnlyOneTagIsAcceptedAndTheRawCodeIsErased() = runTest {
        val reader = FakeTap()
        var seen: ByteArray? = null
        var reads = 0
        val control = DnieTapController(reader, this, StandardTestDispatcher(testScheduler)) { _, can ->
            reads++
            seen = can
            assertEquals(listOf(48, 49, 50, 51, 52, 53), can.map(Byte::toInt))
            sample()
        }
        control.enter(-1)
        control.enter(10)
        for (n in 0..4) control.enter(n)
        control.start()
        assertEquals(0, reader.starts)
        control.erase()
        control.enter(4)
        control.enter(5)
        control.enter(6)
        assertEquals(6, control.count)
        control.start()
        control.start()
        assertEquals(0, control.count)
        assertEquals(1, reader.starts)
        repeat(12) { reader.tap() }
        runCurrent()
        assertEquals(1, reads)
        assertEquals(1, reader.opens)
        assertEquals(1, reader.closes.get())
        assertEquals(1, reader.stops)
        assertTrue(control.screen is DnieScreen.Dates)
        assertTrue(requireNotNull(seen).all { it == 0.toByte() })
        reader.tap()
        runCurrent()
        assertEquals(1, reads)
    }

    @Test fun timeoutAndCancelRejectEveryLateCallbackWithoutConnecting() = runTest {
        for (cancel in listOf(false, true)) {
            val reader = FakeTap()
            val control = DnieTapController(reader, this, StandardTestDispatcher(testScheduler)) { _, _ ->
                error("Must not read")
            }
            repeat(6) { control.enter(it) }
            control.start()
            assertEquals(DnieScreen.Waiting, control.screen)
            if (cancel) control.close() else advanceTimeBy(31_000)
            reader.tap()
            runCurrent()
            assertEquals(0, reader.opens)
            assertEquals(1, reader.stops)
            if (cancel) assertEquals(DnieScreen.Closed, control.screen)
            else assertEquals(DnieProblem.TIMEOUT, (control.screen as DnieScreen.Problem).reason)
            control.close()
            assertEquals(1, reader.stops)
        }
    }

    @Test fun backgroundCancellationInterruptsBlockedRadioAndDiscardsLateSuccess() = runTest {
        val reader = FakeTap()
        val started = CountDownLatch(1)
        val ended = CountDownLatch(1)
        var held: ByteArray? = null
        val control = DnieTapController(reader, this, Dispatchers.IO) { _, can ->
            held = can
            started.countDown()
            check(reader.disconnected.await(4, TimeUnit.SECONDS))
            ended.countDown()
            sample()
        }
        repeat(6) { control.enter(it) }
        control.start()
        reader.tap()
        runCurrent()
        assertTrue(started.await(4, TimeUnit.SECONDS))
        control.close()
        assertTrue(ended.await(4, TimeUnit.SECONDS))
        runCurrent()
        assertTrue(requireNotNull(held).all { it == 0.toByte() })
        assertEquals(1, reader.closes.get())
        assertEquals(DnieScreen.Closed, control.screen)
        assertEquals(1, reader.stops)
    }

    @Test fun deniedDisabledAndUnavailableReadersNeverAskForACode() = runTest {
        listOf(DnieProblem.DISABLED, DnieProblem.UNAVAILABLE).forEach { problem ->
            val reader = FakeTap(problem)
            val control = DnieTapController(reader, this)
            repeat(6) { control.enter(it) }
            control.start()
            assertEquals(0, control.count)
            assertEquals(0, reader.starts)
            assertEquals(problem, (control.screen as DnieScreen.Problem).reason)
        }
    }

    @Test fun changingReaderStateAndEveryProtocolFailureAreTerminalAndNeverRearm() = runTest {
        for (failure in DnieFailure.Reason.entries) {
            val reader = FakeTap()
            val control = DnieTapController(reader, this, StandardTestDispatcher(testScheduler)) { _, _ ->
                throw DnieFailure(failure)
            }
            repeat(6) { control.enter(it) }
            control.start()
            reader.tap()
            runCurrent()
            assertTrue(control.screen is DnieScreen.Problem)
            control.start()
            reader.tap()
            runCurrent()
            assertEquals(1, reader.starts)
            assertEquals(1, reader.stops)
            assertEquals(1, reader.opens)
            assertEquals(1, reader.closes.get())
        }
        val reader = FakeTap()
        val stopped = DnieTapController(reader, this)
        repeat(6) { stopped.enter(it) }
        reader.problem = DnieProblem.DISABLED
        stopped.start()
        assertFalse(stopped.screen is DnieScreen.Waiting)
        assertEquals(0, stopped.count)
        assertEquals(0, reader.starts)
    }

    @Test fun aDriverFailureClearsTheCodeAndDoesNotExposeItsMessageOrRearm() = runTest {
        val reader = FakeTap()
        var held: ByteArray? = null
        val control = DnieTapController(reader, this, StandardTestDispatcher(testScheduler)) { _, can ->
            held = can
            throw IllegalArgumentException("Synthetic driver data")
        }
        repeat(6) { control.enter(it) }
        control.start()
        reader.tap()
        runCurrent()
        assertTrue(requireNotNull(held).all { it == 0.toByte() })
        assertEquals(DnieProblem.INVALID, (control.screen as DnieScreen.Problem).reason)
        assertEquals(1, reader.stops)
        assertEquals(1, reader.closes.get())
    }

    private fun sample(): DnieCertificateReport {
        val dates = DnieCertificateDates(Instant.EPOCH, Instant.ofEpochSecond(1000))
        return DnieCertificateReport(dates, dates)
    }

    private class FakeTap(override var problem: DnieProblem? = null) : DnieTapReader {
        var starts = 0
        var stops = 0
        var opens = 0
        val closes = AtomicInteger()
        val disconnected = CountDownLatch(1)
        private lateinit var callback: (() -> DnieLink) -> Unit

        override fun start(onTap: (() -> DnieLink) -> Unit): Boolean {
            starts++
            callback = onTap
            return true
        }

        override fun stop() { stops++ }

        fun tap() {
            callback {
                opens++
                object : DnieLink {
                    override fun transfer(command: ByteArray): ByteArray = error("No physical exchange")
                    override fun close() {
                        closes.incrementAndGet()
                        disconnected.countDown()
                    }
                }
            }
        }
    }
}
