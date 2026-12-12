package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalSelectedDocumentTest {
    @Test fun incompleteSignAndSaveStillGetsTheSpecificUnsupportedOperationResponse() = runBlocking {
        val f = Fixture(this, "Incomplete")
        f.controller.use {
            f.focus()
            assertEquals(ExternalAfirmaReceiveResult.SIGN_AND_SAVE_UNSUPPORTED,
                f.controller.receiveResult("afirma://signandsave?dat=YQ", documentRequests = true))
            assertFalse(f.controller.hasPending)
            assertEquals(0, f.keyReads)
            assertNull(f.wire)
        }
    }

    @Test fun unverifiedCallerGetsNoDeliveryUntilReviewOfTheActualChosenDocument() = runBlocking {
        val f = Fixture(this, "InputExternal")
        f.controller.use {
            val first = f.offer()
            val input = checkNotNull(first.fileInput)
            val ticket = (input.step.value as InputStep.Choose).token
            assertTrue(input.launch(ticket))
            f.depart()
            assertFalse(f.controller.documentReturnAvailable)
            assertTrue(input.deliver(ticket, OpenChoice.Selected(f.source)))
            val unowned = (input.step.value as InputStep.ConfirmRead).token
            assertFalse(input.read(unowned))
            assertTrue(f.controller.documentReturnAvailable)
            f.focus()
            assertEquals(0, f.source.opens)
            assertFalse(input.read(unowned))
            assertTrue(input.read((input.step.value as InputStep.ConfirmRead).token))
            val review = withTimeout(10_000) { checkNotNull(f.prompt.first { it?.canConfirm == true }) }
            assertEquals(1, f.source.opens)
            assertTrue(review.details.externalContext === first.details.externalContext)
            assertNull(review.details.sourceOrigin)
            assertTrue(review.selectedOnDevice)
            assertEquals("https://storage.example:9443/store", review.details.destination)
            assertNotEquals(first.token, review.token)
            assertNull(f.wire)
            assertFalse(f.controller.confirm(first.token))
            assertTrue(f.controller.confirm(review.token))
            assertEquals(AfirmaConsentProblem.ACKNOWLEDGED, f.finished().problem)
            assertEquals(2, checkNotNull(f.wire).split('|').size)
            f.dismissAndCheckReplay()
        }
    }

    @Test fun onlyExplicitCancellationReportMayUseTheReservedExternalSession() = runBlocking {
        val f = Fixture(this, "InputCancelled")
        f.controller.use {
            val input = checkNotNull(f.offer().fileInput)
            val ticket = (input.step.value as InputStep.Choose).token
            assertTrue(input.launch(ticket))
            f.depart()
            assertTrue(input.deliver(ticket, OpenChoice.Cancelled))
            val old = (input.step.value as InputStep.Stopped).token
            assertFalse(input.report(old))
            f.focus()
            assertNull(f.wire)
            assertFalse(input.report(old))
            assertTrue(input.report((input.step.value as InputStep.Stopped).token))
            assertEquals(AfirmaConsentProblem.CANCELLED, f.finished().problem)
            assertEquals("CANCEL", f.wire)
            assertEquals(0, f.keyReads)
            f.dismissAndCheckReplay()
        }
    }

    @Test fun pickerCannotExtendTheTwoMinuteExternalDeadline() = runBlocking {
        val f = Fixture(this, "InputExpired")
        f.controller.use {
            val input = checkNotNull(f.offer().fileInput)
            val ticket = (input.step.value as InputStep.Choose).token
            assertTrue(input.launch(ticket))
            f.depart()
            f.now += Duration.ofMinutes(2).toNanos()
            f.controller.tick()
            assertFalse(input.deliver(ticket, OpenChoice.Selected(f.source)))
            assertEquals(AfirmaConsentProblem.EXPIRED, f.finished().problem)
            assertEquals(0, f.keyReads)
            assertEquals(0, f.source.opens)
            assertNull(f.wire)
        }
    }

    private class Fixture(scope: CoroutineScope, session: String) {
        val raw = localRequest(false, mapOf("id" to session, "ver" to "1"))
        val key = nonExportableSyntheticIdentity()
        val source = SyntheticDocumentSource(SyntheticFacturae.invoice().encodeToByteArray())
        var keyReads = 0
        var wire: String? = null
        var now = 123L
        var eligible = true
        val lease = ExternalAfirmaOwnerLease({ eligible }, { eligible })
        val prompt = MutableStateFlow<AfirmaConsentPrompt?>(null)
        val controller = ExternalAfirmaController(
            scope, lease::valid, { keyReads++; key.identity }, { invocation ->
                nativeOperation(invocation, AfirmaResultTransport { endpoint, id, data ->
                    assertEquals(session, id)
                    assertEquals("https://storage.example:9443/store", endpoint.toString())
                    assertNull(wire)
                    wire = data
                    AfirmaDeliveryResult.ACKNOWLEDGED
                }, generalClockFor(key.identity))
            }, { prompt.value = it }, ExternalAfirmaFetchSupport(monotonicNanos = { now }),
        )

        fun offer(): AfirmaConsentPrompt {
            focus()
            assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(raw, true))
            val first = checkNotNull(prompt.value)
            assertFalse(controller.confirm(first.token))
            assertEquals(0, keyReads)
            return first
        }

        fun depart() {
            eligible = false
            assertTrue(lease.revoke())
            controller.onBackground()
        }

        fun focus() {
            eligible = true
            assertTrue(lease.acquire())
            controller.onForeground()
        }

        fun dismissAndCheckReplay() {
            controller.dismiss(checkNotNull(prompt.value).token)
            assertEquals(ExternalAfirmaReceiveResult.REVIEW_FAILED, controller.receiveResult(raw, true))
        }

        suspend fun finished() = withTimeout(10_000) {
            checkNotNull(prompt.first { it?.phase == AfirmaConsentPhase.FINISHED })
        }
    }
}
