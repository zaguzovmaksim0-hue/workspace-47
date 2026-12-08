package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class NativeAfirmaSaveWriteTest {
    @Test fun providerFaultsNeverReportOkAndRetainTheActualSelectedName() = runTest {
        for (protocol in AfirmaSaveProtocol.entries) {
            for (fault in listOf(Fault.WRITE, Fault.FLUSH, Fault.CLOSE)) {
                val output = FaultingOutput(fault)
                val fixture = Fixture(this, output, protocol)
                fixture.start()
                advanceUntilIdle()
                val pending = checkNotNull(fixture.flow.pending)
                assertEquals(fault.name, SavePhase.FINISHED, pending.phase)
                assertEquals(AfirmaSaveOutcome.FAILED, pending.outcome)
                assertEquals(listOf(protocol.wire(AfirmaSaveOutcome.FAILED)), fixture.replies)
                assertFalse(fixture.replies.contains("OK"))
                assertEquals(SELECTED, pending.selectedName)
                assertEquals(1, fixture.opens)
                assertEquals(1, output.closes)
                assertTrue(output.size() > 0)
                assertTrue(checkNotNull(output.retained).all { it == 0.toByte() })
                assertFalse(fixture.ledger.interrupted)
                assertEquals(1, fixture.releases)
                fixture.flow.invalidate()
                assertEquals(1, fixture.releases)
            }
        }
    }

    @Test fun cancellationAfterFirstChunkDisclosesPossiblePartialOutputAndNeverRepliesOk() = runTest {
        val output = FaultingOutput(Fault.NONE)
        val fixture = Fixture(this, output, AfirmaSaveProtocol.LEGACY)
        output.afterFirstWrite = { fixture.flow.onBackground(expectedReturn = false) }
        fixture.start()
        advanceUntilIdle()
        assertEquals(1, fixture.opens)
        assertEquals(1, output.writes)
        assertEquals(1, output.closes)
        assertTrue(output.size() in 1 until PAYLOAD.size)
        assertTrue(checkNotNull(output.retained).all { it == 0.toByte() })
        assertTrue(fixture.replies.isEmpty())
        assertNull(fixture.flow.pending)
        assertTrue(fixture.ledger.interrupted)
        assertEquals(SELECTED, fixture.ledger.selectedName)
        assertEquals(1, fixture.releases)
        fixture.ledger.dismissInterrupted()
        assertNull(fixture.ledger.selectedName)
    }

    @Test fun successfulCloseIsRequiredBeforeTheOnlyOkReply() = runTest {
        val output = FaultingOutput(Fault.NONE)
        val fixture = Fixture(this, output, AfirmaSaveProtocol.CODED)
        fixture.start()
        advanceUntilIdle()
        assertArrayEquals(PAYLOAD, output.toByteArray())
        assertEquals(1, output.closes)
        assertEquals(1, output.flushes)
        assertEquals(listOf("OK"), fixture.replies)
        assertEquals(AfirmaSaveOutcome.SAVED, fixture.flow.pending!!.outcome)
        fixture.ledger.deliver(URI_SELECTED)
        advanceUntilIdle()
        assertEquals(1, fixture.opens)
        assertEquals(listOf("OK"), fixture.replies)
    }

    private enum class Fault { NONE, WRITE, FLUSH, CLOSE }

    private class FaultingOutput(private val fault: Fault) : ByteArrayOutputStream() {
        var writes = 0
        var flushes = 0
        var closes = 0
        var retained: ByteArray? = null
        var afterFirstWrite: () -> Unit = {}

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            writes++
            if (fault == Fault.WRITE && writes == 2) throw IOException("midstream provider failure")
            retained = bytes
            super.write(bytes, offset, length)
            if (writes == 1) afterFirstWrite()
        }

        override fun flush() {
            flushes++
            if (fault == Fault.FLUSH) throw IOException("provider flush failure")
        }

        override fun close() {
            closes++
            if (fault == Fault.CLOSE) throw IOException("provider close failure")
        }
    }

    private class Fixture(scope: TestScope, private val output: FaultingOutput, protocol: AfirmaSaveProtocol) {
        val ledger = SavePickerLedger(mutableStateOf(null))
        val replies = mutableListOf<String>()
        var opens = 0
        var releases = 0
        private val endpoint = URI("https://portal.example/store")
        private val request = AfirmaSaveInvocation(
            AfirmaSaveDetails.create("https://portal.example", endpoint, mapOf("filename" to "receipt.pdf")),
            "fixture", endpoint, PAYLOAD, protocol,
        )
        private val destination = object : AfirmaSaveDestination {
            override fun displayName(uri: Uri): String = SELECTED
            override fun open(uri: Uri): ByteArrayOutputStream {
                assertEquals(URI_SELECTED, uri)
                opens++
                return output
            }
        }
        val flow = NativeAfirmaSaveFlow(
            scope, destination, ledger, {}, SaveExecution({ 0L }, StandardTestDispatcher(scope.testScheduler)),
        ) { true }

        fun start() {
            assertTrue(flow.offer(request, { true }, onRelease = { releases++ }) {
                AfirmaResultTransport { _, _, result ->
                    assertEquals(1, output.closes)
                    replies += result
                    AfirmaDeliveryResult.ACKNOWLEDGED
                }
            })
            assertNotNull(flow.beginPicker(checkNotNull(flow.pending)))
            ledger.deliver(URI_SELECTED)
        }
    }

    private companion object {
        val URI_SELECTED: Uri = Uri.parse("content://fixture/selected")
        const val SELECTED = "receipt (2).pdf"
        val PAYLOAD = Random(7741).nextBytes(48 * 1024)
    }
}
