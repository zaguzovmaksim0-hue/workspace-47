package dev.junta.firmamobile.afirma.servlet

import java.net.URLEncoder
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePadesVisibleRequestTest {
    @Test fun visiblePlacementIsResolvedBeforeConsentAndInvalidPlacementIsRejected() {
        val properties = listOf("signaturePage=-1", "signaturePositionOnPageLowerLeftX=10",
            "signaturePositionOnPageLowerLeftY=20", "signaturePositionOnPageUpperRightX=200",
            "signaturePositionOnPageUpperRightY=100").joinToString("\n")
        val input = nativePadesFixture()
        val accepted = parse(input, properties = properties) as AfirmaServletParseResult.Accepted
        NativeAfirmaOperation(accepted.invocation).use {
            assertEquals(1, it.details.visibleSignaturePage)
            assertEquals("10, 20, 200, 100", it.details.visibleSignaturePosition)
        }
        val wrongPage = properties.replace("signaturePage=-1", "signaturePage=2")
        assertTrue(parse(input, wrongPage) is AfirmaServletParseResult.Invalid)
        val outside = properties.replace("UpperRightX=200", "UpperRightX=301")
        assertTrue(parse(input, outside) is AfirmaServletParseResult.Invalid)
        val partial = properties.substringBeforeLast("\n")
        assertTrue(parse(input, partial) is AfirmaServletParseResult.Unsupported)
    }

    private fun parse(pdf: ByteArray, properties: String): AfirmaServletParseResult {
        val fields = mapOf("id" to "Pdf-123", "stservlet" to "https://storage.example/put",
            "format" to "PAdES", "algorithm" to "SHA256withRSA",
            "dat" to Base64.getEncoder().encodeToString(pdf),
            "properties" to Base64.getEncoder().encodeToString(properties.toByteArray()))
        val query = fields.entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value, "UTF-8").replace("+", "%20")
        }
        return AfirmaServletInvocationParser.parse("afirma://sign?$query", "https://unprofiled.example/start")
    }
}
