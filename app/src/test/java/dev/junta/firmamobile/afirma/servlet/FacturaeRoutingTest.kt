package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FacturaeRoutingTest {
    @Test fun autoAndExplicitFormatsUseTheInvoiceProfileOnlyForSupportedData() {
        for (version in SyntheticFacturae.schemas.keys) {
            val xml = SyntheticFacturae.invoice(version)
            assertEquals("FacturaE", AutoFirmaFormatResolver.resolve(xml.encodeToByteArray()).label)
            for (format in listOf("AUTO", "FacturaE", "Factura-e")) {
                val raw = uri(format, xml)
                for (parsed in listOf(parse(raw), AfirmaServletInvocationParser.parseExternal(raw))) {
                    assertTrue(parsed.toString(), parsed is AfirmaServletParseResult.Accepted)
                    val invocation = (parsed as AfirmaServletParseResult.Accepted).invocation
                    NativeAfirmaOperation(invocation).use { op ->
                        assertEquals("Facturae · XAdES-EPES 3.1", op.details.format)
                        assertEquals("SYNSELL01", op.invoiceReview?.invoice?.seller?.taxId)
                        assertEquals(FacturaeRole.ISSUER, op.invoiceReview?.role)
                        assertFalse(op.details.toString().contains("SYN"))
                        assertFalse(invocation.toString().contains("SYN"))
                    }
                }
            }
        }
    }

    @Test fun reviewIsTransientAndExactlyOneAuthorisedSyntheticReplyVerifies() = runBlocking {
        val parsed = parse(uri("FacturaE", properties = "signerClaimedRoles=tercero"))
        val invocation = (parsed as AfirmaServletParseResult.Accepted).invocation
        val key = nonExportableSyntheticIdentity()
        val finished = CompletableDeferred<AfirmaConsentPrompt>()
        var prompt: AfirmaConsentPrompt? = null
        var requests = 0
        val transport = AfirmaResultTransport { endpoint, _, wire ->
            requests++
            assertEquals(AfirmaConsentPhase.SENDING, prompt?.phase)
            assertEquals("https://storage.example/store", endpoint.toString())
            assertNull(prompt?.invoiceReview)
            val parts = wire.split('|')
            assertEquals(2, parts.size)
            val certificate = AfirmaIntermediateCipher.decode(parts.first(), invocation.key)
            // AutoScript decipherDES removes an additional eight zero bytes from the final field.
            val last = AfirmaIntermediateCipher.decode(parts.last(), invocation.key)
            val xml = try {
                assertTrue(last.takeLast(8).all { it == 0.toByte() })
                last.copyOf(last.size - 8)
            } finally {
                last.fill(0)
            }
            try {
                assertArrayEquals(key.identity.certificate.encoded, certificate)
                assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(xml, null).cryptographicStatus)
            } finally {
                certificate.fill(0)
                xml.fill(0)
            }
            AfirmaDeliveryResult.ACKNOWLEDGED
        }
        val operation = NativeAfirmaOperation(invocation, transport, generalClockFor(key.identity))
        val controller = AfirmaConsentController<String>(
            this, { owner, epoch -> owner == "test" && epoch == 7L }, { key.identity }, { true }, {
                prompt = it
                if (it?.phase == AfirmaConsentPhase.FINISHED) finished.complete(it)
            }, { 1L },
        )
        controller.use {
            assertTrue(controller.offer("test", 7L, operation))
            val review = requireNotNull(prompt)
            assertEquals(FacturaeRole.THIRD, review.invoiceReview?.role)
            assertFalse(review.toString().contains("SYNSELL"))
            assertEquals(0, requests)
            assertTrue(controller.confirm(review.token))
            assertFalse(controller.confirm(review.token))
            val complete = withTimeout(10_000) { finished.await() }
            assertEquals(AfirmaConsentProblem.ACKNOWLEDGED, complete.problem)
            assertNull(complete.invoiceReview)
            assertNull(operation.invoiceReview)
            assertEquals(1, requests)
            assertEquals(0, key.encodedReads.get())
        }
    }

    @Test fun noDowngradeFromInvalidInvoiceOrTriphasicOperation() {
        val transport = mapOf("serverurl" to "https://storage.example/pre")
        val invoice = SyntheticFacturae.invoice()
        listOf(
            uri("FacturaE", "<xml/>"),
            uri("FacturaE", invoice.replace(">EM<", ">RE<")),
            uri("FacturaEtri", extra = transport),
            uri("FacturaE triphase", extra = transport),
            uri("FacturaE", extra = transport),
            uri("AUTO", extra = transport),
            uri("FacturaE").replace("://sign?", "://cosign?"),
            uri("AUTO").replace("://sign?", "://countersign?"),
            uri("FacturaE", extra = mapOf("algorithm" to "SHA1withRSA")),
            uri("FacturaE", properties = "signerClaimedRoles=not-a-role"),
            uri("FacturaE", properties = "signerClaimedRoles=emisor|tercero"),
            uri("FacturaE", properties = "format=XAdES Detached"),
            uri("FacturaE", properties = "policyIdentifier=unrecognized"),
            uri("FacturaE", properties = "policyIdentifierHash=unbound"),
            uri("FacturaE", properties = "precalculatedHashAlgorithm=SHA-256"),
            uri("FacturaE", properties = "expPolicy=FirmaAGE"),
        ).forEach { raw ->
            val result = parse(raw)
            assertTrue(
                result.toString(),
                result is AfirmaServletParseResult.Unsupported || result is AfirmaServletParseResult.Invalid,
            )
        }
    }

    private fun parse(raw: String) = AfirmaServletInvocationParser.parse(raw, "https://storage.example/form")

    private fun uri(
        format: String,
        data: String = SyntheticFacturae.invoice(),
        properties: String = "",
        extra: Map<String, String> = emptyMap(),
    ): String {
        val fields = mapOf(
            "id" to "SyntheticInvoice", "key" to "12345678", "format" to format, "algorithm" to "SHA256withRSA",
            "stservlet" to "https://storage.example/store", "dat" to b64(data), "properties" to b64(properties),
        ) + extra
        return "afirma://sign?" + fields.entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
    }

    private fun b64(value: String) = Base64.getUrlEncoder().encodeToString(value.encodeToByteArray())
}
