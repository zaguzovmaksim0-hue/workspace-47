package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import java.net.URLEncoder
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignAndSaveContractTest {
    @Test fun directSingleSignatureRequiresAnInteractiveHostAndPreservesOriginAndPort() {
        val raw = SyntheticFileRequest.uri(filename = "Prueba.xsig")
        assertEquals(
            AfirmaServletParseResult.Unsupported("signandsave_not_implemented"),
            AfirmaServletInvocationParser.parse(raw, SyntheticFileRequest.PAGE),
        )
        for (result in listOf(
            AfirmaServletInvocationParser.parse(raw, SyntheticFileRequest.PAGE, documentRequests = true),
            AfirmaServletInvocationParser.parseExternal(raw, documentRequests = true),
        )) {
            assertTrue(result.toString(), result is AfirmaServletParseResult.Accepted)
            (result as AfirmaServletParseResult.Accepted).invocation.use {
                assertEquals("https://storage.example:9443/store", it.storageUrl.toString())
                assertEquals("Prueba.xsig", it.output?.fileName)
                assertEquals("application/xml", it.output?.mimeType)
                assertEquals(AfirmaServletOperation.SIGN, it.operation)
                assertNull(it.remoteOptions)
                if (it.externalContext == null) assertEquals("https://storage.example:9443", it.sourceOrigin)
                else assertNull(it.sourceOrigin)
                assertFalse(it.toString().contains("Prueba"))
                assertFalse(it.output.toString().contains("Prueba"))
            }
        }
    }

    @Test fun pinnedAutoscriptFourUpgradeIsNotTheSameAsLegacyProtocolFour() {
        listOf("3" to false, "4" to true).forEach { (script, coded) ->
            val raw = SyntheticFileRequest.uri(fields = mapOf("ver" to "4", "jvc" to script))
            val result = requireNotNull(parse(raw) as? AfirmaServletParseResult.Accepted)
            result.invocation.use { request ->
                val output = checkNotNull(request.output)
                val expected = if (coded) "err-11:=AF500001 - Operacion cancelada por el usuario" else "CANCEL"
                assertEquals(expected, output.problem(AfirmaSaveOutcome.CANCELLED))
                assertEquals(
                    if (coded) "err-00:=AF200301 - No se ha podido guardar el fichero en disco"
                    else "SAF_05: No se ha podido guardar los datos",
                    output.problem(AfirmaSaveOutcome.FAILED),
                )
                assertTrue(runCatching { output.problem(AfirmaSaveOutcome.SAVED) }.isFailure)
            }
        }
    }

    @Test fun autoFilenameIsDerivedFromTheAdmittedFormatAndNeverFromTheOriginOrSession() {
        listOf(
            Triple("AUTO", SyntheticFacturae.invoice(), "Firma.xsig"),
            Triple("XAdES", "<sample/>", "Firma.xsig"),
            Triple("CAdES", "example", "Firma.csig"),
        ).forEach { (format, data, name) ->
            val request = SyntheticFileRequest.uri(data = data, fields = mapOf("format" to format))
            val result = requireNotNull(parse(request) as? AfirmaServletParseResult.Accepted)
            result.invocation.use { assertEquals(name, it.output?.fileName) }
        }
    }

    @Test fun ambiguousDisclosureScopeAndNonLocalOperationsAreRefusedBeforeSigning() {
        val changes = listOf(
            "cop" to null, "cop" to "cosign", "cop" to "countersign", "op" to "sign",
            "key" to null, "id" to null, "stservlet" to null, "stservlet" to "https://different.example/store",
            "stservlet" to "https://storage.example:9444/store", "stservlet" to "http://storage.example:9443/store",
            "stservlet" to "https://storage.example:9443/store?context=other",
            "fileid" to "CONFIG", "rtservlet" to "https://storage.example:9443/get",
            "serverurl" to "https://storage.example:9443/pre", "format" to "FacturaEtri",
            "dat" to "", "dat" to "https://storage.example:9443/file",
            "properties" to SyntheticFileRequest.b64("headless=true"),
            "properties" to SyntheticFileRequest.b64("precalculatedHashAlgorithm=SHA-256"),
            "ver" to "4.1", "aw" to "true", "algorithm" to "SHA1withRSA",
            "jvc" to "2.5", "jvc" to "-1", "jvc" to "5", "v" to "2",
        )
        changes.forEach { (key, value) -> rejected(SyntheticFileRequest.uri(fields = mapOf(key to value))) }
        listOf(
            "a/b.xsig", ".xsig", "wrong.pdf", "../factura.xsig", "a\u202Eb.xsig", "a\u0000.xsig",
            "a\\b.xsig", " ", "a".repeat(256) + ".xsig",
        ).forEach { rejected(SyntheticFileRequest.uri(filename = it)) }
        rejected(SyntheticFileRequest.uri() + "&cop=sign")
        rejected(SyntheticFileRequest.uri() + "&filename=one.xsig&filename=two.xsig")
    }

    private fun rejected(request: String) {
        val result = parse(request)
        assertTrue(
            result.toString(),
            result is AfirmaServletParseResult.Unsupported || result is AfirmaServletParseResult.Invalid,
        )
    }

    private fun parse(raw: String) =
        AfirmaServletInvocationParser.parse(raw, SyntheticFileRequest.PAGE, documentRequests = true)
}

internal object SyntheticFileRequest {
    const val PAGE = "https://storage.example:9443/form"
    fun uri(
        filename: String? = null,
        data: String? = SyntheticFacturae.invoice(),
        fields: Map<String, String?> = emptyMap(),
    ): String {
        val values = mapOf(
            "cop" to "sign", "op" to "signandsave", "format" to "FacturaE", "filename" to filename,
            "id" to "TestSession", "key" to "12345678", "stservlet" to "https://storage.example:9443/store",
            "algorithm" to "SHA256withRSA", "ver" to "2", "dat" to data?.let(::b64),
        ) + fields
        return "afirma://signandsave?" + values.filterValues { it != null }.entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value, "UTF-8").replace("+", "%20")
        }
    }

    fun b64(value: String) = Base64.getUrlEncoder().encodeToString(value.encodeToByteArray())
}
