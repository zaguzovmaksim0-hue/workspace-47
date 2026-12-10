package dev.junta.firmamobile.afirma.servlet

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaSaveParserPropertyTest {
    @Test
    fun validInlinePayloadsRoundTripWithSeededRandomBytes() {
        val random = Random(13034)
        val versions = listOf(null, "1", "2", "3", "4", "4.1")
        val extensions = listOf("pdf", "xml", "xsig", "txt", "csig", "p7s", "p7m", "bin", "zip")

        repeat(60) { index ->
            val payload = ByteArray(1 + random.nextInt(1024)).also(random::nextBytes)
            val base64 = Base64.getEncoder().encodeToString(payload)
            val folded = when (index % 3) {
                0 -> base64
                1 -> base64.chunked(64).joinToString("\n")
                else -> base64.chunked(64).joinToString("\r\n")
            }
            val ext = extensions[random.nextInt(extensions.size)]
            val version = versions[random.nextInt(versions.size)]
            val values = linkedMapOf(
                "op" to if (random.nextBoolean()) "save" else "SAVE",
                "dat" to folded,
                "filename" to "doc_$index.$ext",
                "title" to "Receipt $index",
                "desc" to "Saved payload $index",
            )
            if (version != null) {
                values[if (random.nextBoolean()) "ver" else "v"] = version
            }
            val hasReply = random.nextBoolean()
            if (hasReply) {
                values["id"] = "sess_${index}_${random.nextInt(10_000)}"
                values["stservlet"] = STORAGE_URL
                if (random.nextBoolean()) values["key"] = "Ab12!@#$"
            }
            if (random.nextBoolean()) values["dlgload"] = if (random.nextBoolean()) "true" else "false"
            if (random.nextBoolean()) values["jvc"] = random.nextInt(1, 999_999).toString()

            val parsed = AfirmaSaveParser.parse(SOURCE_ORIGIN, values)
            assertTrue("Expected Save result at iteration $index", parsed is AfirmaServletParseResult.Save)
            val invocation = (parsed as AfirmaServletParseResult.Save).invocation
            invocation.use { save ->
                assertEquals(payload.size, save.dataSize)
                assertEquals(SOURCE_ORIGIN, save.details.sourceOrigin)
                assertEquals(if (hasReply) STORAGE_URL else null, save.details.destination)
                assertEquals("doc_$index.$ext", save.details.fileName)
                assertArrayEquals(payload, save.takePayload())
                assertThrows(IllegalStateException::class.java) { save.takePayload() }
            }
        }
    }

    @Test
    fun rejectsUnknownParametersAndConflictingOperation() {
        val dat = Base64.getEncoder().encodeToString("hello".toByteArray(StandardCharsets.UTF_8))
        listOf("unknown", "algorithm", "format", "rtservlet", "fileid").forEach { badKey ->
            val values = mapOf("dat" to dat, badKey to "value")
            assertThrows(RuntimeException::class.java) { AfirmaSaveParser.parse(SOURCE_ORIGIN, values) }
            assertEquals(
                AfirmaServletParseResult.Invalid("save_parameter_not_implemented"),
                parseSaveViaServlet(values),
            )
        }
        listOf("sign", "batch", "selectcert", "").forEach { badOp ->
            val values = mapOf("op" to badOp, "dat" to dat)
            assertThrows(RuntimeException::class.java) { AfirmaSaveParser.parse(SOURCE_ORIGIN, values) }
            assertEquals(
                AfirmaServletParseResult.Invalid("conflicting_operation"),
                parseSaveViaServlet(values),
            )
        }
    }

    @Test
    fun rejectsInvalidProtocolVersionsAndVerifiesWireFormats() {
        val dat = Base64.getEncoder().encodeToString("ver-check".toByteArray(StandardCharsets.UTF_8))
        listOf(
            mapOf("dat" to dat, "ver" to "0"),
            mapOf("dat" to dat, "v" to "5"),
            mapOf("dat" to dat, "ver" to "4.2"),
            mapOf("dat" to dat, "ver" to "4", "v" to "4.1"),
        ).forEach { values ->
            assertThrows(RuntimeException::class.java) { AfirmaSaveParser.parse(SOURCE_ORIGIN, values) }
            assertEquals(
                AfirmaServletParseResult.Invalid("save_protocol_version"),
                parseSaveViaServlet(values),
            )
        }

        assertEquals(AfirmaSaveProtocol.LEGACY, AfirmaSaveProtocol.parse(null, null))
        assertEquals(AfirmaSaveProtocol.LEGACY, AfirmaSaveProtocol.parse("4", "4"))
        assertEquals(AfirmaSaveProtocol.CODED, AfirmaSaveProtocol.parse("4.1", "4.1"))
        assertNull(AfirmaSaveProtocol.parse("3", "4"))

        assertEquals("OK", AfirmaSaveProtocol.LEGACY.wire(AfirmaSaveOutcome.SAVED))
        assertEquals("OK", AfirmaSaveProtocol.CODED.wire(AfirmaSaveOutcome.SAVED))
        assertEquals("CANCEL", AfirmaSaveProtocol.LEGACY.wire(AfirmaSaveOutcome.CANCELLED))
        assertTrue(AfirmaSaveProtocol.CODED.wire(AfirmaSaveOutcome.CANCELLED).startsWith("err-11:="))
        assertTrue(AfirmaSaveProtocol.LEGACY.wire(AfirmaSaveOutcome.FAILED).startsWith("SAF_05:"))
        assertTrue(AfirmaSaveProtocol.CODED.wire(AfirmaSaveOutcome.FAILED).startsWith("err-00:="))
    }

    @Test
    fun rejectsUnpairedOrInvalidReplyEndpointsAndSessionIds() {
        val dat = Base64.getEncoder().encodeToString("reply".toByteArray(StandardCharsets.UTF_8))
        listOf(
            mapOf("dat" to dat, "id" to "sess123"),
            mapOf("dat" to dat, "stservlet" to STORAGE_URL),
            mapOf("dat" to dat, "id" to "", "stservlet" to STORAGE_URL),
            mapOf("dat" to dat, "id" to "bad id", "stservlet" to STORAGE_URL),
            mapOf("dat" to dat, "id" to "a".repeat(129), "stservlet" to STORAGE_URL),
        ).forEach { values ->
            assertEquals(
                AfirmaServletParseResult.Invalid("invalid_save_reply"),
                parseSaveViaServlet(values),
            )
        }

        assertEquals(
            AfirmaServletParseResult.Invalid("invalid_intermediate_url"),
            parseSaveViaServlet(mapOf("dat" to dat, "id" to "ok1", "stservlet" to "http://portal.example.es/st")),
        )
        assertEquals(
            AfirmaServletParseResult.Invalid("ambiguous_intermediate_parameters"),
            parseSaveViaServlet(mapOf("dat" to dat, "id" to "ok1", "stservlet" to "$STORAGE_URL?op=put")),
        )
    }

    @Test
    fun rejectsInvalidMetadataAndRelayCipherConfigurations() {
        val dat = Base64.getEncoder().encodeToString("meta".toByteArray(StandardCharsets.UTF_8))
        val cases = listOf(
            mapOf("dat" to dat, "mcv" to "1.7") to "minimum_client_not_supported",
            mapOf("dat" to dat, "jvc" to "abc") to "invalid_client_version",
            mapOf("dat" to dat, "jvc" to "12345678901") to "invalid_client_version",
            mapOf("dat" to dat, "appname" to "x".repeat(257)) to "invalid_app_name",
            mapOf("dat" to dat, "aw" to "true") to "active_wait_not_supported",
            mapOf("dat" to dat, "dlgload" to "yes") to "invalid_boolean_metadata",
            mapOf("dat" to dat, "key" to "12345678") to "cipher_without_reply",
            mapOf("dat" to dat, "id" to "s1", "stservlet" to STORAGE_URL, "key" to "short") to "invalid_legacy_key",
            mapOf("dat" to dat, "id" to "s1", "stservlet" to STORAGE_URL, "key" to "123456789") to "invalid_legacy_key",
        )
        cases.forEach { (values, expectedCode) ->
            assertThrows(RuntimeException::class.java) { AfirmaSaveParser.parse(SOURCE_ORIGIN, values) }
            assertEquals(AfirmaServletParseResult.Invalid(expectedCode), parseSaveViaServlet(values))
        }
        assertThrows(RuntimeException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to dat, "appname" to "bad\u0007name"))
        }
        assertThrows(RuntimeException::class.java) {
            AfirmaSaveParser.parse(
                SOURCE_ORIGIN,
                mapOf("dat" to dat, "id" to "s1", "stservlet" to STORAGE_URL, "key" to "1234567\u007f"),
            )
        }
    }

    @Test
    fun rejectsBareCarriageReturnAndMalformedOrOversizedBase64() {
        assertEquals(
            AfirmaServletParseResult.Invalid("missing_save_data"),
            parseSaveViaServlet(mapOf("op" to "save")),
        )

        val validBase64 = Base64.getEncoder().encodeToString("bare-cr-payload".toByteArray(StandardCharsets.UTF_8))
        val bareCr = validBase64.substring(0, 4) + "\r" + validBase64.substring(4)
        assertEquals(
            AfirmaServletParseResult.Invalid("invalid_base64"),
            parseSaveViaServlet(mapOf("dat" to bareCr)),
        )
        assertEquals(
            AfirmaServletParseResult.Invalid("invalid_base64"),
            parseSaveViaServlet(mapOf("dat" to "!!!not-base64!!!")),
        )

        val oversized = Base64.getEncoder().encodeToString(ByteArray(AfirmaSaveInvocation.MAX_BYTES + 1))
        assertThrows(RuntimeException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to oversized))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to ""))
        }
    }

    @Test
    fun saveDetailsEnforcesExtensionRewritingMimeMappingAndAliases() {
        val dat = Base64.getEncoder().encodeToString("file-bytes".toByteArray(StandardCharsets.UTF_8))
        val rewrittenActive = AfirmaSaveParser.parse(
            SOURCE_ORIGIN,
            mapOf("dat" to dat, "filename" to "report.html", "exts" to "pdf, xml"),
        ) as AfirmaServletParseResult.Save
        rewrittenActive.invocation.use { save ->
            assertEquals("report._html.pdf", save.details.fileName)
            assertEquals("application/pdf", save.details.mimeType)
        }

        val rewrittenPlain = AfirmaSaveParser.parse(
            SOURCE_ORIGIN,
            mapOf("dat" to dat, "filename" to "report.dat", "exts" to "pdf, xml"),
        ) as AfirmaServletParseResult.Save
        rewrittenPlain.invocation.use { save ->
            assertEquals("report.pdf", save.details.fileName)
            assertEquals("application/pdf", save.details.mimeType)
        }

        val fallbackBin = AfirmaSaveParser.parse(
            SOURCE_ORIGIN,
            mapOf("dat" to dat, "filename" to "payload.exe"),
        ) as AfirmaServletParseResult.Save
        fallbackBin.invocation.use { save ->
            assertEquals("payload._exe.bin", save.details.fileName)
            assertEquals("application/octet-stream", save.details.mimeType)
        }

        assertThrows(IllegalArgumentException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to dat, "exts" to "pdf", "extension" to "pdf"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to dat, "desc" to "a", "description" to "b"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to dat, "exts" to "exe"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AfirmaSaveParser.parse(SOURCE_ORIGIN, mapOf("dat" to dat, "title" to "bad\u202Ebidi"))
        }
    }

    @Test
    fun seededMutationPropertyRejectsMalformedInputsCleanly() {
        val random = Random(13034)
        val goodDat = Base64.getEncoder().encodeToString("seed-data".toByteArray(StandardCharsets.UTF_8))
        repeat(50) { index ->
            val values = linkedMapOf("dat" to goodDat)
            when (index % 5) {
                0 -> values["extra_$index"] = "x"
                1 -> values["ver"] = "${5 + random.nextInt(50)}"
                2 -> values["dat"] = goodDat.substring(0, 4) + "\r" + goodDat.substring(4)
                3 -> values["key"] = "k".repeat(1 + random.nextInt(7))
                4 -> values["aw"] = "true"
            }
            val result = parseSaveViaServlet(values)
            assertTrue(
                "Expected Invalid or Unsupported for mutation $index, got $result",
                result is AfirmaServletParseResult.Invalid || result is AfirmaServletParseResult.Unsupported,
            )
        }
    }

    private fun parseSaveViaServlet(values: Map<String, String>): AfirmaServletParseResult {
        val query = values.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, StandardCharsets.UTF_8.name())}=" +
                URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }
        return AfirmaServletInvocationParser.parse("afirma://save?$query", PAGE_URL)
    }

    private companion object {
        const val SOURCE_ORIGIN = "https://sede.example.es"
        const val PAGE_URL = "https://sede.example.es/tramite/guardar"
        const val STORAGE_URL = "https://afirma.example.es/StorageService"
    }
}
