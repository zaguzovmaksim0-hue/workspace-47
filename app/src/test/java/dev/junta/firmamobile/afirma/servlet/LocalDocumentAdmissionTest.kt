package dev.junta.firmamobile.afirma.servlet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDocumentAdmissionTest {
    @Test fun unknownParametersKeepTheNativeFallbackBeforeLocalFileSelection() {
        val unsupported = AfirmaServletParseResult.Unsupported("unknown_parameter")
        val requests = listOf(
            "afirma://sign?unsupportedfixture=1",
            localRequest(false, mapOf("unsupportedfixture" to "1")),
            localRequest(true, mapOf("unsupportedfixture" to "1")),
        )
        for (raw in requests) {
            val page = SyntheticFileRequest.PAGE
            assertEquals(unsupported, AfirmaServletInvocationParser.parse(raw, page, documentRequests = true))
            assertEquals(unsupported, AfirmaServletInvocationParser.parseExternal(raw, documentRequests = true))
        }
    }

    @Test fun onlySignAndSaveCanProposeANameAndSyntaxErrorsStillFailBeforeSelection() {
        val name = mapOf("filename" to "Firma.xsig")
        val page = SyntheticFileRequest.PAGE
        val parsed = AfirmaServletInvocationParser.parse(localRequest(true, name), page, documentRequests = true)
        requireNotNull(parsed as? AfirmaServletParseResult.Accepted).invocation.use {
            assertEquals(0, it.dataSize)
            assertTrue(runCatching { it.payloadCopy() }.isFailure)
        }
        val duplicate = "afirma://sign?unsupportedfixture=1&unsupportedfixture=2"
        assertEquals(
            AfirmaServletParseResult.Invalid("duplicate_parameter"),
            AfirmaServletInvocationParser.parse(duplicate, page, documentRequests = true),
        )
        val blocked = AfirmaServletInvocationParser.parse(localRequest(false, name), page, documentRequests = true)
        assertTrue(blocked is AfirmaServletParseResult.Invalid || blocked is AfirmaServletParseResult.Unsupported)
    }

    @Test fun onlyAnInteractiveHostCanOfferLocalInputOnAnExplicitSingleSignature() {
        for (saving in listOf(false, true)) {
            val raw = localRequest(saving)
            assertTrue(AfirmaServletInvocationParser.parse(raw, SyntheticFileRequest.PAGE)
                is AfirmaServletParseResult.Unsupported)
            assertTrue(AfirmaServletInvocationParser.parseExternal(raw) is AfirmaServletParseResult.Unsupported)
            listOf(
                AfirmaServletInvocationParser.parse(raw, SyntheticFileRequest.PAGE, documentRequests = true),
                AfirmaServletInvocationParser.parseExternal(raw, documentRequests = true),
            ).forEach { parsed ->
                assertTrue(parsed.toString(), parsed is AfirmaServletParseResult.Accepted)
                (parsed as AfirmaServletParseResult.Accepted).invocation.use {
                    assertEquals("https://storage.example:9443/store", it.storageUrl.toString())
                    assertEquals(0, it.dataSize)
                    assertTrue(runCatching { it.payloadCopy() }.isFailure)
                    assertTrue(runCatching { NativeAfirmaOperation(it) }.isFailure)
                }
            }
        }
    }

    @Test fun emptyIsNotMissingAndThereIsNoSelectionForUnsupportedOrDisclosureChangingParameters() {
        val blocked = listOf(
            "dat" to "", "dat" to " ", "dat" to "https://storage.example:9443/file",
            "headless" to "true", "properties" to SyntheticFileRequest.b64("headless=true"),
            "properties" to SyntheticFileRequest.b64("precalculatedHashAlgorithm=SHA-256"),
            "properties" to SyntheticFileRequest.b64("serverUrl=https://storage.example:9443/remote"),
            "properties" to SyntheticFileRequest.b64("loadFileFilename=x"),
            "format" to "FacturaEtri", "format" to "XAdEStri", "format" to "unknown",
            "format" to null, "algorithm" to "SHA1withRSA", "algorithm" to null, "key" to null,
            "stservlet" to null, "id" to null, "aw" to "true", "sticky" to "true",
            "ver" to "4.1", "ver" to "4", "ver" to "3", "ver" to null, "v" to "2",
            "stservlet" to "https://storage.example:9443/store?other=1",
            "stservlet" to "https://storage.example:9444/store",
            "stservlet" to "https://other.example:9443/store",
        )
        for (saving in listOf(false, true)) {
            blocked.forEach { (field, value) ->
                val request = localRequest(saving, mapOf(field to value))
                val result = AfirmaServletInvocationParser.parse(request, SyntheticFileRequest.PAGE, true)
                assertTrue(field, result is AfirmaServletParseResult.Invalid ||
                    result is AfirmaServletParseResult.Unsupported)
            }
        }
        listOf(
            localRequest(false, mapOf("filename" to "x.xsig")),
            localRequest(false, mapOf("cop" to "sign")),
            localRequest(true, mapOf("cop" to "cosign")),
            localRequest(true, mapOf("filename" to "wrong.pdf")),
            localRequest(true, mapOf("format" to "AUTO", "filename" to "assume.xsig")),
        ).forEach { raw ->
            val result = AfirmaServletInvocationParser.parseExternal(raw, documentRequests = true)
            assertTrue(result is AfirmaServletParseResult.Invalid || result is AfirmaServletParseResult.Unsupported)
        }
    }
}

internal fun localRequest(saving: Boolean, fields: Map<String, String?> = emptyMap()): String {
    val kind = if (saving) emptyMap() else mapOf("op" to "sign", "cop" to null)
    val raw = SyntheticFileRequest.uri(data = null, fields = kind + fields)
    return if (saving) raw else raw.replace("afirma://signandsave?", "afirma://sign?")
}
