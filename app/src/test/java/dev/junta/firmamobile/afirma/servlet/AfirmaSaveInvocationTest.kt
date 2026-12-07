package dev.junta.firmamobile.afirma.servlet

import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaSaveInvocationTest {
    @Test fun seededInlineSaveIsBoundedSanitizedAndNeverASigningOperation() = runTest {
        val random = Random(20261207)
        repeat(600) { index ->
            val bytes = random.nextBytes(random.nextInt(1, 2048))
            val ext = listOf("pdf", "txt", "bin", "zip")[random.nextInt(4)]
            val suggested = "../x\\\u0000\u202E" + "é".repeat(random.nextInt(1, 150)) + ".exe"
            val relay = index % 2 == 0
            val coded = index % 3 == 0
            val values = linkedMapOf(
                "dat" to Base64.getUrlEncoder().encodeToString(bytes),
                "filename" to suggested, "exts" to ext, "title" to "Save", "desc" to "Document",
            )
            if (relay) { values["id"] = "case_$index"; values["stservlet"] = STORAGE }
            if (coded) values["ver"] = "4.1"
            val parsed = AfirmaServletInvocationParser.parse(uri(values), PAGE)
            assertTrue(parsed.toString(), parsed is AfirmaServletParseResult.Save)
            val save = (parsed as AfirmaServletParseResult.Save).invocation
            assertFalse(PreparedAfirmaOperation::class.java.isAssignableFrom(save.javaClass))
            assertEquals(bytes.size, save.dataSize)
            val name = save.details.fileName
            assertTrue(name, name.endsWith(".$ext"))
            assertTrue(name.toByteArray().size <= 180)
            assertFalse(name.any { it in "/\\" || it.isISOControl() || it == '\u202E' })
            assertFalse(name.startsWith('.'))
            val outcome = AfirmaSaveOutcome.entries[index % AfirmaSaveOutcome.entries.size]
            if (outcome == AfirmaSaveOutcome.SAVED) {
                val taken = save.takePayload()
                assertArrayEquals(bytes, taken); taken.fill(0)
            }
            var stores = 0
            var factories = 0
            val expected = (if (coded) AfirmaSaveProtocol.CODED else AfirmaSaveProtocol.LEGACY).wire(outcome)
            val result = save.reply({
                factories++
                AfirmaResultTransport { endpoint, id, wire ->
                    stores++
                    assertEquals(URI(STORAGE), endpoint)
                    assertEquals("case_$index", id)
                    assertEquals(expected, wire)
                    AfirmaDeliveryResult.ACKNOWLEDGED
                }
            }, outcome) { true }
            assertEquals(if (relay) 1 else 0, stores)
            assertEquals(stores, factories)
            assertEquals(if (relay) AfirmaDeliveryResult.ACKNOWLEDGED else null, result)
            assertTrue(runCatching { save.takePayload() }.isFailure)
            assertTrue(runCatching { save.reply({ error("replay") }, outcome) { true } }.isFailure)
        }
    }

    @Test fun officialInlineRelayMetadataAndAliasesDoNotRequireSigning() {
        val values = mapOf("dat" to "YQ", "id" to "abc", "stservlet" to STORAGE, "key" to "12345678",
            "jvc" to "123", "appname" to "Portal", "ver" to "4.1", "op" to "save",
            "extension" to "pdf", "description" to "Document", "dlgload" to "false")
        val parsed = AfirmaServletInvocationParser.parse(uri(values), PAGE) as AfirmaServletParseResult.Save
        parsed.invocation.use {
            assertEquals("documento.pdf", it.details.fileName)
            assertEquals("Document", it.details.description)
            val data = it.takePayload()
            assertArrayEquals(byteArrayOf(97), data)
            data.fill(0)
        }
        assertTrue(AfirmaServletInvocationParser.parse(uri(values + ("exts" to "txt")), PAGE)
            is AfirmaServletParseResult.Invalid)
    }

    @Test fun exactBoundaryAndUnsupportedParametersFailClosed() {
        val max = AfirmaSaveInvocation.MAX_BYTES
        for (size in listOf(0, 1, max - 1, max, max + 1)) {
            val parsed = AfirmaServletInvocationParser.parse(
                uri(mapOf("dat" to Base64.getEncoder().encodeToString(ByteArray(size)))), PAGE)
            if (size in 1..max) (parsed as AfirmaServletParseResult.Save).invocation.close()
            else assertTrue(parsed is AfirmaServletParseResult.Invalid)
        }
        for (extra in listOf(
            mapOf("id" to "missingServlet"),
            mapOf("stservlet" to STORAGE),
            mapOf("stservlet" to "https://127.0.0.1/x", "id" to "safe"),
            mapOf("stservlet" to "$STORAGE?dat=conflict", "id" to "safe"),
            mapOf("fileid" to "remote"), mapOf("key" to "12345678"),
            mapOf("algorithm" to "SHA256withRSA"), mapOf("op" to "sign"),
            mapOf("exts" to "../exe"), mapOf("exts" to "pdf,"),
            mapOf("title" to "\u202Eevil"), mapOf("desc" to "x".repeat(513)),
            mapOf("ver" to "5"), mapOf("ver" to "1", "v" to "4"),
        )) {
            assertTrue(extra.keys.toString(), AfirmaServletInvocationParser.parse(
                uri(mapOf("dat" to "YQ") + extra), PAGE) is AfirmaServletParseResult.Invalid)
        }
        assertTrue(AfirmaServletInvocationParser.parse("afirma://save?dat=YQ&%64at=YQ", PAGE)
            is AfirmaServletParseResult.Invalid)
        assertTrue(AfirmaServletInvocationParser.parse("afirma://save?dat=YQ", "http://example.org")
            is AfirmaServletParseResult.Invalid)
        assertTrue(AfirmaServletInvocationParser.parseExternal("afirma://save?dat=YQ")
            is AfirmaServletParseResult.Unsupported)
        assertTrue(AfirmaServletInvocationParser.parse("afirma://signandsave?dat=YQ", PAGE)
            is AfirmaServletParseResult.Unsupported)
    }

    @Test fun localizedSignAndSaveFallbackIsIndependentOfWireAlgorithm() {
        for (algorithm in listOf("SHA256withRSA", "SHA384withRSA", "SHA512withRSA",
            "SHA256withECDSA", "SHA384withECDSA", "SHA512withECDSA", "NONEwithECDSA")) {
            val request = "afirma://signandsave?algorithm=$algorithm&format=CAdES&dat=YQ"
            val expected = AfirmaServletParseResult.Unsupported("signandsave_not_implemented")
            assertEquals(expected, AfirmaServletInvocationParser.parse(request, PAGE))
            assertEquals(expected, AfirmaServletInvocationParser.parseExternal(request))
        }
    }

    @Test fun staleOwnerNeverCreatesTransportAndVersionSpecificRepliesAreExact() = runTest {
        val parsed = AfirmaServletInvocationParser.parse(uri(mapOf(
            "dat" to "YQ", "id" to "x", "stservlet" to STORAGE)), PAGE) as AfirmaServletParseResult.Save
        val save = parsed.invocation
        assertEquals(AfirmaDeliveryResult.NOT_SENT,
            save.reply({ error("stale transport") }, AfirmaSaveOutcome.CANCELLED) { false })
        assertTrue(runCatching { save.takePayload() }.isFailure)
        assertEquals("OK", AfirmaSaveProtocol.LEGACY.wire(AfirmaSaveOutcome.SAVED))
        assertEquals("CANCEL", AfirmaSaveProtocol.LEGACY.wire(AfirmaSaveOutcome.CANCELLED))
        assertTrue(AfirmaSaveProtocol.LEGACY.wire(AfirmaSaveOutcome.FAILED).startsWith("SAF_05: "))
        assertTrue(AfirmaSaveProtocol.CODED.wire(AfirmaSaveOutcome.CANCELLED).startsWith("err-11:=AF500001"))
        assertTrue(AfirmaSaveProtocol.CODED.wire(AfirmaSaveOutcome.FAILED).startsWith("err-00:=AF200301"))
    }

    @Test fun executableSuffixesAreNeutralizedEverywhereAndExtensionParametersFailClosed() {
        val dangerous = listOf("apk", "dex", "sh", "jar", "exe", "bat", "cmd", "msi", "vbs",
            "js", "scr", "pif", "com", "elf", "so")
        val random = Random(651)
        for (suffix in dangerous) {
            for (key in listOf("exts", "extension")) {
                for (value in listOf(suffix, suffix.uppercase(), "pdf,$suffix")) {
                    assertTrue(AfirmaServletInvocationParser.parse(uri(mapOf("dat" to "YQ", key to value)), PAGE)
                        is AfirmaServletParseResult.Invalid)
                }
            }
            repeat(40) {
                val mixed = suffix.map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
                val stem = "é".repeat(random.nextInt(1, 200))
                for (filename in listOf("$stem.pdf.$mixed", "$stem.$mixed.pdf", "receipt.$mixed .txt")) {
                    val parsed = AfirmaServletInvocationParser.parse(uri(mapOf(
                        "dat" to "YQ", "filename" to filename, "exts" to "pdf")), PAGE)
                    (parsed as AfirmaServletParseResult.Save).invocation.use { save ->
                        val finalName = save.details.fileName
                        assertTrue(finalName, finalName.endsWith(".pdf", ignoreCase = true))
                        assertTrue(finalName.toByteArray().size <= 180)
                        assertTrue(finalName, finalName.split('.').drop(1).none { it.trim().lowercase() in dangerous })
                        assertEquals("application/pdf", save.details.mimeType)
                    }
                }
            }
        }
    }

    @Test fun mimeComesFromFinalSanitizedExtension() {
        val types = mapOf("pdf" to "application/pdf", "xml" to "application/xml", "xsig" to "application/xml",
            "txt" to "text/plain", "csig" to "application/pkcs7-signature", "p7s" to "application/pkcs7-signature",
            "p7m" to "application/pkcs7-signature", "bin" to "application/octet-stream",
            "zip" to "application/octet-stream")
        for ((extension, type) in types) {
            val details = AfirmaSaveDetails.create(PAGE, null, mapOf("filename" to "receipt.exe", "exts" to extension))
            assertTrue(details.fileName.endsWith(".$extension"))
            assertEquals(type, details.mimeType)
        }
        assertEquals("application/pdf", AfirmaSaveDetails.create(PAGE, null, mapOf("filename" to "REC.PDF")).mimeType)
        assertEquals("application/octet-stream",
            AfirmaSaveDetails.create(PAGE, null, mapOf("filename" to "receipt.unknown")).mimeType)
    }

    @Test fun foldedSaveDataIsCanonicalAndBounded() {
        val random = Random(20261207)
        for (encoder in listOf(Base64.getEncoder(), Base64.getUrlEncoder())) {
            repeat(100) {
                val data = random.nextBytes(random.nextInt(4, 1024))
                val folded = encoder.encodeToString(data).chunked(4 * random.nextInt(1, 20))
                    .joinToString(if (it % 2 == 0) "\r\n" else "\n")
                val save = (AfirmaServletInvocationParser.parse(uri(mapOf("dat" to folded)), PAGE)
                    as AfirmaServletParseResult.Save).invocation
                save.use { assertArrayEquals(data, it.takePayload()) }
            }
        }
        for (terminal in listOf("YQ==\n", "YQ==\r\n")) {
            (AfirmaServletInvocationParser.parse(uri(mapOf("dat" to terminal)), PAGE)
                as AfirmaServletParseResult.Save).invocation.use { assertEquals(1, it.dataSize) }
        }
        for (bad in listOf("AAA\nA", "\nAAAA", "AAAA\rAAAA", "AAAA\n\nAAAA",
            "AA==\nAAAA", "AAAA\r\nAA+_", "AAAA\nAB==", "AAAA\u0000AAAA", "AAAA\tAAAA", "AAAA AAAA")) {
            assertTrue(bad, AfirmaServletInvocationParser.parse(uri(mapOf("dat" to bad)), PAGE)
                is AfirmaServletParseResult.Invalid)
        }
        for (size in listOf(AfirmaSaveInvocation.MAX_BYTES, AfirmaSaveInvocation.MAX_BYTES + 1)) {
            val encoded = Base64.getEncoder().encodeToString(ByteArray(size)).chunked(76).joinToString("\r\n")
            val parsed = AfirmaServletInvocationParser.parse(uri(mapOf("dat" to encoded)), PAGE)
            if (size == AfirmaSaveInvocation.MAX_BYTES) (parsed as AfirmaServletParseResult.Save).invocation.close()
            else assertTrue(parsed is AfirmaServletParseResult.Invalid)
        }
    }

    private fun uri(values: Map<String, String>): String = "afirma://save?" + values.entries.joinToString("&") {
        "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
    }

    private companion object {
        const val PAGE = "https://portal.example/form"
        const val STORAGE = "https://storage.example/StorageService"
    }
}
