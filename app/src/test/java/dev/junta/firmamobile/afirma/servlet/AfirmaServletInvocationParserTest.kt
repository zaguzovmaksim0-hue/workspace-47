package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import java.net.URLEncoder
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class AfirmaServletInvocationParserTest {
    @Test fun ordinaryInlineSigningNeedsNoSiteProfileAndUsesOfficialExplicitDefault() {
        accepted(sign()).use {
            assertEquals(AfirmaServletOperation.SIGN, it.operation)
            assertEquals("https://unknown.example", it.sourceOrigin)
            assertEquals("https://storage.example/StorageService", it.storageUrl.toString())
            assertEquals(SigningAlgorithm.SHA256_WITH_RSA, it.algorithm)
            assertTrue(it.detached)
            assertArrayEquals("payload".toByteArray(), it.payloadCopy())
        }
    }

    @Test fun knownPropertyCaseOrderAndLineEndingsAreNormalizedWithoutChangingMode() {
        for (props in listOf("mode=implicit", "mode : IMPLICIT\r\n", "# note\nmode implicit\n", "\r\nmode=implicit\r\n")) {
            accepted(sign(mapOf("format" to "CaDeS", "properties" to b64(props)))).use { assertFalse(it.detached) }
        }
        accepted(sign(mapOf("properties" to b64("mode=explicit")))).use { assertTrue(it.detached) }
        // Java Properties drops an escape before a non-special letter.
        accepted(sign(mapOf("properties" to b64("mode=imp\\licit")))).use { assertFalse(it.detached) }
    }

    @Test fun realCallerMetadataAndParameterOrderAreAccepted() {
        val raw = sign(mapOf("jvc" to "1.8", "ver" to "4", "op" to "sign", "aw" to "true", "appname" to "Sede", "dlgload" to "false"))
        val shuffled = raw.substringBefore('?') + "?" + raw.substringAfter('?').split('&').reversed().joinToString("&")
        accepted(shuffled).use { assertArrayEquals("payload".toByteArray(), it.payloadCopy()) }
    }

    @Test fun base64PlusAndUrlSafeAlphabetKeepTheActualBytes() {
        val payload = byteArrayOf(-5, -17, -1)
        val standard = Base64.getEncoder().encodeToString(payload)
        accepted(sign(mapOf("dat" to standard))).use { assertArrayEquals(payload, it.payloadCopy()) }
        accepted(sign(mapOf("dat" to Base64.getUrlEncoder().encodeToString(payload)))).use { assertArrayEquals(payload, it.payloadCopy()) }
        accepted(sign().replace("cGF5bG9hZA%3D%3D", standard)).use { assertArrayEquals(payload, it.payloadCopy()) }
    }

    @Test fun selectionHasNoSigningPayloadAndNoAutomaticCertificateFilter() {
        accepted(select()).use { assertEquals(AfirmaServletOperation.SELECT_CERTIFICATE, it.operation); assertEquals(0, it.dataSize) }
        accepted(select(mapOf("properties" to b64("filters=nonexpired:")))).use {
            assertFalse(it.requiresExactCertificate)
        }
        invalid(select(mapOf("dat" to "AA==")))
    }

    @Test fun duplicateDecodedKeysAndDuplicatePropertiesAreRejected() {
        invalid(sign() + "&%69d=Other")
        invalid(sign() + "&dat=AA%3D%3D")
        invalid(sign(mapOf("properties" to b64("mode=implicit\nmode=explicit"))))
    }

    @Test fun requestConstraintsAreNotSilentlyDropped() {
        for (props in listOf("policyIdentifier=1.2.3", "mode=unknown", "mode=implicit\ncontentTypeOid=1.2.3")) {
            unsupported(sign(mapOf("properties" to b64(props))))
        }
        // The hash-only form is now implemented; the original short payload
        // still must fail as malformed, not fall back to ordinary signing.
        assertEquals(AfirmaServletParseResult.Invalid("precalculated_hash_length"),
            AfirmaServletInvocationParser.parse(sign(mapOf("properties" to b64("precalculatedHashAlgorithm=SHA-256"))), "https://sede.example/form"))
        unsupported(sign(mapOf("mcv" to "99.0")))
        unsupported(sign(mapOf("stickycert" to "true")))
        unsupported(sign(mapOf("unknown" to "value")))
        unsupported(sign(mapOf("algorithm" to "SHA256withECDSA")))
        unsupported(sign(mapOf("format" to "XAdES-T")))
    }

    @Test fun mixedDataIsInvalidAndUnimplementedMultiOperationVariantsRemainUnsupported() {
        invalid(sign(mapOf("fileid" to "file123", "rtservlet" to "https://store.example/retrieve")))
        unsupported(sign(mapOf("dat" to "https://store.example/data")))
        unsupported(sign(mapOf("cop" to "cosign")))
        invalid(sign().replace("afirma://sign", "afirma://batch")) // A batch requires a structured descriptor, not arbitrary payload.
        unsupported(sign().replace("&dat=cGF5bG9hZA%3D%3D", ""))
    }

    @Test fun invalidSourcesAndUnsafeStorageTargetsCannotPrompt() {
        for (page in listOf("http://unknown.example", "https://user@unknown.example", "https://127.0.0.1", "javascript:foo")) {
            assertTrue(AfirmaServletInvocationParser.parse(sign(), page) is AfirmaServletParseResult.Invalid)
        }
        for (endpoint in listOf("http://storage.example/", "https://127.0.0.1/", "https://user@storage.example/", "https://storage.example/#fragment", "https://storage.example/?id=other")) {
            invalid(sign(mapOf("stservlet" to endpoint)))
        }
        accepted(sign(mapOf("stservlet" to "https://storage.example:8443/store?route=tenant"))).use {
            assertEquals("route=tenant", it.storageUrl.query)
        }
    }

    @Test fun sourceAndServletPortsRemainDistinctInConsentDetails() {
        for (port in listOf(8443, 4443)) {
            val parsed = AfirmaServletInvocationParser.parse(
                sign(mapOf("stservlet" to "https://storage.example:$port/store")),
                "https://unknown.example:$port/form?private=value#section")
            assertTrue(parsed.toString(), parsed is AfirmaServletParseResult.Accepted)
            (parsed as AfirmaServletParseResult.Accepted).invocation.use {
                assertEquals("https://unknown.example:$port", it.sourceOrigin)
                assertEquals(port, it.storageUrl.port)
            }
        }
        val standard = AfirmaServletInvocationParser.parse(sign(), "https://unknown.example:443/form")
            as AfirmaServletParseResult.Accepted
        standard.invocation.use { assertEquals("https://unknown.example", it.sourceOrigin) }
    }

    @Test fun malformedEncodingAndAmbiguousProtocolParametersAreInvalid() {
        for (suffix in listOf("&id=%ZZ", "&appname=%C3%28", "&appname=%0A", "&appname=%", "&=x", "&")) invalid(sign() + suffix)
        for (data in listOf("?", "a", "Zh==", "a===", "a b", "ab-_+/")) invalid(sign(mapOf("dat" to data)))
        invalid(sign(mapOf("op" to "selectcert")))
        invalid(sign(mapOf("v" to "3", "ver" to "4")))
        invalid(sign(mapOf("id" to "../escape")))
        invalid(sign(mapOf("key" to "too-short")))
    }

    @Test fun limitsAreCheckedBeforeDecodingUnboundedInput() {
        invalid(sign(mapOf("dat" to "A".repeat(NativeAfirmaLimits.DOCUMENT_BASE64_CHARS + 4))))
        invalid("afirma://sign?x=" + "a".repeat(NativeAfirmaLimits.URI_CHARS))
        invalid(sign() + (1..70).joinToString("") { "&field$it=x" })
    }

    @Test fun payloadOwnershipAndDiagnosticsDoNotExposeUriSecrets() {
        val parsed = accepted(sign())
        val first = parsed.payloadCopy(); first.fill(0)
        assertArrayEquals("payload".toByteArray(), parsed.payloadCopy())
        assertFalse(parsed.toString().contains("Session123")); assertFalse(parsed.toString().contains("12345678"))
        parsed.close(); parsed.close()
        assertThrows(IllegalStateException::class.java) { parsed.payloadCopy() }
    }

    @Test fun advancedAesCbcIsParsedWithoutFallingBackToLegacy() {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val iv = Base64.getEncoder().encodeToString(ByteArray(16) { (it + 32).toByte() })
        accepted(sign(mapOf("cipher" to b64("{\"iv\":\"$iv\",\"algo\":\"AES\",\"key\":\"$key\",\"legDes\":\"12345678\"}")))).use { invocation ->
            checkNotNull(invocation.cipherCopy()).use { cipher ->
                val wire = cipher.encode("data".toByteArray())
                assertFalse(wire.contains('.'))
                assertArrayEquals("data".toByteArray(), cipher.decode(wire))
            }
        }
    }

    @Test fun invalidOrUnknownAdvancedCipherNeverDowngradesToDes() {
        unsupported(sign(mapOf("cipher" to b64("{\"algo\":\"AES-GCM\",\"key\":\"AA==\",\"iv\":\"AA==\"}"))))
        invalid(sign(mapOf("cipher" to b64("{\"algo\":\"AES\",\"key\":\"AA==\",\"iv\":\"AA==\"}"))))
        invalid(sign(mapOf("cipher" to b64("{\"algo\":\"AES\",\"algo\":\"DES\"}"))))
        invalid(sign(mapOf("cipher" to b64("{\"algo\":\"AES\",\"legDes\":\"87654321\"}"))))
    }

    @Test fun propertyAndQueryKeyCaseDoesNotSilentlyChangeOfficialSemantics() {
        unsupported(sign(mapOf("properties" to b64("MODE=implicit"))))
        unsupported(sign(mapOf("properties" to b64("mode=explicit\nMODE=implicit"))))
        unsupported(sign(mapOf("FORMAT" to "CAdES")))
        unsupported(sign(mapOf("cipher" to b64("{\"ALGO\":\"AES\",\"key\":\"AA==\",\"iv\":\"AA==\"}"))))
    }

    @Test fun explicitlyDocumentedJavaAndJavaScriptLegacyKeyFieldsAreSupportedWithoutCaseFolding() {
        val key = Base64.getEncoder().encodeToString(ByteArray(32))
        val iv = Base64.getEncoder().encodeToString(ByteArray(16))
        for (legacyName in listOf("legDes", "legacydes")) {
            accepted(sign(mapOf("cipher" to b64("{\"algo\":\"AES\",\"key\":\"$key\",\"iv\":\"$iv\",\"$legacyName\":\"12345678\"}")))).use {
                assertNotNull(it.cipherCopy()?.also { value -> value.close() })
            }
        }
        invalid(sign(mapOf("cipher" to b64("{\"algo\":\"AES\",\"key\":\"$key\",\"iv\":\"$iv\",\"legDes\":\"12345678\",\"legacydes\":\"87654321\"}"))))
    }

    @Test fun cipherKeyAndIvBoundsKeepTheirExactRefusals() {
        for (keySize in listOf(16, 24, 32)) {
            accepted(sign(mapOf("cipher" to b64(cipherConfig(keySize, 16))))).use { invocation ->
                checkNotNull(invocation.cipherCopy()).use { cipher ->
                    val plaintext = "synthetic payload".toByteArray()
                    assertArrayEquals(plaintext, cipher.decode(cipher.encode(plaintext)))
                }
            }
        }
        for ((keySize, ivSize, reason) in listOf(
            Triple(15, 16, "malformed_input"),
            Triple(31, 16, "malformed_input"),
            Triple(33, 16, "invalid_base64"),
            Triple(32, 15, "malformed_input"),
            Triple(32, 17, "invalid_base64"),
        )) {
            assertEquals(
                AfirmaServletParseResult.Invalid(reason),
                AfirmaServletInvocationParser.parse(
                    sign(mapOf("cipher" to b64(cipherConfig(keySize, ivSize)))),
                    "https://unknown.example/",
                ),
            )
        }
    }

    @Test fun cipherConfigurationLimitIncludesJsonWhitespace() {
        val atLimit = cipherConfig(32, 16).padEnd(4096, ' ')
        accepted(sign(mapOf("cipher" to b64(atLimit)))).use { invocation ->
            checkNotNull(invocation.cipherCopy()).close()
        }
        assertEquals(
            AfirmaServletParseResult.Invalid("invalid_base64"),
            AfirmaServletInvocationParser.parse(
                sign(mapOf("cipher" to b64(atLimit + " "))), "https://unknown.example/",
            ),
        )
    }

    @Test fun percentEscapesStillConsumeThreeCharactersAndDecodeHexadecimal() {
        val encodedPayload = "cGF5bG9hZA%3D%3D"
        val escapedPayload = "%63%47%46%35%62%47%39%68%5a%41%3d%3D"
        accepted(sign().replace(encodedPayload, escapedPayload)).use {
            assertArrayEquals("payload".toByteArray(), it.payloadCopy())
        }
        for ((suffix, reason) in listOf(
            "&appname=%" to "malformed_input",
            "&appname=%ZZ" to "malformed_input",
            "&appname=%C3%28" to "malformed_input",
            "&appname=%0A" to "parameter_control",
        )) {
            assertEquals(
                AfirmaServletParseResult.Invalid(reason),
                AfirmaServletInvocationParser.parse(sign() + suffix, "https://unknown.example/"),
            )
        }
    }

    @Test fun refusalsKeepTheirPrecedenceBeforeCipherParsing() {
        for ((extra, expected) in listOf(
            mapOf("unknown" to "value") to AfirmaServletParseResult.Unsupported("unknown_parameter"),
            mapOf("v" to "3", "ver" to "4") to
                AfirmaServletParseResult.Invalid("conflicting_protocol_versions"),
            mapOf("key" to "short") to AfirmaServletParseResult.Invalid("invalid_legacy_key"),
        )) {
            assertEquals(
                expected,
                AfirmaServletInvocationParser.parse(
                    sign(extra + ("cipher" to "not-base64!")), "https://unknown.example/",
                ),
            )
        }
    }

    @Test fun retrievedRequestsKeepTheRecursiveRetrievalRefusal() {
        assertEquals(AfirmaServletParseResult.Unsupported("recursive_retrieval"),
            AfirmaServletInvocationParser.parseRetrieved(AfirmaServletOperation.SIGN,
                "https://page.example", mapOf("fileid" to "remote")))
    }

    @Test fun ifefCertificateFilterCombinationsAreAcceptedWithoutExactBinding() {
        accepted(sign(mapOf("properties" to b64("filters=nonexpired:true;authCert:true")))).use {
            assertFalse(it.requiresExactCertificate)
        }
        accepted(sign(mapOf("properties" to b64("filters=nonexpired:true;qualified:ABCDEF")))).use {
            assertFalse(it.requiresExactCertificate)
        }
    }

    @Test fun singularCertificateFilterKeyIsAccepted() {
        accepted(sign(mapOf("properties" to b64("filter=nonexpired:true;authCert:true")))).use {
            assertFalse(it.requiresExactCertificate)
        }
    }

    @Test fun conflictingCertificateFilterKeysAreInvalid() {
        invalid(sign(mapOf("properties" to b64(
            "filter=nonexpired:true\nfilters=authcert:true",
        ))))
    }

    @Test fun implementedAndUnimplementedCertificateFiltersKeepTheirRefusals() {
        unsupported(sign(mapOf("properties" to b64("filter=thumbprint:SHA-1:ABCDEF"))))
        unsupported(sign(mapOf("properties" to b64("filters.2=nonexpired:true"))))
        unsupported(sign(mapOf("properties" to b64("filter=nonexpired:true;ssl:true"))))
    }

    @Test fun miniAppletPageWithoutServletsStaysIncompleteAndItsKeyUsageFilterStaysUnsupported() {
        // Synthetic MiniApplet 1.5 shape after setServlets(null, null): the page sends no stservlet,
        // so there is nowhere to return a signature. Its key-usage filter is also not implemented.
        val properties = b64(
            "filters=keyusage.digitalsignature:true;nonexpired:\n" +
                "serverUrl=https://triphase.synthetic.example/TriPhaseSignatureService",
        )
        val miniApplet = linkedMapOf(
            "op" to "sign", "id" to "Session123", "key" to "12345678", "format" to "CAdES",
            "algorithm" to "SHA1withRSA", "properties" to properties, "dat" to b64("payload"),
        )
        assertEquals(AfirmaServletParseResult.Invalid("missing_storage_url"),
            AfirmaServletInvocationParser.parse(uri("sign", miniApplet), "https://sede.synthetic.example/firma"))
        val withStorage = miniApplet + ("stservlet" to "https://storage.example/StorageService")
        assertEquals(AfirmaServletParseResult.Unsupported("certificate_filter_not_implemented"),
            AfirmaServletInvocationParser.parse(uri("sign", withStorage), "https://sede.synthetic.example/firma"))
    }

    private fun cipherConfig(keySize: Int, ivSize: Int): String {
        val key = Base64.getEncoder().encodeToString(ByteArray(keySize))
        val iv = Base64.getEncoder().encodeToString(ByteArray(ivSize))
        return "{\"algo\":\"AES\",\"key\":\"$key\",\"iv\":\"$iv\"}"
    }

    private fun sign(extra: Map<String, String> = emptyMap()): String = uri("sign", linkedMapOf(
        "id" to "Session123", "stservlet" to "https://storage.example/StorageService", "key" to "12345678",
        "format" to "CAdES", "algorithm" to "SHA256withRSA", "dat" to b64("payload"),
    ) + extra)
    private fun select(extra: Map<String, String> = emptyMap()): String = uri("selectcert", linkedMapOf(
        "id" to "Session123", "stservlet" to "https://storage.example/StorageService", "key" to "12345678",
    ) + extra)
    private fun uri(operation: String, values: Map<String, String>) = "afirma://$operation?" + values.entries.joinToString("&") {
        it.key + "=" + URLEncoder.encode(it.value, "UTF-8").replace("+", "%20")
    }
    private fun b64(value: String) = Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun accepted(raw: String): AfirmaServletInvocation {
        val result = AfirmaServletInvocationParser.parse(raw, "https://unknown.example/form?token=not-shown#part")
        assertTrue(result.toString(), result is AfirmaServletParseResult.Accepted)
        return (result as AfirmaServletParseResult.Accepted).invocation
    }
    private fun invalid(raw: String) { assertTrue(AfirmaServletInvocationParser.parse(raw, "https://unknown.example/").toString(), AfirmaServletInvocationParser.parse(raw, "https://unknown.example/") is AfirmaServletParseResult.Invalid) }
    private fun unsupported(raw: String) { assertTrue(AfirmaServletInvocationParser.parse(raw, "https://unknown.example/").toString(), AfirmaServletInvocationParser.parse(raw, "https://unknown.example/") is AfirmaServletParseResult.Unsupported) }
}
