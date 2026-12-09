package dev.junta.firmamobile.afirma

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.external.externalAfirmaMessage
import dev.junta.firmamobile.afirma.servlet.AfirmaCancellationOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult
import dev.junta.firmamobile.afirma.servlet.NativeBatchConsentReview
import dev.junta.firmamobile.afirma.servlet.NativeBatchDescriptor
import dev.junta.firmamobile.afirma.servlet.NativeBatchDisplayText
import dev.junta.firmamobile.afirma.servlet.NativeBatchItem
import dev.junta.firmamobile.signing.SigningAlgorithm
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave15AfirmaMessagesUxTest {
    @Test fun onlyTheDocumentNameIsShownNeverItsServiceAddressOrEmbeddedCredentials() {
        val examples = mapOf(
            "https://sede.example/privado/N%C3%B3mina%20A+B.pdf?ticket=secreto#pag2" to "Nómina A+B.pdf",
            """C:\Mis documentos\Resolución firmada.xsig""" to "Resolución firmada.xsig",
            "file:///documentos/Recibo.pdf" to "Recibo.pdf",
            "content://archivos.example/pedido/Acta%20definitiva.xml" to "Acta definitiva.xml",
            "https://host.pdf" to "",
            "https://sede.example/" to "",
            "https://sede.example/download.do?document=Expediente.pdf" to "",
            "https://sede.example/doc%2Fprivado.pdf" to "",
            "https://sede.example/mal%XX.pdf" to "",
            "urn:uuid:11d2da83-2206-40dc-a077-96508a1a11d2" to "",
            "data:text/plain;base64,c2VjcmV0bw==" to "",
            "Solicitud: copia 2" to "Solicitud: copia 2",
            "Expediente 24/2025" to "Expediente 24/2025",
            "  " to "",
            "11d2da83-2206-40dc-a077-96508a1a11d2" to "",
            "Resguardo.PDF?token=privado" to "Resguardo.PDF",
            "Acta.pdf [#1]" to "Acta.pdf [#1]",
            "Acta.pdf [#1]?token=privado" to "Acta.pdf [#1]",
            "https://sede.example/Acta.pdf#fragment" to "Acta.pdf",
            "Acta.pdf#fragment" to "Acta.pdf",
        )
        for ((input, expected) in examples) {
            assertEquals(input, expected, NativeBatchDisplayText.documentLabel(input, 120))
        }
    }

    @Test fun generatedLabelsPreserveTheReadableExtensionAndNeverIncludeTheTransportAddress() {
        val random = Random(1503)
        val parts = listOf("Resolución", "Ñ", "💼", " Anexo ", "Pagos", "ç")
        repeat(400) {
            val stem = List(random.nextInt(1, 120)) { parts.random(random) }.joinToString("")
            val suffix = listOf(".pdf", ".XSIG", ".xml", ".csig").random(random)
            val limit = random.nextInt(12, 121)
            val url = "https://sede.example/descargas/" + stem.replace(" ", "%20") + suffix + "?ticket=privado#doc"
            val label = NativeBatchDisplayText.documentLabel(url, limit)
            assertTrue(label.endsWith(suffix))
            assertTrue(label.codePointCount(0, label.length) <= limit)
            assertFalse(listOf("sede.example", "privado", "%20", "ticket").any { it in label })
            assertEquals(label, NativeBatchDisplayText.documentLabel(label, limit))
        }
    }

    @Test fun reviewChangesOnlyLabelsAndKeepsEvidenceOperationsAndOrdering() {
        val ids = (1..3).map { "https://portal.example/lote/$it/Acta.pdf?session=12" }
        val operations = listOf("sign", "cosign", "countersign")
        val items = operations.mapIndexed { i, op -> NativeBatchItem(ids[i], "CAdES", op, "YWJj", emptyMap()) }
        val batch = NativeBatchDescriptor(true, SigningAlgorithm.SHA256_WITH_RSA, false, items)
        val delegated = NativeBatchConsentReview.from(batch, false).documents
        assertEquals(operations, delegated.map { it.operation })
        assertEquals(listOf("Acta.pdf [#1]", "Acta.pdf [#2]", "Acta.pdf [#3]"), delegated.map { it.identifier })
        assertTrue(delegated.all { it.evidence == null })
        assertNotNull(delegated.last().counterSignScope)
        assertEquals(ids, items.map { it.id })
        assertTrue(items.all { it.dataReference == "YWJj" })
        val local = NativeBatchConsentReview.from(batch, true).documents
        assertEquals(3, local.first().evidence!!.bytes)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            local.first().evidence!!.sha256,
        )
        assertTrue(local.drop(1).all { it.evidence == null })
    }

    @Test fun identicalOperationsAndBasenamesRemainDistinctWithoutExposingSecrets() {
        val ids = listOf(
            "https://user:password@portal.example/secret-one/Acta.pdf?token=private#fragment",
            "https://portal.example/secret-two/Acta.pdf?token=other",
            "Acta.pdf [#1]",
            "https://portal.example/one/" + "💼".repeat(150) + ".pdf",
            "https://portal.example/two/" + "💼".repeat(150) + ".pdf",
        )
        val items = ids.map { NativeBatchItem(it, "CAdES", "sign", "YWJj", emptyMap()) }
        val batch = NativeBatchDescriptor(true, SigningAlgorithm.SHA256_WITH_RSA, false, items)
        val documents = NativeBatchConsentReview.from(batch, false).documents
        val labels = documents.map { it.identifier }
        assertEquals(ids.size, labels.toSet().size)
        assertEquals("Acta.pdf [#6]", labels[0])
        assertEquals("Acta.pdf [#2]", labels[1])
        assertEquals(ids[2], labels[2])
        assertTrue(labels.drop(3).all { ".pdf [#" in it })
        assertTrue(labels.all { it.codePointCount(0, it.length) <= 120 })
        assertTrue(labels.none { label ->
            listOf("password", "portal.example", "secret", "token", "private", "fragment").any { it in label }
        })
        assertTrue(documents.all { it.operation == "sign" && it.evidence == null })
        assertEquals(ids, items.map { it.id })
        assertEquals(labels, NativeBatchConsentReview.from(batch, false).documents.map { it.identifier })
    }

    @Test fun userCancellationIsNotReportedAsAReviewErrorAndLateDeliveryCannotRewriteIt() {
        val cases = mapOf(
            AfirmaDeliveryResult.ACKNOWLEDGED to AfirmaConsentProblem.CANCEL_ACKNOWLEDGED,
            AfirmaDeliveryResult.HANDED_TO_PAGE to AfirmaConsentProblem.CANCEL_HANDED_TO_PAGE,
            AfirmaDeliveryResult.REJECTED to AfirmaConsentProblem.CANCEL_REJECTED,
            AfirmaDeliveryResult.NOT_SENT to AfirmaConsentProblem.CANCEL_NOT_SENT,
            AfirmaDeliveryResult.UNCERTAIN to AfirmaConsentProblem.CANCEL_UNCERTAIN,
        )
        for ((delivery, expected) in cases) {
            for (authorized in listOf(false, true)) {
                val outcome = AfirmaCancellationOutcome()
                if (authorized) outcome.markAuthorized()
                val first = if (authorized) expected else AfirmaConsentProblem.CANCEL_NOT_SENT
                assertEquals(first, outcome.complete(delivery))
                assertEquals(first, outcome.interrupt())
                for (late in cases.keys) assertEquals(first, outcome.complete(late))
            }
        }
        assertNull(externalAfirmaMessage(ExternalAfirmaReceiveResult.OFFERED))
        assertEquals(
            R.string.wave15_afirma_review_failed,
            externalAfirmaMessage(ExternalAfirmaReceiveResult.REVIEW_FAILED),
        )
        val errors = ExternalAfirmaReceiveResult.entries - ExternalAfirmaReceiveResult.OFFERED
        assertEquals(errors.size, errors.mapNotNull(::externalAfirmaMessage).toSet().size)
    }
}
