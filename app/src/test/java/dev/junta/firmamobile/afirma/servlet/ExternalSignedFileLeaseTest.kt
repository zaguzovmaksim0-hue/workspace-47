package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalSignedFileLeaseTest {
    @Test fun returningPickerNeedsNewOwnershipAndTwoFreshDecisions() = runBlocking {
        val f = Fixture(this, "LeaseOne")
        f.controller.use {
            val ticket = f.start()
            val oldToken = f.prompt!!.token
            val oldGeneration = f.lease.generation
            f.leave()
            assertTrue(f.flow.deliver(ticket, FileChoice.Selected(f.file)))
            val target = f.waitFor<FileStep.ConfirmTarget>().token
            assertFalse(f.flow.write(target))
            f.controller.onForeground()
            assertTrue(f.controller.needsDocumentReturn)
            assertNull(f.lease.generation)
            assertEquals(0, f.file.writes)
            f.comeBack()
            assertNotEquals(oldGeneration, f.lease.generation)
            assertNotEquals(oldToken, f.prompt!!.token)
            assertFalse(f.controller.confirm(oldToken))
            assertEquals(0, f.file.writes)
            assertFalse(f.flow.write(target))
            assertTrue(f.flow.write(f.waitFor<FileStep.ConfirmTarget>().token))
            val reply = f.waitFor<FileStep.Reply>()
            assertEquals(AfirmaSaveOutcome.SAVED, reply.outcome)
            assertEquals(0, f.sent)
            f.leave()
            assertFalse(f.controller.needsDocumentReturn)
            assertFalse(f.flow.reply(reply.token, true))
            assertEquals(0, f.sent)
            assertEquals(AfirmaConsentProblem.CANCELLED, f.prompt?.problem)
            f.controller.dismiss(f.prompt!!.token)
            f.comeBack()
            assertEquals(ExternalAfirmaReceiveResult.REVIEW_FAILED, f.controller.receiveResult(f.raw, true))
        }
    }

    @Test fun expiryIdentityLossAndLateResultCannotReactivateParkedOperations() = runBlocking {
        listOf("Expired", "Locked", "Replaced").forEach { scenario ->
            val f = Fixture(this, "Lease$scenario")
            f.controller.use {
                val ticket = f.start()
                f.leave()
                when (scenario) {
                    "Expired" -> f.now += Duration.ofMinutes(2).toNanos()
                    "Locked" -> f.identity = null
                    "Replaced" -> f.controller.dismiss(f.prompt!!.token)
                }
                f.comeBack()
                assertFalse(f.flow.deliver(ticket, FileChoice.Selected(f.file)))
                assertEquals(0, f.sent)
                assertEquals(0, f.file.writes)
                assertFalse(f.controller.needsDocumentReturn)
                if (scenario == "Expired") assertEquals(AfirmaConsentProblem.EXPIRED, f.prompt?.problem)
            }
        }
    }

    @Test fun randomUnrelatedAndRepeatedCallbackTokensCannotAdvanceTheRequest() = runBlocking {
        val f = Fixture(this, "LeaseRandom")
        f.controller.use {
            val token = f.start()
            val random = java.util.Random(4703)
            repeat(512) {
                val stale = UUID(random.nextLong(), random.nextLong())
                assertFalse(f.flow.deliver(stale, FileChoice.Selected(f.file)))
                assertFalse(f.flow.write(stale))
                assertFalse(f.flow.reply(stale, true))
            }
            assertTrue(f.flow.deliver(token, FileChoice.Cancelled))
            val reply = f.waitFor<FileStep.Reply>()
            assertFalse(f.flow.deliver(token, FileChoice.Selected(f.file)))
            assertTrue(f.flow.reply(reply.token, false))
            assertEquals(0, f.file.writes)
            assertEquals(0, f.sent)
        }
    }

    private class Fixture(scope: CoroutineScope, session: String) {
        val key = nonExportableSyntheticIdentity()
        var identity: dev.junta.firmamobile.certificate.UnlockedIdentity? = key.identity
        val raw = SyntheticFileRequest.uri(fields = mapOf("id" to session))
        val file = File()
        var sent = 0
        var now = 123L
        var focused = true
        val lease = ExternalAfirmaOwnerLease({ focused }, { focused })
        var prompt: AfirmaConsentPrompt? = null
        lateinit var flow: AfirmaFileTransfer

        val controller = ExternalAfirmaController(
            scope, lease::valid, { identity }, { invocation ->
                NativeAfirmaOperation(invocation, AfirmaResultTransport { _, _, _ ->
                    sent++
                    AfirmaDeliveryResult.ACKNOWLEDGED
                }, generalClockFor(key.identity))
            }, { prompt = it },
            fetchSupport = ExternalAfirmaFetchSupport(monotonicNanos = { now }),
        )

        suspend fun start(): UUID {
            comeBack()
            assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(raw, documentRequests = true))
            assertNull(prompt!!.details.sourceOrigin)
            assertEquals("https://storage.example:9443/store", prompt!!.details.destination)
            flow = requireNotNull(prompt?.fileTransfer)
            assertTrue(controller.confirm(prompt!!.token))
            return waitFor<FileStep.ChooseTarget>().token.also { assertTrue(flow.launch(it)) }
        }

        fun leave() {
            focused = false
            assertTrue(lease.revoke())
            controller.onBackground()
        }

        fun comeBack() {
            focused = true
            assertTrue(lease.acquire())
            controller.onForeground()
        }

        suspend inline fun <reified T : FileStep> waitFor(): T =
            withTimeout(10_000) { flow.step.first { it is T } as T }
    }

    private class File : SignedFileDestination {
        private val bytes = ByteArrayOutputStream()
        var writes = 0
        override fun openOutput() = bytes.also { writes++ }
        override fun openReadback() = ByteArrayInputStream(bytes.toByteArray())
    }
}
