package dev.junta.firmamobile.afirma

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaUriSyntaxTest {
    private val allOperations = AfirmaOperation.entries.toSet()

    @Test
    fun parsesSupportedOperationsWithCaseInsensitiveSchemeHostAndOptionalRootSlash() {
        val signResult = AfirmaUriSyntax.parse(
            "AFIRMA://SIGN/?Algorithm=SHA256withRSA&FORMAT=CAdES&custom=a+b&custom=c%252Bd",
            allOperations,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals(AfirmaOperation.SIGN, signResult.operation)
        assertEquals(
            listOf(AfirmaParameter("SHA256withRSA", "SHA256withRSA")),
            signResult.parameters["algorithm"],
        )
        assertEquals(
            listOf(AfirmaParameter("CAdES", "CAdES")),
            signResult.parameters["format"],
        )
        assertEquals(
            listOf(
                AfirmaParameter("a+b", "a+b"),
                AfirmaParameter("c%252Bd", "c%2Bd"),
            ),
            signResult.parameters["custom"],
        )

        val selectCert = AfirmaUriSyntax.parse(
            "afirma://selectcert",
            allOperations,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals(AfirmaOperation.SELECT_CERTIFICATE, selectCert.operation)
        assertTrue(selectCert.parameters.isEmpty())

        val websocket = AfirmaUriSyntax.parse(
            "afirma://websocket?flag",
            allOperations,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals(AfirmaOperation.WEBSOCKET, websocket.operation)
        assertEquals(listOf(AfirmaParameter("", "")), websocket.parameters["flag"])

        assertEquals(setOf("serverurl", "rtservlet", "stservlet"), AfirmaUriSyntax.CALLBACK_PARAMETERS)
    }

    @Test
    fun rejectsUnsupportedShapeUserinfoPortPathFragmentAndOpaqueUris() {
        val invalidUris = listOf(
            "",
            "https://sign?algorithm=SHA256&format=CAdES",
            "afirma:sign?algorithm=SHA256&format=CAdES",
            "afirma:///sign?algorithm=SHA256&format=CAdES",
            "afirma://user@sign?algorithm=SHA256&format=CAdES",
            "afirma://sign:8443?algorithm=SHA256&format=CAdES",
            "afirma://sign/extra?algorithm=SHA256&format=CAdES",
            "afirma://sign?algorithm=SHA256&format=CAdES#frag",
            "afirma://sign?algorithm=SHA256&format=CAdES#",
            "afirma://sign/extra?dat=%ZZ",
        )
        invalidUris.forEach { rawUri ->
            assertEquals(
                "Expected INVALID_URI for $rawUri",
                AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.INVALID_URI),
                AfirmaUriSyntax.parse(rawUri, allOperations),
            )
        }
    }

    @Test
    fun enforcesSupportedOperationSetBeforeMalformedQueryEncoding() {
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.UNSUPPORTED_OPERATION),
            AfirmaUriSyntax.parse(
                "afirma://sign?algorithm=SHA256&format=CAdES",
                setOf(AfirmaOperation.SELECT_CERTIFICATE),
            ),
        )
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.UNSUPPORTED_OPERATION),
            AfirmaUriSyntax.parse("afirma://batch?dat=%ZZ", allOperations),
        )
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.MALFORMED_ENCODING),
            AfirmaUriSyntax.parse("afirma://sign?algorithm=SHA256&format=CAdES&dat=%ZZ", allOperations),
        )
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.MALFORMED_ENCODING),
            AfirmaUriSyntax.parse("afirma://selectcert?note=%2", allOperations),
        )
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.MALFORMED_ENCODING),
            AfirmaUriSyntax.parse("afirma://selectcert?note=%C0%AF", allOperations),
        )
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.MALFORMED_ENCODING),
            AfirmaUriSyntax.parse("afirma://selectcert?%FF=value", allOperations),
        )
    }

    @Test
    fun enforcesParameterCountBoundaryNameRulesAndEmptySegments() {
        val sixtyFour = (1..64).joinToString("&") { "p$it=v$it" }
        val ok = AfirmaUriSyntax.parse(
            "afirma://selectcert?$sixtyFour",
            allOperations,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals(64, ok.parameters.size)

        val sixtyFive = (1..65).joinToString("&") { "p$it=v$it" }
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.TOO_MANY_PARAMETERS),
            AfirmaUriSyntax.parse("afirma://selectcert?$sixtyFive", allOperations),
        )

        val maxLenName = "a" + "b".repeat(63)
        val okName = AfirmaUriSyntax.parse(
            "afirma://selectcert?$maxLenName=ok&%61bc_1-2=yes",
            allOperations,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals("ok", okName.parameters.getValue(maxLenName).single().decodedValue)
        assertEquals("yes", okName.parameters.getValue("abc_1-2").single().decodedValue)

        val invalidParams = listOf(
            "afirma://selectcert?&a=1",
            "afirma://selectcert?a=1&",
            "afirma://selectcert?a=1&&b=2",
            "afirma://selectcert?=value",
            "afirma://selectcert?1abc=value",
            "afirma://selectcert?_abc=value",
            "afirma://selectcert?-abc=value",
            "afirma://selectcert?a.b=value",
            "afirma://selectcert?${"a".repeat(65)}=value",
        )
        invalidParams.forEach { rawUri ->
            assertEquals(
                "Expected INVALID_PARAMETER for $rawUri",
                AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.INVALID_PARAMETER),
                AfirmaUriSyntax.parse(rawUri, allOperations),
            )
        }
    }

    @Test
    fun permitsCrLfOnlyInFoldableFieldsAndRejectsOtherControlCharacters() {
        val folded = AfirmaUriSyntax.parse(
            "afirma://sign?algorithm=SHA256&format=CAdES&dat=line1%0D%0Aline2&properties=k%3Dv%0A",
            allOperations,
        ) as AfirmaUriSyntax.Result.Success
        assertEquals("line1\r\nline2", folded.parameters.getValue("dat").single().decodedValue)
        assertEquals("k=v\n", folded.parameters.getValue("properties").single().decodedValue)

        val rejectedControls = listOf(
            "afirma://selectcert?note=line1%0Aline2",
            "afirma://selectcert?note=line1%0Dline2",
            "afirma://selectcert?dat=abc%00def",
            "afirma://selectcert?dat=abc%09def",
            "afirma://selectcert?properties=abc%1Fdef",
            "afirma://selectcert?properties=abc%7Fdef",
        )
        rejectedControls.forEach { rawUri ->
            assertEquals(
                "Expected INVALID_PARAMETER for $rawUri",
                AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.INVALID_PARAMETER),
                AfirmaUriSyntax.parse(rawUri, allOperations),
            )
        }
    }

    @Test
    fun rejectsDuplicateCriticalParametersAndMissingOrBlankSignRequirements() {
        val criticalNames = listOf(
            "dat", "algorithm", "format", "properties", "serverurl", "rtservlet",
            "stservlet", "id", "key", "fileid", "cop", "deskey", "cipherkey",
        )
        criticalNames.forEach { name ->
            val mixedCase = name.replaceFirstChar { it.uppercase(Locale.ROOT) }
            val rawUri = "afirma://selectcert?$name=one&$mixedCase=two"
            assertEquals(
                "Expected DUPLICATE_CRITICAL_PARAMETER for $name",
                AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER),
                AfirmaUriSyntax.parse(rawUri, allOperations),
            )
        }

        // Duplicate critical takes precedence over missing required sign parameters.
        assertEquals(
            AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER),
            AfirmaUriSyntax.parse("afirma://sign?dat=one&%64at=two", allOperations),
        )

        val missingSign = listOf(
            "afirma://sign",
            "afirma://sign?algorithm=SHA256",
            "afirma://sign?format=CAdES",
            "afirma://sign?algorithm=%20%20&format=CAdES",
            "afirma://sign?algorithm=SHA256&format=",
        )
        missingSign.forEach { rawUri ->
            assertEquals(
                "Expected MISSING_REQUIRED_PARAMETER for $rawUri",
                AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.MISSING_REQUIRED_PARAMETER),
                AfirmaUriSyntax.parse(rawUri, allOperations),
            )
        }
    }

    @Test
    fun seededPropertyRoundTripsValidEncodedParametersAndRejectsMutatedInvariants() {
        val random = Random(13028)
        val critical = listOf(
            "dat", "algorithm", "format", "properties", "serverurl", "rtservlet",
            "stservlet", "id", "key", "fileid", "cop", "deskey", "cipherkey",
        )
        repeat(60) { trial ->
            val operation = AfirmaOperation.entries[random.nextInt(AfirmaOperation.entries.size)]
            val expected = linkedMapOf<String, MutableList<AfirmaParameter>>()
            val segments = mutableListOf<String>()

            if (operation == AfirmaOperation.SIGN) {
                addEncodedParam(random, "algorithm", "SHA256withRSA", segments, expected)
                addEncodedParam(random, "format", "CAdES", segments, expected)
            }
            if (random.nextBoolean()) {
                val foldableName = if (random.nextBoolean()) "dat" else "properties"
                val foldedValue = "v$trial+a%20\r\n\u00E1\u00F1"
                addEncodedParam(random, foldableName, foldedValue, segments, expected)
            }
            val extraCount = random.nextInt(1, 6)
            repeat(extraCount) { idx ->
                val rawKey = if (idx % 2 == 0) "custom_a" else "tag-$idx"
                val value = randomSafeValue(random)
                addEncodedParam(random, rawKey, value, segments, expected)
            }

            val scheme = "afirma".map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            val host = operation.wireName.map {
                if (random.nextBoolean()) it.uppercaseChar() else it
            }.joinToString("")
            val slash = if (random.nextBoolean()) "/" else ""
            val query = segments.joinToString("&")
            val rawUri = "$scheme://$host$slash?$query"

            val parsed = AfirmaUriSyntax.parse(rawUri, allOperations) as AfirmaUriSyntax.Result.Success
            assertEquals(operation, parsed.operation)
            assertEquals(expected, parsed.parameters)

            val dupName = critical[random.nextInt(critical.size)]
            val dupMixed = dupName.map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            val dupUri = "afirma://selectcert?$dupName=a&$dupMixed=b"
            assertEquals(
                AfirmaUriSyntax.Result.Failure(AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER),
                AfirmaUriSyntax.parse(dupUri, allOperations),
            )
        }
    }

    private fun addEncodedParam(
        random: Random,
        canonicalName: String,
        decodedValue: String,
        segments: MutableList<String>,
        expected: MutableMap<String, MutableList<AfirmaParameter>>,
    ) {
        val wireName = canonicalName.map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
        val encodedValue = percentEncode(random, decodedValue)
        segments += "$wireName=$encodedValue"
        expected.getOrPut(canonicalName) { mutableListOf() } += AfirmaParameter(encodedValue, decodedValue)
    }

    private fun randomSafeValue(random: Random): String {
        val alphabet = "abcXYZ019+-_.~%&= \u00E9\u20AC"
        val length = random.nextInt(0, 14)
        return buildString(length) {
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    private fun percentEncode(random: Random, value: String): String {
        val bytes = value.encodeToByteArray()
        val upperHex = "0123456789ABCDEF"
        val lowerHex = "0123456789abcdef"
        return buildString(bytes.size * 2) {
            for (byte in bytes) {
                val code = byte.toInt() and 0xFF
                val unreserved = code in 'a'.code..'z'.code ||
                    code in 'A'.code..'Z'.code ||
                    code in '0'.code..'9'.code ||
                    code == '-'.code || code == '_'.code ||
                    code == '.'.code || code == '~'.code || code == '+'.code
                if (unreserved && random.nextBoolean()) {
                    append(code.toChar())
                } else {
                    val digits = if (random.nextBoolean()) upperHex else lowerHex
                    append('%')
                    append(digits[code ushr 4])
                    append(digits[code and 0x0F])
                }
            }
        }
    }
}
