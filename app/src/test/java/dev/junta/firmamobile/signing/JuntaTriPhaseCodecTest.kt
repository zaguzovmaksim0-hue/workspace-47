package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.network.SafeNetworkUrlPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import java.util.Properties
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JuntaTriPhaseCodecTest {
    private val codec = JuntaTriPhaseCodec()
    private val padesCodec = JuntaTriPhaseCodec(
        expectedSigningFormat = SigningFormat.PADES, wireFormat = "pades", expectedSessionFormat = "PAdES",
    )
    private val identity = syntheticIdentity()

    @Test
    fun observedSinglePreAndPostWireContractRoundTrips() {
        val request = request(
            extraProperties = "filters=keyusage.digitalsignature:true;nonexpired:\nserverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}\n",
        )
        val decoded = codec.decodeRequest(request, identity.chain)
        val preRequest = codec.buildPreRequest(decoded)
        assertEquals(SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT, preRequest.url.uri.toASCIIString())
        val preParams = preRequest.withBody { it.decodeToString().queryParameters() }

        assertEquals("pre", preParams.getValue("op"))
        assertEquals("sign", preParams.getValue("cop"))
        assertEquals("CAdES", preParams.getValue("format"))
        assertEquals("SHA1withRSA", preParams.getValue("algo"))
        assertArrayEquals("synthetic-document".encodeToByteArray(), Base64.getUrlDecoder().decode(preParams.getValue("doc")))
        assertTrue(preParams.getValue("cert").isNotBlank())
        val serializedProperties = Properties().apply {
            load(
                String(
                    Base64.getUrlDecoder().decode(preParams.getValue("params")),
                    StandardCharsets.UTF_8,
                ).reader(),
            )
        }
        assertEquals(
            "keyusage.digitalsignature:true;nonexpired:",
            serializedProperties.getProperty("filters"),
        )
        assertEquals(
            SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT,
            serializedProperties.getProperty("serverUrl"),
        )

        val preResponse = urlBase64(
            """
            <xml><firmas format="CAdES">
              <firma Id="one"><param n="PRE">${standardBase64("pre-one")}</param><param n="NEED_PRE">true</param><param n="NEED_DATA">true</param></firma>
            </firmas></xml>
            """.trimIndent(),
        )
        val prepared = codec.parsePreResponse(decoded, preResponse)
        prepared.withBytesToSign { assertArrayEquals("pre-one".encodeToByteArray(), it) }

        val localSignature = sign(prepared)
        val expectedPk1 = localSignature.withBytes { it.copyOf() }
        preRequest.close()
        val postState = checkNotNull(prepared.consumeState(request))
        val postRequest = codec.buildPostRequest(postState, localSignature)
        postState.close()
        assertEquals(SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT, postRequest.url.uri.toASCIIString())
        val postParams = postRequest.withBody { it.decodeToString().queryParameters() }
        val sessionXml = String(Base64.getUrlDecoder().decode(postParams.getValue("session")), StandardCharsets.UTF_8)

        assertEquals("post", postParams.getValue("op"))
        assertArrayEquals("synthetic-document".encodeToByteArray(), Base64.getUrlDecoder().decode(postParams.getValue("doc")))
        assertTrue(sessionXml.contains(Base64.getEncoder().encodeToString(expectedPk1)))
        assertTrue(sessionXml.substringAfter("Id=\"one\"").substringBefore("</firma>").contains("n=\"PRE\""))

        val finalBytes = "synthetic-final-cades".encodeToByteArray()
        val final = codec.parsePostResponse("OK NEWID=${Base64.getUrlEncoder().encodeToString(finalBytes)}".encodeToByteArray())
        final.use { signature -> signature.withBytes { assertArrayEquals(finalBytes, it) } }
        assertThrows(IllegalStateException::class.java) { localSignature.withBytes {} }
        expectedPk1.fill(0)
        prepared.close()
        postRequest.close()
        request.close()
    }

    @Test
    fun legacyJav01ForwardsOriginalPropertiesToPreAndPost() {
        val endpoint = SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT
        val request = request(
            extraProperties =
                "filters=keyusage.digitalsignature:true;nonexpired:\n" +
                    "serverUrl=$endpoint\n" +
                    "documentId=synthetic-document-id\n",
        )
        val decoded = codec.decodeRequest(request, identity.chain)
        val pre = codec.buildPreRequest(decoded)
        val preProperties = pre.withBody { body ->
            body.decodeToString().queryParameters().getValue("params").decodeProperties()
        }

        assertEquals(endpoint, preProperties.getProperty("serverUrl"))
        assertEquals("synthetic-document-id", preProperties.getProperty("documentId"))
        assertEquals(
            "keyusage.digitalsignature:true;nonexpired:",
            preProperties.getProperty("filters"),
        )

        val preResponse = urlBase64(
            "<xml><firmas format=\"CAdES\"><firma Id=\"one\"><param n=\"PRE\">${standardBase64("pre-one")}</param><param n=\"NEED_PRE\">true</param></firma></firmas></xml>",
        )
        val prepared = codec.parsePreResponse(decoded, preResponse)
        val localSignature = sign(prepared)
        val state = checkNotNull(prepared.consumeState(request))
        val post = codec.buildPostRequest(state, localSignature)
        val postProperties = post.withBody { body ->
            body.decodeToString().queryParameters().getValue("params").decodeProperties()
        }

        assertEquals(endpoint, postProperties.getProperty("serverUrl"))
        assertEquals("synthetic-document-id", postProperties.getProperty("documentId"))
        assertEquals(
            "keyusage.digitalsignature:true;nonexpired:",
            postProperties.getProperty("filters"),
        )

        pre.close()
        post.close()
        state.close()
        prepared.close()
        request.close()
    }

    @Test
    fun duplicateCriticalPropertiesDoctypeMalformedAndOversizedResponsesFailClosed() {
        val duplicateServer = request(
            extraProperties = "serverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}\nserverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}\n",
        )
        assertEquals(
            TriPhaseCodecError.INVALID_REQUEST,
            assertThrows(TriPhaseCodecException::class.java) {
                codec.decodeRequest(duplicateServer, identity.chain)
            }.code,
        )
        duplicateServer.close()

        val validRequest = request(
            extraProperties = "serverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}\n",
        )
        val decoded = codec.decodeRequest(validRequest, identity.chain)
        val doctype = urlBase64("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><xml><firmas format=\"CAdES\"><firma><param n=\"PRE\">AA==</param></firma></firmas></xml>")
        assertEquals(
            TriPhaseCodecError.RESPONSE_FORMAT_INVALID,
            assertThrows(TriPhaseCodecException::class.java) { codec.parsePreResponse(decoded, doctype) }.code,
        )
        val duplicatePre = urlBase64("<xml><firmas format=\"CAdES\"><firma><param n=\"PRE\">AA==</param><param n=\"PRE\">AA==</param></firma></firmas></xml>")
        assertEquals(
            TriPhaseCodecError.RESPONSE_FORMAT_INVALID,
            assertThrows(TriPhaseCodecException::class.java) { codec.parsePreResponse(decoded, duplicatePre) }.code,
        )
        assertEquals(
            TriPhaseCodecError.RESPONSE_TOO_LARGE,
            assertThrows(TriPhaseCodecException::class.java) {
                codec.parsePreResponse(decoded, ByteArray(JuntaTriPhaseCodec.MAX_WIRE_RESPONSE_BYTES + 1))
            }.code,
        )
        val multiplePresigns = urlBase64(
            "<xml><firmas format=\"CAdES\"><firma><param n=\"PRE\">AA==</param></firma><firma><param n=\"PRE\">AA==</param></firma></firmas></xml>",
        )
        assertEquals(
            TriPhaseCodecError.RESPONSE_FORMAT_INVALID,
            assertThrows(TriPhaseCodecException::class.java) {
                codec.parsePreResponse(decoded, multiplePresigns)
            }.code,
        )
        decoded.close()
        validRequest.close()
    }

    @Test
    fun base64DialectsPropertiesAndNeedDataStaySourceCompatibleButNarrow() {
        val request = request(
            extraProperties = "serverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}\ndocumentId=remove-me\nmode=explicit\nnote=á\n",
            data = byteArrayOf(0xfb.toByte(), 0xff.toByte()),
        )
        val decoded = codec.decodeRequest(request, identity.chain)
        val preRequest = codec.buildPreRequest(decoded)
        var ownedBody: ByteArray? = null
        val params = preRequest.withBody { body ->
            ownedBody = body
            body.decodeToString().queryParameters()
        }

        assertEquals("-_8=", params.getValue("doc"))
        assertFalse(preRequest.withBody { it.decodeToString() }.contains("%3D"))
        val roundTripped = Properties().apply {
            load(Base64.getUrlDecoder().decode(params.getValue("params")).inputStream().reader(StandardCharsets.UTF_8))
        }
        assertEquals("explicit", roundTripped.getProperty("mode"))
        assertEquals("á", roundTripped.getProperty("note"))
        assertEquals(
            SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT,
            roundTripped.getProperty("serverUrl"),
        )
        assertEquals("remove-me", roundTripped.getProperty("documentId"))
        preRequest.close()
        assertTrue(checkNotNull(ownedBody).all { it == 0.toByte() })

        val preResponse = urlBase64(
            "<xml><firmas format=\"CAdES\"><firma Id=\"one\"><param n=\"PRE\">+/8=</param><param n=\"NEED_PRE\">false</param><param n=\"NEED_DATA\">false</param></firma></firmas></xml>",
        )
        val prepared = codec.parsePreResponse(decoded, preResponse)
        prepared.withBytesToSign {
            assertArrayEquals(byteArrayOf(0xfb.toByte(), 0xff.toByte()), it)
        }
        val localSignature = sign(prepared)
        val expectedPk1 = localSignature.withBytes { it.copyOf() }
        val postState = checkNotNull(prepared.consumeState(request))
        val post = codec.buildPostRequest(
            postState,
            localSignature,
        )
        postState.close()
        val postParams = post.withBody { it.decodeToString().queryParameters() }
        val session = Base64.getUrlDecoder().decode(postParams.getValue("session")).decodeToString()
        assertTrue(
            session.contains(
                "<param n=\"PK1\">${Base64.getEncoder().encodeToString(expectedPk1)}</param>",
            ),
        )
        assertFalse(session.contains("<param n=\"PRE\">"))
        assertEquals("-_8=", postParams.getValue("doc"))
        post.close()
        expectedPk1.fill(0)
        prepared.close()
        request.close()
    }

    @Test
    fun postResponseMustUseExactSuccessPrefixAndBoundedUrlBase64() {
        listOf(
            "OK",
            "OK OTHER=AAAA",
            "ERR-01:synthetic",
            "OK NEWID=%%%",
        ).forEach { response ->
            assertEquals(
                TriPhaseCodecError.RESPONSE_FORMAT_INVALID,
                assertThrows(TriPhaseCodecException::class.java) {
                    codec.parsePostResponse(response.encodeToByteArray())
                }.code,
            )
        }
    }

    @Test
    fun regionalWireMatrixPreservesTheDeclaredAlgorithmAcrossBothPhases() {
        val rng = Random(0x5EED173)
        val identities = listOf(identity, syntheticEcIdentity(), syntheticEcIdentity("secp384r1"), syntheticEcIdentity("secp521r1"))
        val cases = listOf(
            Triple(SigningAlgorithm.SHA1_WITH_RSA, 0, "SHA1withRSA"),
            Triple(SigningAlgorithm.SHA256_WITH_RSA, 0, "SHA256withRSA"),
            Triple(SigningAlgorithm.SHA384_WITH_RSA, 0, "SHA384withRSA"),
            Triple(SigningAlgorithm.SHA512_WITH_RSA, 0, "SHA512withRSA"),
            Triple(SigningAlgorithm.SHA256_WITH_ECDSA, 1, "SHA256withECDSA"),
            Triple(SigningAlgorithm.SHA384_WITH_ECDSA, 2, "SHA384withECDSA"),
            Triple(SigningAlgorithm.SHA512_WITH_ECDSA, 3, "SHA512withECDSA"),
        )
        cases.shuffled(rng).forEach { (algorithm, key, wireName) ->
            val owner = request(
                format = SigningFormat.PADES,
                extraProperties = "serverUrl=${SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT}\n",
                data = rng.nextBytes(rng.nextInt(1, 257)),
                algorithm = algorithm,
            )
            owner.use {
                checkWireRoundTrip(owner, identities[key], wireName, rng.nextBytes(48))
                identities.filterIndexed { index, _ -> index != key }.forEach { other ->
                    assertEquals(TriPhaseCodecError.INVALID_REQUEST, assertThrows(TriPhaseCodecException::class.java) {
                        padesCodec.decodeRequest(owner, other.chain).close()
                    }.code)
                }
            }
        }
    }

    private fun checkWireRoundTrip(owner: NormalizedSignRequest, signer: UnlockedIdentity, wire: String, challenge: ByteArray) {
        val decoded = padesCodec.decodeRequest(owner, signer.chain)
        padesCodec.buildPreRequest(decoded).use { req ->
            assertEquals(wire, req.withBody { it.decodeToString().queryParameters().getValue("algo") })
        }
        val value = Base64.getEncoder().encodeToString(challenge)
        val xml = """<xml><firmas format="PAdES"><firma Id="one"><param n="PRE">$value</param></firma></firmas></xml>"""
        padesCodec.parsePreResponse(decoded, urlBase64(xml)).use { pre ->
            val signed = pre.withBytesToSign { JcaLocalSignatureEngine().sign(it, signer, owner.algorithm) }
            val local = (signed as LocalSignatureResult.Success).signature
            checkNotNull(pre.consumeState(owner)).use { state ->
                padesCodec.buildPostRequest(state, local).use { req ->
                    assertEquals(wire, req.withBody { it.decodeToString().queryParameters().getValue("algo") })
                }
            }
        }
    }

    private fun request(
        extraProperties: String,
        data: ByteArray = "synthetic-document".encodeToByteArray(),
        algorithm: SigningAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
        format: SigningFormat = SigningFormat.CADES,
    ): NormalizedSignRequest {
        val payload = MiniAppletPayloadCodec.encode(data, extraProperties)
        data.fill(0)
        return NormalizedSignRequest(
            requestId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            protocolId = JuntaTriPhaseAdapter.ID,
            context = SigningContext(
                profileId = "junta-andalucia",
                profileVersion = 1,
                origin = TrustedOrigin("https", "www.juntadeandalucia.es", 443),
                navigationId = NavigationId("00000000-0000-4000-8000-000000000002"),
                observedAt = Instant.parse("2026-07-12T00:00:00Z"),
            ),
            algorithm = algorithm,
            format = format,
            safeDescription = "Autenticación con certificado",
            payload = payload,
        )
    }

    private fun String.queryParameters(): Map<String, String> = split('&').associate { pair ->
        pair.substringBefore('=') to pair.substringAfter('=', "")
    }

    private fun String.decodeProperties(): Properties = Properties().apply {
        load(Base64.getUrlDecoder().decode(this@decodeProperties).inputStream().reader(StandardCharsets.UTF_8))
    }

    private fun standardBase64(value: String): String =
        Base64.getEncoder().encodeToString(value.encodeToByteArray())

    private fun sign(preSign: PreSignResult): LocalSignature =
        preSign.withBytesToSign { input ->
            val result = JcaLocalSignatureEngine().sign(
                input = input,
                identity = identity,
                algorithm = SigningAlgorithm.SHA1_WITH_RSA,
            )
            (result as LocalSignatureResult.Success).signature
        }

    private fun urlBase64(value: String): ByteArray =
        Base64.getUrlEncoder().encode(value.encodeToByteArray())
}
