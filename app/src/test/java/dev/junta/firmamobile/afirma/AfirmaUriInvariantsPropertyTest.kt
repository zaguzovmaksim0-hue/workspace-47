package dev.junta.firmamobile.afirma

import dev.junta.firmamobile.browser.UniversalAfirmaUriParser
import dev.junta.firmamobile.network.TrustedOrigin
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaUriInvariantsPropertyTest {
    private val legacyParser = AfirmaUriParser()
    private val universalParser = UniversalAfirmaUriParser()
    private val trustedOrigin = TrustedOrigin("https", "www.juntadeandalucia.es", 443)

    @Test
    fun crossParserPathAndDecodingConsistencyProperty() {
        val random = Random(SEED)
        repeat(ITERATIONS) { iteration ->
            val isSign = random.nextBoolean()
            val opWire = if (isSign) "sign" else "selectcert"
            val path = if (random.nextBoolean()) "" else "/"
            val expected = linkedMapOf<String, String>()
            val queryParts = mutableListOf<String>()
            if (isSign) {
                expected["algorithm"] = "SHA256withRSA"
                expected["format"] = "CAdES"
                queryParts += "${randomizeCase("algorithm", random)}=SHA256withRSA"
                queryParts += "${randomizeCase("format", random)}=CAdES"
            }
            val extraCount = random.nextInt(1, 13)
            for (index in 0 until extraCount) {
                val canonicalName = "p${index}_${randomSuffix(random)}"
                val decodedValue = randomValue(random)
                val encodedValue = encodeUriComponent(decodedValue)
                val wireName = randomizeCase(canonicalName, random)
                expected[canonicalName] = decodedValue
                queryParts += "$wireName=$encodedValue"
            }
            val rawUri = "${randomizeCase("afirma", random)}://${randomizeCase(opWire, random)}$path?" +
                queryParts.shuffled(random).joinToString("&")
            val reorderedUri = "afirma://$opWire$path?" + queryParts.reversed().joinToString("&")
            val legacy = legacyParser.parse(rawUri, trustedOrigin) as AfirmaParseResult.Success
            val universal = universalParser.parse(rawUri, trustedOrigin) as AfirmaParseResult.Success
            val reordered = universalParser.parse(reorderedUri, trustedOrigin) as AfirmaParseResult.Success
            assertEquals("seed=$SEED iter=$iteration", legacy.request, universal.request)
            assertEquals("seed=$SEED iter=$iteration", legacy.request.parameters, reordered.request.parameters)
            expected.forEach { (name, value) ->
                assertEquals("seed=$SEED iter=$iteration key=$name", value, legacy.request.singleValue(name))
            }
        }
        assertPathAndLimitEdges()
    }

    @Test
    fun bothParsersRejectMalformedUtf8AndForbiddenControlCharsConsistently() {
        val malformed = listOf(
            "afirma://selectcert?id=%ZZ",
            "afirma://selectcert?id=%A",
            "afirma://selectcert?id=%",
            "afirma://selectcert?id=%FF",
            "afirma://selectcert?id=%C0%AF",
            "afirma://selectcert?id=%ED%A0%80",
            "afirma://selectcert?%FF=ok",
        )
        malformed.forEach { uri ->
            assertBothFail(uri, AfirmaParseErrorCode.MALFORMED_ENCODING)
        }
        val invalidParams = listOf(
            "afirma://selectcert?id=a%00b",
            "afirma://selectcert?id=a%0Ab",
            "afirma://selectcert?id=a%0Db",
            "afirma://selectcert?id=a%7Fb",
            "afirma://selectcert?a=1&&b=2",
            "afirma://selectcert?&a=1",
            "afirma://selectcert?1bad=ok",
        )
        invalidParams.forEach { uri ->
            assertBothFail(uri, AfirmaParseErrorCode.INVALID_PARAMETER)
        }
        val invalidUris = listOf(
            "afirma://selectcert/other",
            "afirma://selectcert//",
            "afirma://selectcert:",
            "afirma://user@selectcert",
            "afirma://selectcert#fragment",
            "afirma://selectcert?id=a b",
            "afirma://selectcert?id=a\nb",
            "afirma://selectcert?id=<tag>",
            "afirma://selectcert?id={brace}",
            "afirma://selectcert?id=a|b",
            "afirma://selectcert?id=a\\b",
            "afirma://selectcert?id=a^b",
            "afirma://selectcert?id=a\"b",
            "afirma://selectcert?id=a`b",
            "afirma://selectcert?id=<%ZZ",
            "afirma://selectcert?id=%ZZ#frag",
        )
        invalidUris.forEach { uri ->
            assertBothFail(uri, AfirmaParseErrorCode.INVALID_URI)
        }
        val bracketLegacy = legacyParser.parse(
            "afirma://selectcert?id=a[0]",
            trustedOrigin,
        ) as AfirmaParseResult.Success
        val bracketUniversal = universalParser.parse(
            "afirma://selectcert?id=a[0]",
            trustedOrigin,
        ) as AfirmaParseResult.Success
        assertEquals(bracketLegacy.request, bracketUniversal.request)
        assertEquals("a[0]", bracketLegacy.request.singleValue("id"))
        val foldableUri = "afirma://sign?algorithm=SHA256withRSA&format=CAdES" +
            "&dat=YWJj%0D%0AZGVm&properties=a%2B1%0Ab%252B2"
        val legacy = legacyParser.parse(foldableUri, trustedOrigin) as AfirmaParseResult.Success
        val universal = universalParser.parse(foldableUri, trustedOrigin) as AfirmaParseResult.Success
        assertEquals(legacy.request, universal.request)
        assertEquals("YWJj\r\nZGVm", legacy.request.singleValue("dat"))
        assertEquals("a+1\nb%2B2", legacy.request.singleValue("properties"))
    }

    @Test
    fun afirmaRequestSnapshotIsImmutableAgainstCallerMutation() {
        val random = Random(SEED)
        repeat(64) {
            val sourceMap = linkedMapOf<String, MutableList<AfirmaParameter>>()
            val expectedMap = linkedMapOf<String, List<AfirmaParameter>>()
            val entryCount = random.nextInt(0, 8)
            for (index in 0 until entryCount) {
                val listSize = random.nextInt(0, 3)
                val sourceList = MutableList(listSize) { item ->
                    AfirmaParameter("enc_${index}_$item", "dec_${index}_$item")
                }
                sourceMap["k$index"] = sourceList
                expectedMap["k$index"] = sourceList.toList()
            }
            val request = AfirmaRequest(
                rawUri = "afirma://selectcert",
                origin = trustedOrigin,
                operation = AfirmaOperation.SELECT_CERTIFICATE,
                parameters = sourceMap,
            )
            sourceMap.values.forEach { it.add(AfirmaParameter("mutated", "mutated")) }
            sourceMap["injected"] = mutableListOf(AfirmaParameter("x", "x"))
            sourceMap.clear()

            assertEquals(expectedMap, request.parameters)
            expectedMap.forEach { (key, values) ->
                if (values.size == 1) {
                    assertEquals(values.single().decodedValue, request.singleValue(key.uppercase(Locale.ROOT)))
                } else {
                    assertNull(request.singleValue(key))
                }
            }
        }
        val frozen = AfirmaRequest(
            rawUri = "afirma://selectcert?a=1",
            origin = trustedOrigin,
            operation = AfirmaOperation.SELECT_CERTIFICATE,
            parameters = mutableMapOf("a" to mutableListOf(AfirmaParameter("1", "1"))),
        )
        @Suppress("UNCHECKED_CAST")
        val mapMutation = runCatching { (frozen.parameters as MutableMap<String, List<AfirmaParameter>>).clear() }
        @Suppress("UNCHECKED_CAST")
        val listMutation = runCatching { (frozen.parameters.getValue("a") as MutableList<AfirmaParameter>).clear() }
        assertTrue(mapMutation.exceptionOrNull() is UnsupportedOperationException)
        assertTrue(listMutation.exceptionOrNull() is UnsupportedOperationException)
    }

    private fun assertPathAndLimitEdges() {
        val max64 = (1..64).joinToString("&") { "k$it=v$it" }
        val over65 = (1..65).joinToString("&") { "k$it=v$it" }
        val legacyOk = legacyParser.parse(
            "afirma://selectcert/?$max64",
            trustedOrigin,
        ) as AfirmaParseResult.Success
        val universalOk = universalParser.parse(
            "afirma://selectcert/?$max64",
            trustedOrigin,
        ) as AfirmaParseResult.Success
        assertEquals(legacyOk.request, universalOk.request)
        assertBothFail("afirma://selectcert?$over65", AfirmaParseErrorCode.TOO_MANY_PARAMETERS)

        val wsLegacy = legacyParser.parse("afirma://websocket", trustedOrigin)
        val wsUniversal = universalParser.parse("afirma://websocket", trustedOrigin)
        assertTrue(wsLegacy is AfirmaParseResult.Success)
        assertEquals(AfirmaParseErrorCode.UNSUPPORTED_OPERATION, (wsUniversal as AfirmaParseResult.Failure).code)
    }

    private fun assertBothFail(uri: String, expectedCode: AfirmaParseErrorCode) {
        val legacy = legacyParser.parse(uri, trustedOrigin) as AfirmaParseResult.Failure
        val universal = universalParser.parse(uri, trustedOrigin) as AfirmaParseResult.Failure
        assertEquals("legacy uri=$uri", expectedCode, legacy.code)
        assertEquals("universal uri=$uri", expectedCode, universal.code)
    }

    private fun randomizeCase(text: String, random: Random): String = buildString(text.length) {
        text.forEach { ch -> append(if (random.nextBoolean()) ch.uppercaseChar() else ch.lowercaseChar()) }
    }

    private fun randomSuffix(random: Random): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789_-"
        return CharArray(random.nextInt(1, 10)) { alphabet[random.nextInt(alphabet.length)] }.concatToString()
    }

    private fun randomValue(random: Random): String {
        val tokens = listOf("a", "Z", "9", " ", "+", "ñ", "%2B", "-", "_")
        val length = random.nextInt(0, 12)
        return buildString { repeat(length) { append(tokens[random.nextInt(tokens.size)]) } }
    }

    private fun encodeUriComponent(value: String): String = buildString {
        value.forEach { ch ->
            when {
                ch == '+' -> append('+')
                ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "-_.~" -> append(ch)
                else -> ch.toString().encodeToByteArray().forEach { byte ->
                    append('%')
                    append(((byte.toInt() ushr 4) and 0xF).toString(16).uppercase(Locale.ROOT))
                    append((byte.toInt() and 0xF).toString(16).uppercase(Locale.ROOT))
                }
            }
        }
    }

    private companion object {
        const val SEED = 13001
        const val ITERATIONS = 200
    }
}
