package dev.junta.firmamobile.browser

import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaParseErrorCode
import dev.junta.firmamobile.afirma.AfirmaParseResult
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.network.TrustedOrigin
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalAfirmaUriParserPropertyTest {
    private val parser = UniversalAfirmaUriParser()
    private val origin = TrustedOrigin("https", "sede.portal.es", 443)

    @Test
    fun validSignAndSelectCertUrisAcceptedAcrossSeededRandomParameters() {
        val random = Random(13034)
        val algorithms = listOf("SHA256withRSA", "SHA384withRSA", "SHA512withRSA", "SHA256withECDSA")
        val formats = listOf("CAdES", "PAdES", "XAdES", "FacturaE")

        repeat(60) { index ->
            val isSign = random.nextBoolean()
            val params = linkedMapOf<String, String>()
            if (isSign) {
                params["algorithm"] = algorithms[random.nextInt(algorithms.size)]
                params["format"] = formats[random.nextInt(formats.size)]
                params["dat"] = "SGVsbG8rV29ybGQ="
            }
            params["id"] = "req_$index"
            if (random.nextBoolean()) {
                params["rtservlet"] = if (random.nextBoolean()) {
                    "https://sede.portal.es/afirma/RetrieveService"
                } else {
                    "https://afirma.redsara.es/afirma-signature-retriever/RetrieveService"
                }
            }
            if (random.nextBoolean()) {
                params["stservlet"] = "https://storage-${index % 5}.gob.es/StorageService"
            }
            if (random.nextBoolean()) {
                params["serverurl"] = "https://sign-${index % 3}.gob.es/SignatureService"
            }

            val opHost = if (isSign) "sign" else "selectcert"
            val rawUri = buildUri(opHost, params)
            val result = parser.parse(rawUri, origin)

            assertTrue("Expected Success at iteration $index, got $result", result is AfirmaParseResult.Success)
            val request = (result as AfirmaParseResult.Success).request
            assertEquals(rawUri, request.rawUri)
            assertEquals(origin, request.origin)
            assertEquals(if (isSign) AfirmaOperation.SIGN else AfirmaOperation.SELECT_CERTIFICATE, request.operation)
            params.forEach { (key, expected) ->
                assertEquals(expected, request.singleValue(key))
            }
        }
    }

    @Test
    fun rejectsUriExceedingMaxCharsBoundary() {
        val prefix = "afirma://selectcert?note="
        val oversized = prefix + "a".repeat(NativeAfirmaLimits.URI_CHARS - prefix.length + 1)
        assertEquals(
            AfirmaParseResult.Failure(AfirmaParseErrorCode.URI_TOO_LARGE),
            parser.parse(oversized, origin),
        )
    }

    @Test
    fun rejectsUnsupportedOperationsAndInvalidUriShapes() {
        listOf(
            "afirma://websocket?ports=63117",
            "afirma://save?dat=QQ==",
            "afirma://batch?id=1",
            "afirma://unknownop?id=1",
        ).forEach { uri ->
            assertEquals(
                "Expected UNSUPPORTED_OPERATION for $uri",
                AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSUPPORTED_OPERATION),
                parser.parse(uri, origin),
            )
        }

        listOf(
            "https://sede.portal.es/sign?algorithm=SHA256withRSA&format=CAdES",
            "afirma:selectcert?id=1",
            "afirma://selectcert/extra?id=1",
            "afirma://user@selectcert?id=1",
            "afirma://selectcert:443?id=1",
            "afirma://selectcert?id=1#fragment",
        ).forEach { uri ->
            assertEquals(
                "Expected INVALID_URI for $uri",
                AfirmaParseResult.Failure(AfirmaParseErrorCode.INVALID_URI),
                parser.parse(uri, origin),
            )
        }
    }

    @Test
    fun rejectsMissingSignParamsDuplicateCriticalParamsAndTooManyParams() {
        listOf(
            "afirma://sign",
            "afirma://sign?algorithm=SHA256withRSA",
            "afirma://sign?format=CAdES",
            "afirma://sign?algorithm=&format=CAdES",
        ).forEach { uri ->
            assertEquals(
                AfirmaParseResult.Failure(AfirmaParseErrorCode.MISSING_REQUIRED_PARAMETER),
                parser.parse(uri, origin),
            )
        }

        listOf(
            "afirma://selectcert?id=1&id=2",
            "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=QQ==&dat=Qg==",
            "afirma://selectcert?stservlet=https://a.gob.es/s&stservlet=https://b.gob.es/s",
        ).forEach { uri ->
            assertEquals(
                AfirmaParseResult.Failure(AfirmaParseErrorCode.DUPLICATE_CRITICAL_PARAMETER),
                parser.parse(uri, origin),
            )
        }

        val sixtyFiveParams = (1..65).joinToString("&") { "p$it=v$it" }
        assertEquals(
            AfirmaParseResult.Failure(AfirmaParseErrorCode.TOO_MANY_PARAMETERS),
            parser.parse("afirma://selectcert?$sixtyFiveParams", origin),
        )
    }

    @Test
    fun enforcesStrictRetrievalCallbackOriginPolicy() {
        val validSameHostPort = buildUri(
            "selectcert",
            mapOf("rtservlet" to "https://SEDE.PORTAL.ES:443/RetrieveService"),
        )
        assertTrue(parser.parse(validSameHostPort, origin) is AfirmaParseResult.Success)

        val validOfficial = buildUri(
            "selectcert",
            mapOf("rtservlet" to "https://afirma.redsara.es:443/RetrieveService"),
        )
        assertTrue(parser.parse(validOfficial, origin) is AfirmaParseResult.Success)

        val rejectedRetrievalUrls = listOf(
            "https://other.portal.es/RetrieveService",
            "https://afirma.redsara.es:8443/RetrieveService",
            "https://sede.portal.es:8443/RetrieveService",
            "http://sede.portal.es/RetrieveService",
            "https://sede.portal.es:/RetrieveService",
            "https://user@sede.portal.es/RetrieveService",
            "https://sede.portal.es/RetrieveService#frag",
            "not a uri",
        )
        rejectedRetrievalUrls.forEach { badUrl ->
            assertEquals(
                "Expected UNSAFE_CALLBACK_URL for rtservlet=$badUrl",
                AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSAFE_CALLBACK_URL),
                parser.parse(buildUri("selectcert", mapOf("rtservlet" to badUrl)), origin),
            )
        }
    }

    @Test
    fun enforcesPublicHttpsPolicyForStorageAndServerCallbacks() {
        val validCrossHost = buildUri(
            "selectcert",
            mapOf(
                "stservlet" to "https://storage.external.es/StorageService",
                "serverurl" to "https://triphase.external.es:8443/SignService",
            ),
        )
        assertTrue(parser.parse(validCrossHost, origin) is AfirmaParseResult.Success)

        val unsafeEndpoints = listOf(
            "http://storage.external.es/StorageService",
            "https://localhost/StorageService",
            "https://sub.localhost/StorageService",
            "https://printer.local/StorageService",
            "https://127.0.0.1/StorageService",
            "https://[::1]/StorageService",
            "https://user:pass@storage.external.es/StorageService",
            "https://storage.external.es/StorageService#frag",
        )
        unsafeEndpoints.forEach { badUrl ->
            assertEquals(
                AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSAFE_CALLBACK_URL),
                parser.parse(buildUri("selectcert", mapOf("stservlet" to badUrl)), origin),
            )
            assertEquals(
                AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSAFE_CALLBACK_URL),
                parser.parse(buildUri("selectcert", mapOf("serverurl" to badUrl)), origin),
            )
        }
    }

    @Test
    fun validatesPercentEncodingLiteralPlusAndControlCharacters() {
        val withPlusAndFold = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=a+b%0D%0Ac"
        val accepted = parser.parse(withPlusAndFold, origin)
        assertTrue(accepted is AfirmaParseResult.Success)
        assertEquals("a+b\r\nc", (accepted as AfirmaParseResult.Success).request.singleValue("dat"))

        listOf(
            "afirma://selectcert?id=abc%2",
            "afirma://selectcert?id=abc%ZZ",
            "afirma://selectcert?id=%FF",
        ).forEach { badEncoding ->
            assertEquals(
                AfirmaParseResult.Failure(AfirmaParseErrorCode.MALFORMED_ENCODING),
                parser.parse(badEncoding, origin),
            )
        }

        listOf(
            "afirma://selectcert?id=abc%00def",
            "afirma://selectcert?id=abc%0Adef",
            "afirma://selectcert?1invalid=ok",
            "afirma://selectcert?id=1&&other=2",
        ).forEach { badParam ->
            assertEquals(
                AfirmaParseResult.Failure(AfirmaParseErrorCode.INVALID_PARAMETER),
                parser.parse(badParam, origin),
            )
        }
    }

    @Test
    fun seededUnsafeCallbackPropertyAlwaysFailsClosed() {
        val random = Random(13034)
        val badHosts = listOf("127.0.0.1", "10.0.0.1", "localhost", "svc.local", "evil.localhost", "192.168.1.5")
        val callbackParams = listOf("rtservlet", "stservlet", "serverurl")

        repeat(60) { index ->
            val param = callbackParams[random.nextInt(callbackParams.size)]
            val badUrl = when (index % 4) {
                0 -> "https://${badHosts[random.nextInt(badHosts.size)]}/cb/$index"
                1 -> "http://public-$index.gob.es/cb"
                2 -> if (param == "rtservlet") {
                    "https://untrusted-$index.gob.es/RetrieveService"
                } else {
                    "https://user@public-$index.gob.es/cb"
                }
                else -> "https://public-$index.gob.es/cb#frag$index"
            }
            val result = parser.parse(buildUri("selectcert", mapOf(param to badUrl)), origin)
            assertEquals(
                "Expected UNSAFE_CALLBACK_URL for $param=$badUrl",
                AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSAFE_CALLBACK_URL),
                result,
            )
        }
    }

    private fun buildUri(operation: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (key, value) ->
            "$key=${URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")}"
        }
        return "afirma://$operation?$query"
    }
}
