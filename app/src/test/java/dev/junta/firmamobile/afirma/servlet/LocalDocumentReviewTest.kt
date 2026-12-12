package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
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

class LocalDocumentReviewTest {
    @Test fun localSignRequiresARealReviewOfTheSelectedBytesAndNeverReturnsAProviderName() = runBlocking {
        val f = Fixture(this, saving = false)
        f.controller.use {
            val review = f.readInvoice()
            assertNull(review.fileTransfer)
            assertTrue(checkNotNull(review.invoiceReview).sendOnConfirm)
            assertTrue(f.controller.confirm(review.token))
            assertEquals(AfirmaConsentProblem.ACKNOWLEDGED, f.finished().problem)
            val fields = checkNotNull(f.wire).split('|')
            assertEquals(2, fields.size)
            val decoded = AfirmaIntermediateCipher.decode(fields.last(), "12345678")
            val xml = decoded.copyOf(decoded.size - 8)
            assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(xml, null).cryptographicStatus)
            assertFalse(xml.decodeToString().contains("input-provider"))
        }
    }

    @Test fun selectedInvoiceCanBeSignedSavedVerifiedAndKeptLocalWithNoFormReplay() = runBlocking {
        val f = Fixture(this, saving = true)
        f.controller.use {
            val review = f.readInvoice()
            val output = checkNotNull(review.fileTransfer)
            assertFalse(checkNotNull(review.invoiceReview).sendOnConfirm)
            assertEquals("Firma.xsig", output.output.fileName)
            assertTrue(f.controller.confirm(review.token))
            val ticket = withTimeout(10_000) { output.step.first { it is FileStep.ChooseTarget } }
            assertTrue(output.launch((ticket as FileStep.ChooseTarget).token))
            f.controller.onBackground(true)
            val bytes = ByteArrayOutputStream()
            val target = object : SignedFileDestination {
                override fun openOutput() = bytes
                override fun openReadback() = ByteArrayInputStream(bytes.toByteArray())
            }
            assertTrue(output.deliver(ticket.token, FileChoice.Selected(target)))
            f.controller.onForeground(true)
            assertEquals(0, bytes.size())
            assertTrue(output.write((output.step.value as FileStep.ConfirmTarget).token))
            val reply = withTimeout(10_000) { output.step.first { it is FileStep.Reply } } as FileStep.Reply
            assertEquals(AfirmaSaveOutcome.SAVED, reply.outcome)
            assertEquals(XsigCryptographicStatus.VERIFIED,
                XsigVerifier.verify(bytes.toByteArray(), null).cryptographicStatus)
            assertTrue(output.reply(reply.token, send = false))
            assertEquals(AfirmaConsentProblem.NOT_SENT, f.finished().problem)
            assertNull(f.wire)
        }
    }

    @Test fun cancellationAndReadFailureRequireTheirOwnOneShotReplyWithoutAnyKeyLookup() = runBlocking {
        for (cancel in listOf(true, false)) {
            val f = Fixture(this, saving = cancel)
            f.controller.use {
                val ticket = f.pick()
                if (cancel) {
                    assertTrue(f.input.deliver(ticket, OpenChoice.Cancelled))
                } else {
                    val source = SyntheticDocumentSource(byteArrayOf(1), declared = 3L)
                    assertTrue(f.input.deliver(ticket, OpenChoice.Selected(source)))
                    assertTrue(f.input.read((f.input.step.value as InputStep.ConfirmRead).token))
                }
                val stopped = f.stopped()
                assertNull(f.wire)
                assertFalse(f.input.report(ticket))
                assertTrue(f.input.report(stopped.token))
                assertFalse(f.input.report(stopped.token))
                assertEquals(if (cancel) AfirmaConsentProblem.CANCELLED else AfirmaConsentProblem.FAILED,
                    f.finished().problem)
                assertEquals(if (cancel) "CANCEL" else "SAF_00: No se han podido leer los datos a firmar", f.wire)
                assertEquals(0, f.identityReads)
            }
        }
    }

    @Test fun malformedOrWrongFormatSelectionIsNeverReclassifiedOrSent() = runBlocking {
        val f = Fixture(this, saving = true)
        f.controller.use {
            val ticket = f.pick()
            val xml = SyntheticDocumentSource("<invoice/>".encodeToByteArray())
            assertTrue(f.input.deliver(ticket, OpenChoice.Selected(xml)))
            assertTrue(f.input.read((f.input.step.value as InputStep.ConfirmRead).token))
            val stopped = f.stopped()
            assertEquals(LocalInputProblem.NOT_SUPPORTED, stopped.reason)
            assertFalse(f.input.report(stopped.token))
            assertNull(f.wire)
            assertEquals(0, f.identityReads)
            assertTrue(xml.buffer!!.all { it == 0.toByte() })
        }
    }

    @Test fun pageOrEpochLossAndLatePickerResultNeverReadOrUpload() = runBlocking {
        for (arrivalFirst in listOf(true, false)) {
            val f = Fixture(this, saving = false)
            f.controller.use {
                val ticket = f.pick()
                f.controller.onBackground(true)
                if (arrivalFirst) assertTrue(f.input.deliver(ticket, OpenChoice.Selected(f.file)))
                f.epoch++
                f.controller.onForeground(true)
                assertFalse(f.input.deliver(ticket, OpenChoice.Selected(f.file)))
                assertEquals(InputStep.Closed, f.input.step.value)
                assertEquals(AfirmaConsentProblem.EXPIRED, f.finished().problem)
                assertEquals(0, f.file.opens)
                assertEquals(0, f.identityReads)
                assertNull(f.wire)
            }
        }
    }

    private class Fixture(scope: CoroutineScope, saving: Boolean) {
        val xml = SyntheticFacturae.invoice().encodeToByteArray()
        val file = SyntheticDocumentSource(xml)
        val key = nonExportableSyntheticIdentity()
        var epoch = 41L
        var identityReads = 0
        var wire: String? = null
        val prompt = MutableStateFlow<AfirmaConsentPrompt?>(null)
        val controller = AfirmaConsentController<String>(
            scope, { page, current -> page == SyntheticFileRequest.PAGE && current == epoch },
            { identityReads++; key.identity }, { true }, { prompt.value = it }, { 1L },
        )
        val input: AfirmaFileInput
        init {
            val result = AfirmaServletInvocationParser.parse(localRequest(saving), SyntheticFileRequest.PAGE, true)
            val request = (result as AfirmaServletParseResult.Accepted).invocation
            val operation = nativeOperation(request, AfirmaResultTransport { endpoint, session, stored ->
                assertEquals("https://storage.example:9443/store", endpoint.toString())
                assertEquals("TestSession", session)
                assertNull(wire)
                wire = stored
                AfirmaDeliveryResult.ACKNOWLEDGED
            }, generalClockFor(key.identity))
            assertTrue(controller.offer(SyntheticFileRequest.PAGE, epoch, operation))
            input = checkNotNull(prompt.value?.fileInput)
        }

        fun pick(): UUID {
            val pending = checkNotNull(prompt.value)
            assertFalse(pending.canConfirm)
            assertFalse(pending.selectedOnDevice)
            assertFalse(controller.confirm(pending.token))
            assertFalse(controller.requestCancellation(pending.token))
            assertNull(pending.details.payloadSha256)
            assertNull(pending.certificateOwner)
            val token = (input.step.value as InputStep.Choose).token
            assertFalse(input.launch(UUID.randomUUID()))
            assertTrue(input.launch(token))
            assertFalse(input.launch(token))
            return token
        }

        suspend fun readInvoice(): AfirmaConsentPrompt {
            val initial = checkNotNull(prompt.value)
            val ticket = pick()
            controller.onBackground(true)
            assertTrue(input.deliver(ticket, OpenChoice.Selected(file)))
            val read = (input.step.value as InputStep.ConfirmRead).token
            assertFalse(input.read(read))
            assertFalse(input.deliver(ticket, OpenChoice.Cancelled))
            controller.onForeground(true)
            assertEquals(0, file.opens)
            assertEquals(0, identityReads)
            assertFalse(input.read(ticket))
            assertFalse(input.read(read))
            assertTrue(input.read((input.step.value as InputStep.ConfirmRead).token))
            assertFalse(input.read(read))
            val review = withTimeout(10_000) { checkNotNull(prompt.first { it?.canConfirm == true }) }
            assertNotEquals(initial.token, review.token)
            assertFalse(controller.confirm(initial.token))
            assertNull(review.fileInput)
            assertTrue(review.selectedOnDevice)
            assertEquals(1, file.opens)
            assertTrue(file.buffer!!.all { it == 0.toByte() })
            assertEquals(xml.size, review.details.payloadBytes)
            val digest = MessageDigest.getInstance("SHA-256").digest(xml).joinToString("") { "%02x".format(it) }
            assertEquals(digest, review.details.payloadSha256)
            assertEquals("SYNSELL01", review.invoiceReview?.invoice?.seller?.taxId)
            assertNull(wire)
            return review
        }

        suspend fun stopped() = withTimeout(10_000) {
            input.step.first { it is InputStep.Stopped } as InputStep.Stopped
        }

        suspend fun finished() = withTimeout(10_000) {
            checkNotNull(prompt.first { it?.phase == AfirmaConsentPhase.FINISHED })
        }
    }
}
