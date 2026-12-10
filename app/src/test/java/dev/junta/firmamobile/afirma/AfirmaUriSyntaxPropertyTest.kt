package dev.junta.firmamobile.afirma

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaUriSyntaxPropertyTest {
    @Test
    fun percentEncodingRoundTripDeterminismAndCanonicalReencodeProperty() {
        val random = Random(SEED)
        val allOps = AfirmaOperation.entries.toSet()
        repeat(ITERATIONS) { iteration ->
            val op = AfirmaOperation.entries[random.nextInt(AfirmaOperation.entries.size)]
            val path = if (random.nextBoolean()) "" else "/"
            val expected = linkedMapOf<String, MutableList<AfirmaParameter>>()
            val segments = mutableListOf<String>()
            if (op == AfirmaOperation.SIGN) {
                segments += "${randomCase("algorithm", random)}=SHA256withRSA"
                segments += "${randomCase("format", random)}=CAdES"
                expected["algorithm"] = mutableListOf(AfirmaParameter("SHA256withRSA", "SHA256withRSA"))
                expected["format"] = mutableListOf(AfirmaParameter("CAdES", "CAdES"))
            }
            val paramCount = random.nextInt(0, 10)
            repeat(paramCount) { idx ->
                val name = "p${idx % 4}_k"
                val decoded = randomValue(random)
                val encoded = percentEncode(decoded, random)
                val wireName = if (random.nextBoolean()) randomCase(name, random) else percentEncode(name, random)
                segments += "$wireName=$encoded"
                expected.getOrPut(name) { mutableListOf() } += AfirmaParameter(encoded, decoded)
            }
            val uri = "${randomCase("afirma", random)}://${randomCase(op.wireName, random)}$path?" +
                segments.joinToString("&")
            val first = AfirmaUriSyntax.parse(uri, allOps) as AfirmaUriSyntax.Result.Success
            val second = AfirmaUriSyntax.parse(uri, allOps) as AfirmaUriSyntax.Result.Success
            assertEquals("seed=$SEED iter=$iteration determinism", first, second)
            assertEquals("seed=$SEED iter=$iteration op", op, first.operation)
            assertEquals("seed=$SEED iter=$iteration params", expected, first.parameters)

            val canonicalQuery = first.parameters.entries.flatMap { (key, values) ->
                values.map { "$key=${percentEncode(it.decodedValue, Random(0))}" }
            }.joinToString("&")
            val canonicalUri = "afirma://${first.operation.wireName}" +
                if (canonicalQuery.isEmpty()) "" else "?$canonicalQuery"
            val reparsed = AfirmaUriSyntax.parse(canonicalUri, allOps) as AfirmaUriSyntax.Result.Success
            assertEquals("seed=$SEED iter=$iteration reencode op", first.operation, reparsed.operation)
            assertEquals(
                "seed=$SEED iter=$iteration reencode decoded",
                first.parameters.mapValues { (_, list) -> list.map(AfirmaParameter::decodedValue) },
                reparsed.parameters.mapValues { (_, list) -> list.map(AfirmaParameter::decodedValue) },
            )
        }
    }

    @Test
    fun errorPrecedenceShapeValidationAndCallbackParameters() {
        assertEquals(setOf("serverurl", "rtservlet", "stservlet"), AfirmaUriSyntax.CALLBACK_PARAMETERS)
        val signOnly = setOf(AfirmaOperation.SIGN)
        val invalidUris = listOf(
            "",
            "https://sign?algorithm=SHA256withRSA&format=CAdES",
            "afirma:sign?algorithm=SHA256withRSA&format=CAdES",
            "afirma:///sign",
            "afirma://user@selectcert",
            "afirma://selectcert:443",
            "afirma://selectcert/extra",
            "afirma://selectcert#frag",
            "afirma://selectcert?a=<%ZZ",
            "afirma://unknown?a=<%ZZ",
        )
        invalidUris.forEach { uri ->
            assertFailure(uri, AfirmaOperation.entries.toSet(), AfirmaParseErrorCode.INVALID_URI)
        }
        assertFailure("afirma://selectcert?id=%ZZ", signOnly, AfirmaParseErrorCode.UNSUPPORTED_OPERATION)
        assertFailure("afirma://websocket", signOnly, AfirmaParseErrorCode.UNSUPPORTED_OPERATION)
        assertFailure("afirma://sign", emptySet(), AfirmaParseErrorCode.UNSUPPORTED_OPERATION)
        assertFailure("afirma://sign?id=%ZZ", signOnly, AfirmaParseErrorCode.MALFORMED_ENCODING)
    }

    @Test
    fun parameterNameBoundariesAndValuelessSegments() {
        val ops = setOf(AfirmaOperation.SELECT_CERTIFICATE)
        val maxName = "a" + "b0_-".repeat(15) + "xyz"
        assertEquals(64, maxName.length)
        val ok = AfirmaUriSyntax.parse("afirma://selectcert?a=1&$maxName=ok&flag", ops)
            as AfirmaUriSyntax.Result.Success
        assertEquals(listOf(AfirmaParameter("1", "1")), ok.parameters["a"])
        assertEquals(listOf(AfirmaParameter("ok", "ok")), ok.parameters[maxName])
        assertEquals(listOf(AfirmaParameter("", "")), ok.parameters["flag"])

        val encodedName = AfirmaUriSyntax.parse("afirma://selectcert?%41%62=val+1%252B", ops)
            as AfirmaUriSyntax.Result.Success
        assertEquals(listOf(AfirmaParameter("val+1%252B", "val+1%2B")), encodedName.parameters["ab"])

        val invalidNames = listOf(
            "afirma://selectcert?=val",
            "afirma://selectcert?0abc=1",
            "afirma://selectcert?_abc=1",
            "afirma://selectcert?-abc=1",
            "afirma://selectcert?a+b=1",
            "afirma://selectcert?a.b=1",
            "afirma://selectcert?${maxName}z=1",
        )
        invalidNames.forEach { uri ->
            assertFailure(uri, ops, AfirmaParseErrorCode.INVALID_PARAMETER)
        }
    }

    @Test
    fun parameterCountLimitEmptySegmentsAndEmptyQueries() {
        val allOps = AfirmaOperation.entries.toSet()
        val max64 = (1..64).joinToString("&") { "k$it=v$it" }
        val over65 = (1..65).joinToString("&") { "k$it=v$it" }
        val ok64 = AfirmaUriSyntax.parse("afirma://selectcert?$max64", allOps) as AfirmaUriSyntax.Result.Success
        assertEquals(64, ok64.parameters.size)
        assertFailure("afirma://selectcert?$over65", allOps, AfirmaParseErrorCode.TOO_MANY_PARAMETERS)

        listOf("afirma://selectcert?&a=1", "afirma://selectcert?a=1&", "afirma://selectcert?a=1&&b=2")
            .forEach { assertFailure(it, allOps, AfirmaParseErrorCode.INVALID_PARAMETER) }

        val emptySelect = AfirmaUriSyntax.parse("afirma://selectcert", allOps) as AfirmaUriSyntax.Result.Success
        assertTrue(emptySelect.parameters.isEmpty())
        val emptyWs = AfirmaUriSyntax.parse("afirma://websocket?", allOps) as AfirmaUriSyntax.Result.Success
        assertTrue(emptyWs.parameters.isEmpty())
        assertFailure("afirma://sign", allOps, AfirmaParseErrorCode.MISSING_REQUIRED_PARAMETER)
    }

    @Test
    fun duplicateCriticalParametersAndSignRequirements() {
        val allOps = AfirmaOperation.entries.toSet()
        val critical = listOf(
            "dat", "algorithm", "format", "properties", "serverurl", "rtservlet",
            "stservlet", "id", "key", "fileid", "cop", "deskey", "cipherkey",
        )
        critical.forEach { param ->
            val encodedFirst = "%${param.first().code.toString(16).uppercase(Locale.ROOT)}${param.drop(1)}"
            val uri = "afirma://selectcert?$param=one&${param.uppercase(Locale.ROOT)}=two"
            assertFailure(uri, allOps, AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER)
            val encodedUri = "afirma://selectcert?$encodedFirst=one&$param=two"
            assertFailure(encodedUri, allOps, AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER)
        }
        val missingSignCases = listOf(
            "afirma://sign?algorithm=SHA256withRSA",
            "afirma://sign?format=CAdES",
            "afirma://sign?algorithm=%20%20&format=CAdES",
            "afirma://sign?algorithm=SHA256withRSA&format=",
        )
        missingSignCases.forEach { uri ->
            assertFailure(uri, allOps, AfirmaParseErrorCode.MISSING_REQUIRED_PARAMETER)
        }
    }

    @Test
    fun foldableControlCharactersAndMalformedUtf8Boundaries() {
        val allOps = AfirmaOperation.entries.toSet()
        val foldableOk = AfirmaUriSyntax.parse(
            "afirma://selectcert?dat=a%0D%0Ab&properties=c%0Ad%0De",
            allOps,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals("a\r\nb", foldableOk.parameters.getValue("dat").single().decodedValue)
        assertEquals("c\nd\re", foldableOk.parameters.getValue("properties").single().decodedValue)

        listOf("%00", "%09", "%0B", "%1F", "%7F", "%C2%80", "%C2%9F").forEach { ctrl ->
            assertFailure("afirma://selectcert?dat=x${ctrl}y", allOps, AfirmaParseErrorCode.INVALID_PARAMETER)
            assertFailure("afirma://selectcert?properties=x${ctrl}y", allOps, AfirmaParseErrorCode.INVALID_PARAMETER)
        }
        listOf("%0A", "%0D").forEach { nl ->
            assertFailure("afirma://selectcert?id=x${nl}y", allOps, AfirmaParseErrorCode.INVALID_PARAMETER)
        }
        listOf("%", "%A", "%GZ", "%FF", "%C0%AF", "%ED%A0%80", "%E2%82").forEach { bad ->
            assertFailure("afirma://selectcert?id=$bad", allOps, AfirmaParseErrorCode.MALFORMED_ENCODING)
            assertFailure("afirma://selectcert?$bad=ok", allOps, AfirmaParseErrorCode.MALFORMED_ENCODING)
        }
    }

    private fun assertFailure(
        uri: String,
        supported: Set<AfirmaOperation>,
        expected: AfirmaParseErrorCode,
    ) {
        val result = AfirmaUriSyntax.parse(uri, supported) as AfirmaUriSyntax.Result.Failure
        assertEquals("uri=$uri", expected, result.code)
    }

    private fun randomCase(text: String, random: Random): String = buildString(text.length) {
        text.forEach { ch -> append(if (random.nextBoolean()) ch.uppercaseChar() else ch.lowercaseChar()) }
    }

    private fun randomValue(random: Random): String {
        val alphabet = listOf("a", "Z", "7", "+", " ", "%2B", "ñ", "á", "€", "-", "_", "~")
        return buildString { repeat(random.nextInt(0, 10)) { append(alphabet[random.nextInt(alphabet.size)]) } }
    }

    private fun percentEncode(value: String, random: Random): String = buildString {
        value.forEach { ch ->
            val unreserved = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "-_.~+"
            if (unreserved && random.nextBoolean()) {
                append(ch)
            } else {
                ch.toString().encodeToByteArray().forEach { byte ->
                    val hex = (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
                    append('%')
                    append(if (random.nextBoolean()) hex.uppercase(Locale.ROOT) else hex.lowercase(Locale.ROOT))
                }
            }
        }
    }

    private companion object {
        const val SEED = 13031
        const val ITERATIONS = 150
    }
}
