package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaSignAndSaveTest {
    @Test fun originalSignedBytesAreSavedThenIndependentlyAuthorisedForOneReply() = runBlocking {
        val f = Fixture(this)
        f.controller.use {
            val ticket = f.start()
            assertTrue(f.flow.launch(ticket))
            assertFalse(f.flow.launch(ticket))
            f.controller.onBackground(expectedExternalReturn = true)
            assertFalse(f.flow.deliver(UUID.randomUUID(), FileChoice.Cancelled))
            assertTrue(f.flow.deliver(ticket, FileChoice.Selected(f.destination)))
            assertFalse(f.flow.deliver(ticket, FileChoice.Cancelled))
            assertEquals(0, f.destination.writes)
            assertFalse(f.flow.write(f.step<FileStep.ConfirmTarget>().token))
            f.controller.onForeground(returnStillValid = true)
            assertEquals(0, f.destination.writes)
            val target = f.step<FileStep.ConfirmTarget>()
            assertFalse(f.flow.write(ticket))
            assertTrue(f.flow.write(target.token))
            assertFalse(f.flow.write(target.token))
            val reply = f.step<FileStep.Reply>()
            assertEquals(AfirmaSaveOutcome.SAVED, reply.outcome)
            assertEquals(1, f.destination.writes)
            val verified = XsigVerifier.verify(f.destination.data(), null)
            assertEquals(XsigCryptographicStatus.VERIFIED, verified.cryptographicStatus)
            assertNull(f.wire)
            assertTrue(f.flow.reply(reply.token, send = true))
            assertFalse(f.flow.reply(reply.token, send = true))
            assertEquals(AfirmaConsentProblem.ACKNOWLEDGED, f.finished().problem)
            val fields = requireNotNull(f.wire).split('|')
            assertEquals(2, fields.size)
            val certificate = AfirmaIntermediateCipher.decode(fields[0], "12345678")
            assertArrayEquals(f.key.identity.certificate.encoded, certificate)
            val tail = AfirmaIntermediateCipher.decode(fields[1], "12345678")
            assertTrue(tail.takeLast(8).all { it == 0.toByte() })
            assertArrayEquals(f.destination.data(), tail.copyOf(tail.size - 8))
            assertEquals(1, f.sent)
            assertEquals(0, f.key.encodedReads.get())
        }
    }

    @Test fun cancelledPickerAndFailedReadbackNeverReturnTheSignedFile() = runBlocking {
        for (cancel in listOf(true, false)) {
            val f = Fixture(this)
            f.controller.use {
                val ticket = f.start()
                assertTrue(f.flow.launch(ticket))
                if (cancel) {
                    assertTrue(f.flow.deliver(ticket, FileChoice.Cancelled))
                } else {
                    f.destination.shortRead = true
                    assertTrue(f.flow.deliver(ticket, FileChoice.Selected(f.destination)))
                    assertTrue(f.flow.write(f.step<FileStep.ConfirmTarget>().token))
                }
                val reply = f.step<FileStep.Reply>()
                assertEquals(if (cancel) AfirmaSaveOutcome.CANCELLED else AfirmaSaveOutcome.FAILED, reply.outcome)
                assertNull(f.wire)
                assertTrue(f.flow.reply(reply.token, send = true))
                val terminal = f.finished()
                assertEquals(if (cancel) AfirmaConsentProblem.CANCELLED else AfirmaConsentProblem.FAILED,
                    terminal.problem)
                assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, f.flow.delivery)
                val expected = if (cancel) "CANCEL" else "SAF_05: No se ha podido guardar el fichero en disco"
                assertEquals(expected, f.wire)
                assertEquals(1, f.sent)
            }
        }
    }

    @Test fun successfulLocalSaveDoesNotAuthoriseAnyPortalResponse() = runBlocking {
        val f = Fixture(this)
        f.controller.use {
            val ticket = f.start()
            assertTrue(f.flow.launch(ticket))
            assertTrue(f.flow.deliver(ticket, FileChoice.Selected(f.destination)))
            assertTrue(f.flow.write(f.step<FileStep.ConfirmTarget>().token))
            assertTrue(f.flow.reply(f.step<FileStep.Reply>().token, send = false))
            assertEquals(AfirmaConsentProblem.NOT_SENT, f.finished().problem)
            assertEquals(1, f.destination.writes)
            assertEquals(0, f.sent)
            assertEquals(AfirmaSaveOutcome.SAVED, f.flow.outcome)
        }
    }

    @Test fun navigationOrUnownedBackgroundDiscardsPendingBytesAndLateCallbacks() = runBlocking {
        for (changeEpoch in listOf(true, false)) {
            val f = Fixture(this)
            f.controller.use {
                val ticket = f.start()
                assertTrue(f.flow.launch(ticket))
                if (changeEpoch) { f.epoch++; f.controller.tick() }
                else f.controller.onBackground(expectedExternalReturn = false)
                assertFalse(f.flow.deliver(ticket, FileChoice.Selected(f.destination)))
                assertEquals(0, f.destination.writes)
                assertEquals(0, f.sent)
                assertTrue(f.flow.step.value is FileStep.Closed)
            }
        }
    }

    private class Fixture(scope: CoroutineScope) {
        val key = nonExportableSyntheticIdentity()
        val destination = MemoryFile()
        var epoch = 11L
        var sent = 0
        var wire: String? = null
        var prompt: AfirmaConsentPrompt? = null
        val end = CompletableDeferred<AfirmaConsentPrompt>()
        val controller = AfirmaConsentController<String>(
            scope, { page, requested -> page == SyntheticFileRequest.PAGE && epoch == requested }, { key.identity },
            { true }, {
                prompt = it
                if (it?.phase == AfirmaConsentPhase.FINISHED) end.complete(it)
            }, { 1L },
        )
        private val invocation = (AfirmaServletInvocationParser.parse(
            SyntheticFileRequest.uri(), SyntheticFileRequest.PAGE, documentRequests = true,
        ) as AfirmaServletParseResult.Accepted).invocation
        val operation = NativeAfirmaOperation(invocation, AfirmaResultTransport { endpoint, session, value ->
            assertEquals("https://storage.example:9443/store", endpoint.toString())
            assertEquals("TestSession", session)
            assertEquals(AfirmaConsentPhase.SENDING, prompt?.phase)
            sent++
            wire = value
            AfirmaDeliveryResult.ACKNOWLEDGED
        }, generalClockFor(key.identity))
        val flow = requireNotNull(operation.fileTransfer)

        suspend fun start(): UUID {
            assertTrue(controller.offer(SyntheticFileRequest.PAGE, epoch, operation))
            val review = requireNotNull(prompt)
            assertTrue(review.fileTransfer === flow)
            assertFalse(checkNotNull(review.invoiceReview).sendOnConfirm)
            assertTrue(controller.confirm(review.token))
            assertFalse(controller.confirm(review.token))
            return step<FileStep.ChooseTarget>().token
        }

        suspend inline fun <reified T : FileStep> step(): T =
            withTimeout(10_000) { flow.step.first { it is T } as T }

        suspend fun finished() = withTimeout(10_000) { end.await() }
    }

    private class MemoryFile : SignedFileDestination {
        private val bytes = ByteArrayOutputStream()
        var shortRead = false
        var writes = 0
        override fun openOutput(): OutputStream { writes++; return bytes }
        override fun openReadback() = ByteArrayInputStream(if (shortRead) byteArrayOf() else data())
        fun data() = bytes.toByteArray()
    }
}
