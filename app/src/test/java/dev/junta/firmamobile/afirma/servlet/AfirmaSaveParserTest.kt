package dev.junta.firmamobile.afirma.servlet

import java.net.URI
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaSaveParserTest {
    @Test
    fun parsesMinimalAndFullValidSavePayloadsDirectly() {
        val raw = "justificante-firmado".encodeToByteArray()
        val minimal = AfirmaSaveParser.parse(
            SOURCE,
            mapOf("dat" to Base64.getEncoder().encodeToString(raw)),
        ) as AfirmaServletParseResult.Save
        minimal.invocation.use { save ->
            assertEquals(raw.size, save.dataSize)
            assertNull(save.replySession)
            assertNull(save.replyEndpoint)
            assertEquals(SOURCE, save.details.sourceOrigin)
            assertNull(save.details.destination)
            assertEquals("documento.bin", save.details.fileName)
            val payload = save.takePayload()
            assertArrayEquals(raw, payload)
            payload.fill(0)
        }

        val cipherJson = validAesCipherJson(legacyKey = "AbCd1234")
        val full = AfirmaSaveParser.parse(
            SOURCE,
            mapOf(
                "op" to "SAVE",
                "ver" to "4.1",
                "v" to "4.1",
                "id" to "session_42-ok",
                "stservlet" to "$STORAGE?extra=1",
                "jvc" to "1234567890",
                "appname" to "Portal Regional",
                "aw" to "FALSE",
                "dlgload" to "true",
                "mcv" to "   ",
                "key" to "AbCd1234",
                "cipher" to cipherJson,
                "filename" to "recibo.pdf",
                "exts" to "pdf,txt",
                "title" to "Guardar recibo",
                "desc" to "Resguardo oficial",
                "dat" to Base64.getUrlEncoder().encodeToString(raw),
            ),
        ) as AfirmaServletParseResult.Save
        full.invocation.use { save ->
            assertEquals("session_42-ok", save.replySession)
            assertEquals(URI("$STORAGE?extra=1"), save.replyEndpoint)
            assertEquals(STORAGE, save.details.destination)
            assertEquals("recibo.pdf", save.details.fileName)
            assertEquals("application/pdf", save.details.mimeType)
            assertEquals("Guardar recibo", save.details.title)
            assertEquals("Resguardo oficial", save.details.description)
            val payload = save.takePayload()
            assertArrayEquals(raw, payload)
            payload.fill(0)
        }
    }

    @Test
    fun rejectsUnknownKeysConflictingOpProtocolAndReplyMismatch() {
        val validDat = mapOf("dat" to "YQ==")
        val invalidCases = listOf(
            validDat + ("unknown_key" to "1"),
            validDat + ("algorithm" to "SHA256withRSA"),
            validDat + ("op" to "sign"),
            validDat + ("op" to ""),
            validDat + ("ver" to "5"),
            validDat + ("v" to "0"),
            validDat + mapOf("ver" to "4", "v" to "4.1"),
            validDat + ("id" to "only_id"),
            validDat + ("stservlet" to STORAGE),
            validDat + mapOf("id" to "", "stservlet" to STORAGE),
            validDat + mapOf("id" to "bad/id", "stservlet" to STORAGE),
            validDat + mapOf("id" to "a".repeat(129), "stservlet" to STORAGE),
            validDat + mapOf("id" to "ok", "stservlet" to "http://storage.example/s"),
            validDat + mapOf("id" to "ok", "stservlet" to "https://127.0.0.1/s"),
            validDat + mapOf("id" to "ok", "stservlet" to "$STORAGE?op=put"),
            validDat + mapOf("id" to "ok", "stservlet" to "not a valid uri"),
            emptyMap(),
        )
        for (values in invalidCases) {
            assertThrows(
                "Expected rejection for keys=${values.keys}",
                RuntimeException::class.java,
            ) {
                AfirmaSaveParser.parse(SOURCE, values)
            }
        }
    }

    @Test
    fun rejectsInvalidMetadataAndRelayCipherConstraints() {
        val base = mapOf("dat" to "YQ==")
        val withReply = base + mapOf("id" to "sess1", "stservlet" to STORAGE)

        val invalidMetadata = listOf(
            base + ("mcv" to "1.6"),
            base + ("jvc" to ""),
            base + ("jvc" to "12345678901"),
            base + ("jvc" to "1.2"),
            base + ("jvc" to "-1"),
            base + ("appname" to "a".repeat(257)),
            base + ("appname" to "bad\u0000name"),
            base + ("appname" to "bad\nname"),
            base + ("aw" to "true"),
            base + ("aw" to "1"),
            base + ("dlgload" to "yes"),
            base + ("dlgload" to ""),
            base + ("key" to "12345678"),
            base + ("cipher" to validAesCipherJson()),
            withReply + ("key" to "1234567"),
            withReply + ("key" to "123456789"),
            withReply + ("key" to "1234567\t"),
            withReply + ("key" to "á2345678"),
            withReply + ("cipher" to "%%%"),
            withReply + ("cipher" to Base64.getEncoder().encodeToString("{\"algo\":\"DES\"}".toByteArray())),
            withReply + mapOf("key" to "12345678", "cipher" to validAesCipherJson(legacyKey = "87654321")),
        )
        for (values in invalidMetadata) {
            assertThrows(
                "Expected rejection for $values",
                RuntimeException::class.java,
            ) {
                AfirmaSaveParser.parse(SOURCE, values)
            }
        }
    }

    @Test
    fun enforcesBase64LineEndingsAndExactPayloadSizeBounds() {
        val max = AfirmaSaveInvocation.MAX_BYTES
        val atMax = Base64.getEncoder().encodeToString(ByteArray(max) { (it and 0xff).toByte() })
        val parsed = AfirmaSaveParser.parse(SOURCE, mapOf("dat" to atMax)) as AfirmaServletParseResult.Save
        parsed.invocation.use { save ->
            assertEquals(max, save.dataSize)
            val bytes = save.takePayload()
            assertEquals(max, bytes.size)
            bytes.fill(0)
        }

        val overMax = Base64.getEncoder().encodeToString(ByteArray(max + 1))
        val badDatValues = listOf(
            "",
            overMax,
            "YQ==\r",
            "AAAA\rBBBB",
            "AAAA\r\r\nBBBB",
            "AB==",
            "AAA\nA",
            "AAAA\tBBBB",
            "not*base64!",
        )
        for (badDat in badDatValues) {
            assertThrows(
                "Expected invalid dat rejection (len=${badDat.length})",
                RuntimeException::class.java,
            ) {
                AfirmaSaveParser.parse(SOURCE, mapOf("dat" to badDat))
            }
        }
    }

    @Test
    fun seededPropertyValidAndMalformedPayloadsPreserveInvariants() {
        val rng = Random(13011)
        val extensions = listOf("pdf", "xml", "xsig", "txt", "csig", "p7s", "p7m", "bin", "zip")
        val protocols = listOf(null, "1", "2", "3", "4", "4.1")

        repeat(200) { index ->
            val raw = rng.nextBytes(rng.nextInt(1, 2049))
            val useUrlBase64 = rng.nextBoolean()
            val encodedRaw = if (useUrlBase64) {
                Base64.getUrlEncoder().encodeToString(raw)
            } else {
                Base64.getEncoder().encodeToString(raw)
            }
            val lineBreak = if (rng.nextBoolean()) "\r\n" else "\n"
            val folded = encodedRaw.chunked(4 * rng.nextInt(1, 18)).joinToString(lineBreak)
            val ext = extensions[rng.nextInt(extensions.size)]
            val values = linkedMapOf(
                "dat" to folded,
                "filename" to "../dir\\file_$index.exe",
                "exts" to ext,
                "title" to "Doc $index",
                "desc" to "Desc $index",
            )
            val proto = protocols[rng.nextInt(protocols.size)]
            if (proto != null) values[if (rng.nextBoolean()) "ver" else "v"] = proto
            if (rng.nextBoolean()) values["op"] = if (rng.nextBoolean()) "save" else "SAVE"
            if (rng.nextBoolean()) values["jvc"] = rng.nextInt(0, 999_999).toString()
            if (rng.nextBoolean()) values["appname"] = "App_$index"
            if (rng.nextBoolean()) values["aw"] = "false"
            if (rng.nextBoolean()) values["dlgload"] = if (rng.nextBoolean()) "true" else "false"

            val hasReply = rng.nextBoolean()
            if (hasReply) {
                values["id"] = "sid_${index}_${rng.nextInt(1000, 9999)}"
                values["stservlet"] = STORAGE
                if (rng.nextBoolean()) {
                    val key = randomAsciiKey(rng)
                    values["key"] = key
                    if (rng.nextBoolean()) values["cipher"] = validAesCipherJson(legacyKey = key)
                }
            }

            val result = AfirmaSaveParser.parse(SOURCE, values) as AfirmaServletParseResult.Save
            result.invocation.use { save ->
                assertEquals("case $index", raw.size, save.dataSize)
                assertEquals(hasReply, save.replySession != null)
                assertEquals(hasReply, save.replyEndpoint != null)
                val name = save.details.fileName
                assertTrue("case $index: $name", name.endsWith(".$ext"))
                assertFalse(name.any { it == '/' || it == '\\' || it.isISOControl() })
                assertFalse(name.startsWith('.'))
                val payload = save.takePayload()
                assertArrayEquals("case $index", raw, payload)
                payload.fill(0)
            }
        }

        repeat(200) { index ->
            val values = linkedMapOf("dat" to Base64.getEncoder().encodeToString(rng.nextBytes(16)))
            when (index % 8) {
                0 -> values["bad_param_$index"] = "x"
                1 -> values["dat"] = "AAAA\rBBBB"
                2 -> values["jvc"] = "1".repeat(11 + rng.nextInt(4))
                3 -> values["appname"] = "x".repeat(257 + rng.nextInt(16))
                4 -> values["key"] = randomAsciiKey(rng)
                5 -> {
                    values["id"] = "ok_$index"
                    values["stservlet"] = STORAGE
                    values["key"] = "short"
                }
                6 -> {
                    values["ver"] = "3"
                    values["v"] = "4.1"
                }
                else -> {
                    values["id"] = "bad space $index"
                    values["stservlet"] = STORAGE
                }
            }
            val thrown = assertThrows(
                "Malformed case $index must fail closed",
                RuntimeException::class.java,
            ) {
                AfirmaSaveParser.parse(SOURCE, values)
            }
            assertEquals("Malformed case $index", "InvalidInput", thrown.javaClass.simpleName)
        }
    }

    private fun randomAsciiKey(rng: Random): String = buildString(8) {
        repeat(8) { append(rng.nextInt(0x21, 0x7e).toChar()) }
    }

    private fun jsonEscape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")

    private fun validAesCipherJson(legacyKey: String? = null): String {
        val aesKey = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val iv = Base64.getEncoder().encodeToString(ByteArray(16) { (it + 16).toByte() })
        val legField = legacyKey?.let { ",\"legDes\":\"${jsonEscape(it)}\"" }.orEmpty()
        val json = "{\"algo\":\"AES\",\"key\":\"$aesKey\",\"iv\":\"$iv\"$legField}"
        return Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
    }

    private companion object {
        const val SOURCE = "https://portal.example"
        const val STORAGE = "https://storage.example/StorageService"
    }
}
