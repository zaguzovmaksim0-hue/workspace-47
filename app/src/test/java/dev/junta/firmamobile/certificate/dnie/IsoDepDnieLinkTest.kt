package dev.junta.firmamobile.certificate.dnie

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IsoDepDnieLinkTest {
    private val command = "00B09C0004".bytes()

    @Test fun connectsOnceAndDoesNotRestartAfterClose() {
        val radio = FakeRadio()
        val reader = IsoDepDnieLink(radio)
        repeat(2) { assertArrayEquals("9000".bytes(), reader.transfer(command)) }
        reader.close()
        reader.close()
        assertThrows(DnieFailure::class.java) { reader.transfer(command) }
        assertEquals(1, radio.connections)
        assertEquals(2, radio.commands)
        assertEquals(1, radio.closes)
    }

    @Test fun ioPermissionAndTagFailuresAreSanitizedAndNeverRetried() {
        for (problem in listOf(IOException("radio"), SecurityException("permission"), IllegalStateException("stale"))) {
            val radio = FakeRadio(response = { throw problem })
            val reader = IsoDepDnieLink(radio)
            val failure = assertThrows(DnieFailure::class.java) { reader.transfer(command) }
            assertNull(failure.message)
            assertNull(failure.cause)
            assertThrows(DnieFailure::class.java) { reader.transfer(command) }
            assertEquals(1, radio.commands)
            assertEquals(1, radio.closes)
        }
    }

    @Test fun oversizeFramesAndLateSuccessCannotReachTheReader() {
        val radio = FakeRadio()
        val link = IsoDepDnieLink(radio)
        assertThrows(DnieFailure::class.java) { link.transfer(ByteArray(256)) }
        assertEquals(0, radio.commands)

        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val response = "9000".bytes()
        val slow = FakeRadio(response = {
            waiting.countDown()
            check(release.await(4, TimeUnit.SECONDS))
            response
        }, onClose = release::countDown)
        val reader = IsoDepDnieLink(slow)
        val result = AtomicReference<Throwable?>()
        val worker = thread { result.set(runCatching { reader.transfer(command) }.exceptionOrNull()) }
        assertTrue(waiting.await(4, TimeUnit.SECONDS))
        reader.close()
        worker.join(4_000)
        assertTrue(result.get() is DnieFailure)
        assertTrue(response.all { it == 0.toByte() })
        assertEquals(1, slow.commands)
    }

    private class FakeRadio(
        val response: () -> ByteArray = { "9000".bytes() },
        val onClose: () -> Unit = {},
    ) : DnieRadio {
        override val limit = 255
        var connections = 0
        var commands = 0
        var closes = 0
        override fun connect() { connections++ }
        override fun exchange(data: ByteArray): ByteArray {
            commands++
            return response()
        }
        override fun close() {
            closes++
            onClose()
        }
    }
}
