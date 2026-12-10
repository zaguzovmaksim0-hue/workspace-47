package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.SafeNetworkUrlPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JuntaTriPhaseCodecPropertyTest {
    private val identity = syntheticIdentity()
    private val issuedIdentity = issuedSyntheticIdentity()
    private val endpoint = SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT

    @Test
    fun constructorPreconditionsRejectInvalidConfigurations() {
        assertThrows(IllegalArgumentException::class.java) {
            AutoFirmaCadesTriPhaseCodec(expectedDocumentBytes = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutoFirmaCadesTriPhaseCodec(expectedDocumentBytes = -5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutoFirmaCadesTriPhaseCodec(expectedExtraProperties = mapOf("mode" to "explicit"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutoFirmaCadesTriPhaseCodec(expectedSigningFormat = SigningFormat.XADES)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutoFirmaCadesTriPhaseCodec(wireFormat = "xades")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutoFirmaCadesTriPhaseCodec(expectedSessionFormat = "XAdES")
        }
    }

    @Test
    fun decodeRequestValidatesDocumentSizePropertiesValidatorOriginAndLimits() {
        val exactCodec = AutoFirmaCadesTriPhaseCodec(
            expectedDocumentBytes = 5,
            expectedExtraProperties = mapOf("serverUrl" to endpoint, "mode" to "explicit"),
            extraPropertiesValidator = { props, chain ->
                props["mode"] == "explicit" && chain.isNotEmpty()
            },
        )
        request("serverUrl=$endpoint\nmode=explicit\n", data = "12345".encodeToByteArray()).use { ok ->
            exactCodec.decodeRequest(ok, identity.chain).close()
        }
        request("serverUrl=$endpoint\nmode=explicit\n", data = "1234".encodeToByteArray()).use { wrongSize ->
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                exactCodec.decodeRequest(wrongSize, identity.chain)
            }
        }
        request("serverUrl=$endpoint\nmode=implicit\n", data = "12345".encodeToByteArray()).use { wrongProps ->
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                exactCodec.decodeRequest(wrongProps, identity.chain)
            }
        }

        val rejectingValidator = AutoFirmaCadesTriPhaseCodec(
            extraPropertiesValidator = { _, _ -> false },
        )
        request("serverUrl=$endpoint\n").use { rejected ->
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                rejectingValidator.decodeRequest(rejected, identity.chain)
            }
        }

        val defaultCodec = JuntaTriPhaseCodec()
        request("serverUrl=https://evil.example/TriPhaseSignatureService\n").use { badOrigin ->
            assertCodecError(TriPhaseCodecError.ORIGIN_NOT_ALLOWED) {
                defaultCodec.decodeRequest(badOrigin, identity.chain)
            }
        }
        request("mode=explicit\n").use { missingServer ->
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                defaultCodec.decodeRequest(missingServer, identity.chain)
            }
        }
        request("serverUrl=$endpoint\n", format = SigningFormat.PADES).use { wrongFormat ->
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                defaultCodec.decodeRequest(wrongFormat, identity.chain)
            }
        }
        request("serverUrl=$endpoint\n").use { emptyChain ->
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                defaultCodec.decodeRequest(emptyChain, emptyList())
            }
            val oversizedChain = List(17) { identity.certificate }
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                defaultCodec.decodeRequest(emptyChain, oversizedChain)
            }
        }
        request("serverUrl=$endpoint\nnote=a\u0000b\n").use { nulProp ->
            assertCodecError(TriPhaseCodecError.REQUEST_TOO_LARGE) {
                defaultCodec.decodeRequest(nulProp, identity.chain)
            }
        }
        val tooManyProps = buildString {
            append("serverUrl=$endpoint\n")
            repeat(64) { append("k$it=v$it\n") }
        }
        request(tooManyProps).use { overProps ->
            assertCodecError(TriPhaseCodecError.REQUEST_TOO_LARGE) {
                defaultCodec.decodeRequest(overProps, identity.chain)
            }
        }
        request("serverUrl=$endpoint\nbig=${"x".repeat(8_193)}\n").use { overValue ->
            assertCodecError(TriPhaseCodecError.REQUEST_TOO_LARGE) {
                defaultCodec.decodeRequest(overValue, identity.chain)
            }
        }
    }

    @Test
    fun includeOnlySigningCertificateAndCloseLifecycleAreEnforced() {
        val codec = JuntaTriPhaseCodec()
        assertEquals(2, issuedIdentity.chain.size)

        request("serverUrl=$endpoint\n").use { fullChainReq ->
            val decoded = codec.decodeRequest(fullChainReq, issuedIdentity.chain)
            codec.buildPreRequest(decoded).use { pre ->
                val certParam = pre.withBody { it.decodeToString().queryParameters().getValue("cert") }
                assertEquals(2, certParam.split(',').size)
            }
            decoded.close()
            decoded.close()
            assertThrows(IllegalStateException::class.java) { decoded.withDocument { it.size } }
        }

        request("serverUrl=$endpoint\nincludeOnlySignningCertificate=TRUE\n").use { leafOnlyReq ->
            codec.decodeRequest(leafOnlyReq, issuedIdentity.chain).use { decoded ->
                codec.buildPreRequest(decoded).use { pre ->
                    val certParam = pre.withBody { it.decodeToString().queryParameters().getValue("cert") }
                    assertEquals(1, certParam.split(',').size)
                }
            }
        }
    }

    @Test
    fun foreignStateTypesAndInvalidLocalSignatureFailClosedAndCloseSignature() {
        val codec = JuntaTriPhaseCodec()
        val foreignRequest = object : TriPhaseDecodedRequest {
            override fun close() = Unit
        }
        assertCodecError(TriPhaseCodecError.INVALID_REQUEST) { codec.buildPreRequest(foreignRequest) }
        assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
            codec.parsePreResponse(foreignRequest, urlBase64("<xml/>"))
        }

        val foreignState = object : PreSignState {
            override fun close() = Unit
        }
        val sigForForeign = LocalSignature(byteArrayOf(1, 2, 3, 4))
        assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
            codec.buildPostRequest(foreignState, sigForForeign)
        }
        assertThrows(IllegalStateException::class.java) { sigForForeign.withBytes { it.size } }

        request("serverUrl=$endpoint\n").use { req ->
            val decoded = codec.decodeRequest(req, identity.chain)
            val preXml = "<xml><firmas><firma Id=\"id1\"><param n=\"PRE\">AQID</param></firma></firmas></xml>"
            val prepared = codec.parsePreResponse(decoded, urlBase64(preXml))
            val state = checkNotNull(prepared.consumeState(req))
            val tampered = LocalSignature(ByteArray(256) { 0x5a })
            assertCodecError(TriPhaseCodecError.INVALID_REQUEST) {
                codec.buildPostRequest(state, tampered)
            }
            assertThrows(IllegalStateException::class.java) { tampered.withBytes { it.size } }
            state.close()
            prepared.close()
        }
    }

    @Test
    fun parsePreResponseEnforcesLegacyRootStrictUtf8PadBitsAndSchema() {
        val codec = JuntaTriPhaseCodec()
        request("serverUrl=$endpoint\n").use { req ->
            codec.decodeRequest(req, identity.chain).use { decoded ->
                val legacyXml = "<xml frmt=\"CAdES\" op=\"FIRMAR\">" +
                    "<firmas><!-- comment --><firma Id=\"a&amp;b\" signid=\"s&lt;1&gt;\">" +
                    "<param n=\"PRE\">AQID</param><param n=\"EXTRA\">v&quot;&apos;</param>" +
                    "</firma></firmas></xml>"
                val prepared = codec.parsePreResponse(decoded, urlBase64(legacyXml))
                prepared.withBytesToSign { assertArrayEquals(byteArrayOf(1, 2, 3), it) }
                prepared.close()
            }
        }

        request("serverUrl=$endpoint\n").use { req ->
            codec.decodeRequest(req, identity.chain).use { decoded ->
                val invalidResponses = listOf(
                    "short".encodeToByteArray(),
                    "ERR-01:failed".encodeToByteArray(),
                    // Non-zero Base64 pad bits on outer URL-Base64 ("AB==" has non-zero unused bits).
                    "AAAAAAAAAB==".encodeToByteArray(),
                    // Strict UTF-8 violations: NUL, overlong 2-byte, UTF-16 surrogate, >U+10FFFF.
                    Base64.getUrlEncoder().encode(byteArrayOf(0x3c, 0x00, 0x3e)),
                    Base64.getUrlEncoder().encode(byteArrayOf(0xc0.toByte(), 0xaf.toByte())),
                    Base64.getUrlEncoder().encode(byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte())),
                    Base64.getUrlEncoder().encode(
                        byteArrayOf(0xf4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
                    ),
                    urlBase64(
                        "<!entity x \"y\"><xml><firmas><firma><param n=\"PRE\">AA==</param></firma></firmas></xml>",
                    ),
                    urlBase64(
                        "<xml frmt=\"PAdES\" op=\"FIRMAR\"><firmas><firma>" +
                            "<param n=\"PRE\">AA==</param></firma></firmas></xml>",
                    ),
                    urlBase64(
                        "<xml><firmas format=\"PAdES\"><firma><param n=\"PRE\">AA==</param></firma></firmas></xml>",
                    ),
                    urlBase64("<xml><firmas><firma bad=\"1\"><param n=\"PRE\">AA==</param></firma></firmas></xml>"),
                    urlBase64("<xml><firmas><firma Id=\"   \"><param n=\"PRE\">AA==</param></firma></firmas></xml>"),
                    urlBase64(
                        "<xml><firmas><firma Id=\"${"x".repeat(257)}\">" +
                            "<param n=\"PRE\">AA==</param></firma></firmas></xml>",
                    ),
                    urlBase64(
                        "<xml><firmas><firma><param n=\"PRE\">AA==</param>" +
                            "<param n=\"PK1\">AA==</param></firma></firmas></xml>",
                    ),
                    urlBase64("<xml><firmas><firma><param n=\"PRE\">AB==</param></firma></firmas></xml>"),
                    urlBase64(
                        "<xml><firmas><firma><param n=\"PRE\">AA==</param>" +
                            "<param n=\"NEED_PRE\">yes</param></firma></firmas></xml>",
                    ),
                    urlBase64(
                        "<xml><firmas><firma><param n=\"bad name!\">AA==</param>" +
                            "<param n=\"PRE\">AA==</param></firma></firmas></xml>",
                    ),
                    urlBase64("<xml><firmas><firma><param n=\"PRE\"><nested/>AA==</param></firma></firmas></xml>"),
                )
                for (bad in invalidResponses) {
                    assertCodecError(TriPhaseCodecError.RESPONSE_FORMAT_INVALID) {
                        codec.parsePreResponse(decoded, bad)
                    }
                }
                // Empty PRE hits decodeBase64's empty-input guard (RESPONSE_TOO_LARGE).
                assertCodecError(TriPhaseCodecError.RESPONSE_TOO_LARGE) {
                    codec.parsePreResponse(
                        decoded,
                        urlBase64("<xml><firmas><firma><param n=\"PRE\"></param></firma></firmas></xml>"),
                    )
                }
            }
        }
    }

    @Test
    fun parsePostResponseTrimsAsciiWhitespaceAndRejectsPadBitsAndOversize() {
        val codec = JuntaTriPhaseCodec()
        val payload = byteArrayOf(0x01, 0x02, 0xfb.toByte(), 0xff.toByte())
        val encoded = Base64.getUrlEncoder().encodeToString(payload)
        codec.parsePostResponse(" \t\r\nOK NEWID=$encoded\r\n ".encodeToByteArray()).use { sig ->
            sig.withBytes { assertArrayEquals(payload, it) }
        }

        assertCodecError(TriPhaseCodecError.RESPONSE_TOO_LARGE) {
            codec.parsePostResponse(ByteArray(AutoFirmaCadesTriPhaseCodec.MAX_WIRE_RESPONSE_BYTES + 1))
        }
        for (bad in listOf("OK NEWID=", "OK NEWID=AB==", "   OK NEWID=   ")) {
            assertCodecError(TriPhaseCodecError.RESPONSE_FORMAT_INVALID) {
                codec.parsePostResponse(bad.encodeToByteArray())
            }
        }

        AutoFirmaCadesTriPhaseCodec.SensitiveBodyBuilder().use { builder ->
            builder.literal("k=")
            builder.urlBase64(byteArrayOf(0xfb.toByte(), 0xff.toByte()))
            builder.bytes("&v=1".encodeToByteArray())
            assertEquals("k=-_8=&v=1", builder.finish().decodeToString())
        }
    }

    @Test
    fun seededPropertyFullRoundTripAndMalformedFuzzing() {
        val rng = Random(13012)
        val codec = JuntaTriPhaseCodec()
        val specialSamples = listOf("a&b", "<tag>", "\"q\"", "'sq'", "ñáéíóú", "😀")

        repeat(40) { index ->
            val doc = rng.nextBytes(rng.nextInt(1, 513))
            val preBytes = rng.nextBytes(rng.nextInt(1, 129))
            val finalBytes = rng.nextBytes(rng.nextInt(1, 257))
            val needPre = rng.nextBoolean()
            val includeFormat = rng.nextBoolean()
            val idValue = "id-$index-${specialSamples[index % specialSamples.size]}"
            val signIdValue = "sign-$index-${specialSamples[(index + 1) % specialSamples.size]}"
            val extraValue = "val-$index-${specialSamples[(index + 2) % specialSamples.size]}"

            val rootOpen = if (index % 3 == 0) "<xml frmt=\"CAdES\" op=\"FIRMAR\">" else "<xml>"
            val firmasOpen = if (includeFormat) "<firmas format=\"CAdES\">" else "<firmas>"
            val preXml = buildString {
                append(rootOpen).append(firmasOpen)
                append("<firma Id=\"").append(xmlEscape(idValue))
                append("\" signid=\"").append(xmlEscape(signIdValue)).append("\">")
                append("<param n=\"PRE\">").append(Base64.getEncoder().encodeToString(preBytes)).append("</param>")
                append("<param n=\"NEED_PRE\">").append(needPre).append("</param>")
                append("<param n=\"EXTRA_$index\">").append(xmlEscape(extraValue)).append("</param>")
                append("</firma></firmas></xml>")
            }

            request("serverUrl=$endpoint\ncase=c$index\n", data = doc).use { req ->
                val decoded = codec.decodeRequest(req, identity.chain)
                codec.buildPreRequest(decoded).use { preReq ->
                    val params = preReq.withBody { it.decodeToString().queryParameters() }
                    assertArrayEquals(doc, Base64.getUrlDecoder().decode(params.getValue("doc")))
                }
                val prepared = codec.parsePreResponse(decoded, urlBase64(preXml))
                prepared.withBytesToSign { assertArrayEquals(preBytes, it) }
                val localSig = sign(prepared)
                val state = checkNotNull(prepared.consumeState(req))
                codec.buildPostRequest(state, localSig).use { postReq ->
                    val postParams = postReq.withBody { it.decodeToString().queryParameters() }
                    val sessionBytes = Base64.getUrlDecoder().decode(postParams.getValue("session"))
                    val parsedSession = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(ByteArrayInputStream(sessionBytes))
                    val firma = parsedSession.getElementsByTagName("firma").item(0)
                    assertEquals(idValue, firma.attributes.getNamedItem("Id").nodeValue)
                    assertEquals(signIdValue, firma.attributes.getNamedItem("signid").nodeValue)
                    val sessionText = String(sessionBytes, StandardCharsets.UTF_8)
                    assertEquals(needPre, sessionText.contains("<param n=\"PRE\">"))
                    assertTrue(sessionText.contains("<param n=\"PK1\">"))
                }
                state.close()
                prepared.close()
            }

            val ws = listOf("", " ", "\r\n", "\t")[rng.nextInt(4)]
            val postWire = "${ws}OK NEWID=${Base64.getUrlEncoder().encodeToString(finalBytes)}$ws"
            codec.parsePostResponse(postWire.encodeToByteArray()).use { parsedFinal ->
                parsedFinal.withBytes { assertArrayEquals(finalBytes, it) }
            }
        }

        val expectedFuzzErrors = setOf(
            TriPhaseCodecError.RESPONSE_FORMAT_INVALID,
            TriPhaseCodecError.RESPONSE_TOO_LARGE,
        )
        request("serverUrl=$endpoint\n").use { req ->
            codec.decodeRequest(req, identity.chain).use { decoded ->
                repeat(100) {
                    val garbage = rng.nextBytes(rng.nextInt(0, 256))
                    val preError = assertThrows(TriPhaseCodecException::class.java) {
                        codec.parsePreResponse(decoded, garbage)
                    }
                    assertTrue(preError.code in expectedFuzzErrors)
                    val postError = assertThrows(TriPhaseCodecException::class.java) {
                        codec.parsePostResponse(garbage)
                    }
                    assertTrue(postError.code in expectedFuzzErrors)
                }
            }
        }
    }

    private fun assertCodecError(expected: TriPhaseCodecError, block: () -> Unit) {
        val error = assertThrows(TriPhaseCodecException::class.java) { block() }
        assertEquals(expected, error.code)
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun request(
        extraProperties: String,
        data: ByteArray = "synthetic-document".encodeToByteArray(),
        algorithm: SigningAlgorithm = SigningAlgorithm.SHA256_WITH_RSA,
        format: SigningFormat = SigningFormat.CADES,
    ): NormalizedSignRequest {
        val copy = data.copyOf()
        val payload = MiniAppletPayloadCodec.encode(copy, extraProperties)
        copy.fill(0)
        return NormalizedSignRequest(
            requestId = UUID.fromString("00000000-0000-4000-8000-000000000010"),
            protocolId = JuntaTriPhaseAdapter.ID,
            context = SigningContext(
                profileId = "junta-andalucia",
                profileVersion = 1,
                origin = TrustedOrigin("https", "www.juntadeandalucia.es", 443),
                navigationId = NavigationId("00000000-0000-4000-8000-000000000020"),
                observedAt = Instant.parse("2026-07-12T00:00:00Z"),
            ),
            algorithm = algorithm,
            format = format,
            safeDescription = "Autenticación con certificado",
            payload = payload,
        )
    }

    private fun sign(preSign: PreSignResult): LocalSignature = preSign.withBytesToSign { input ->
        val result = JcaLocalSignatureEngine().sign(
            input = input,
            identity = identity,
            algorithm = SigningAlgorithm.SHA256_WITH_RSA,
        )
        (result as LocalSignatureResult.Success).signature
    }

    private fun String.queryParameters(): Map<String, String> = split('&').associate { pair ->
        pair.substringBefore('=') to pair.substringAfter('=', "")
    }

    private fun urlBase64(value: String): ByteArray =
        Base64.getUrlEncoder().encode(value.encodeToByteArray())
}
