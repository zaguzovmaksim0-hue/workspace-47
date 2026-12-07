package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.net.URLEncoder
import java.util.Base64
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class AfirmaCompatibilityPropertiesTest {
    private val page = "https://portal.example"
    private val fields = mapOf("id" to "Compat123", "stservlet" to "https://store.example/put")
    private val sign = fields + mapOf("format" to "CAdES", "algorithm" to "SHA256withRSA", "dat" to "YWJj")

    @Test fun foldedPayloadRoundTripsAndControlsAreRejectedFor500SeededCases() {
        val random = Random(4701)
        val controls = (0..159).map { it.toChar() }.filter { it.isISOControl() && it !in "\r\n" }
        repeat(500) {
            val bytes = ByteArray(60 + random.nextInt(512)).also(random::nextBytes)
            val alphabet = if (random.nextBoolean()) Base64.getEncoder() else Base64.getUrlEncoder()
            val encoder = if (random.nextBoolean()) alphabet else alphabet.withoutPadding()
            val encoded = encoder.encodeToString(bytes)
            val folded = encoded.chunked(if (random.nextBoolean()) 64 else 76)
                .joinToString(listOf("\r", "\n", "\r\n")[random.nextInt(3)])
            assertArrayEquals(bytes, BoundedBase64.decodeFolded(folded, bytes.size))
            assertThrows(IllegalArgumentException::class.java) { BoundedBase64.decode(folded, bytes.size) }
            accepted(parse("sign", sign + ("dat" to folded))).use { invocation ->
                assertArrayEquals(bytes, invocation.payloadCopy())
            }
            val index = random.nextInt(encoded.length)
            val corrupt = encoded.substring(0, index) + controls[random.nextInt(controls.size)] +
                encoded.substring(index)
            rejected(parse("sign", sign + ("dat" to corrupt)))
            assertThrows(IllegalArgumentException::class.java) { BoundedBase64.decodeFolded(corrupt, bytes.size) }
            assertThrows(IllegalArgumentException::class.java) { BoundedBase64.decodeFolded(folded, bytes.size - 1) }
        }
        for (invalid in listOf("Zg\r==", "AAAA\n\nAAAA", "\nAAAA", "AAAA\nZh==", "AA+/\nAA-_")) {
            assertThrows(IllegalArgumentException::class.java) { BoundedBase64.decodeFolded(invalid, 1024) }
        }
        rejected(parse("sign", sign + ("appname" to "a\r\nb")))
        rejected(parse("sign", sign + ("cipher" to "AAAA\r\nAAAA")))
        rejected(AfirmaServletInvocationParser.parse(uri("sign", sign) + "&%64at=YWJj", page))
        rejected(AfirmaServletInvocationParser.parse(uri("sign", sign + ("dat" to "AAAA%0AAAAA")), page))
    }

    @Test fun foldedPropertiesAndRetrievedXmlUseExactlyOneDecode() {
        val properties = "mode=implicit\n# " + "x".repeat(100)
        val folded = b64(properties.toByteArray()).chunked(64).joinToString("\r\n")
        val values = sign + ("properties" to folded)
        accepted(parse("sign", values)).use { assertFalse(it.detached) }
        val xml = "<sign>" + values.entries.joinToString("") {
            "<e k=\"" + it.key + "\" v=\"" + URLEncoder.encode(it.value, "UTF-8") + "\"/>"
        } + "</sign>"
        val retrieved = AfirmaConfigurationXml.parse(xml.toByteArray())
        accepted(AfirmaServletInvocationParser.parseRetrieved(retrieved.operation, page, retrieved.values)).use {
            assertFalse(it.detached)
            assertArrayEquals("abc".toByteArray(), it.payloadCopy())
        }
        rejected(parse("sign", sign + ("properties" to folded.replace("\r\n", "\t"))))
    }

    @Test fun metadataAndBatchBooleanMatrixFor500SeededCases() {
        val random = Random(4702)
        repeat(500) {
            val flag = listOf("true", "FALSE", "TrUe", "false", "yes", "1", "")[random.nextInt(7)]
            val valid = flag.equals("true", true) || flag.equals("false", true)
            val minimum = random.nextInt(8).toString()
            val descriptor = NativeProtocolJson.encode(mapOf(
                "algorithm" to "SHA256", "format" to "CAdES", "stoponerror" to flag,
                "singlesigns" to listOf(mapOf("id" to "a", "datareference" to "YWJj")),
            ))
            val parsedBatch = NativeBatchDescriptor.parse(descriptor, true)
            assertEquals(valid, parsedBatch != null)
            parsedBatch?.let { assertEquals(flag.equals("true", true), it.stopOnError) }
            val batch = fields + mapOf(
                "dat" to b64(descriptor).chunked(64).joinToString("\r\n"),
                "jsonbatch" to "TRUE", "localBatchProcess" to "TrUe", "needData" to flag,
                "sticky" to flag, "resetsticky" to flag, "minimumProtocolVersion" to minimum,
            )
            val result = parse("batch", batch)
            if (valid && minimum.toInt() in 1..4) accepted(result).close() else rejected(result)
            val external = AfirmaServletInvocationParser.parseExternal(uri("sign", sign + ("sticky" to flag)))
            if (valid) accepted(external).use { assertNotNull(it.externalContext) } else rejected(external)
        }
        for (mcv in listOf("1", "1.8", "4", "99.0")) rejected(parse("sign", sign + ("mcv" to mcv)))
        rejected(parse("sign", sign + ("stickycert" to "TRUE")))
    }

    @Test fun xmlBatchBooleansAndIndependentMetadataFlagsRetainStrictValues() {
        for (flag in listOf("true", "TRUE", "False", "false", "yes", "1", "falſe")) {
            val xml = "<signbatch algorithm='SHA256' stoponerror='$flag'>" +
                "<singlesign id='a'><datasource>YWJj</datasource><format>CAdES</format>" +
                "</singlesign></signbatch>"
            val descriptor = NativeBatchDescriptor.parse(xml.toByteArray(), false)
            when (flag) {
                "true", "TRUE" -> assertTrue(checkNotNull(descriptor).stopOnError)
                "False", "false" -> assertFalse(checkNotNull(descriptor).stopOnError)
                else -> assertNull(descriptor)
            }
        }
        for (name in listOf("sticky", "resetsticky")) {
            for (flag in listOf("yes", "1", "falſe", "true false", "")) {
                rejected(parse("sign", sign + (name to flag)))
            }
        }
        for (sticky in listOf("TRUE", "FALSE")) for (reset in listOf("TRUE", "FALSE")) {
            accepted(parse("sign", sign + mapOf("sticky" to sticky, "resetsticky" to reset))).close()
        }
    }

    @Test fun optionParityFor500SeededCases() {
        val random = Random(4703)
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        repeat(500) {
            val mode = listOf(null, "explicit", "IMPLICIT", "bad")[random.nextInt(4)]
            val policy = listOf(null, "FirmaAGE", "FirmaAGE18", "unknown")[random.nextInt(4)]
            val properties = buildMap {
                mode?.let { put("mode", it) }
                policy?.let { put("expPolicy", it) }
            }
            val result = parse("sign", sign + ("properties" to b64(NativeJavaProperties.encode(properties))))
            val options = runCatching { AfirmaServletInvocationParser.cadesOptions(properties, true, algorithm) }
            assertEquals(result is AfirmaServletParseResult.Accepted, options.isSuccess)
            if (options.isSuccess) accepted(result).use { invocation ->
                val expected = options.getOrThrow()
                assertEquals(invocation.detached, expected.detachedForSize(3))
                assertEquals(invocation.cadesPolicy?.identifier, expected.policy?.identifier)
            }
            val pdfResult = parse("sign", sign + mapOf(
                "format" to "PAdES", "dat" to b64("%PDF-1.7".toByteArray()),
                "properties" to b64(NativeJavaProperties.encode(properties)),
            ))
            val pades = NativePadesOptions.parseWithPolicy(properties)
            assertEquals(pdfResult is AfirmaServletParseResult.Accepted, pades != null)
            if (pades != null) accepted(pdfResult).use {
                assertEquals(it.padesOptions?.policy?.identifier, pades.policy?.identifier)
            }
        }
    }

    @Test fun numberedFiltersHaveOrBetweenGroupsAndAndWithinEachFor500SeededCases() {
        val random = Random(4704)
        val cert = nonExportableSyntheticIdentity().identity.certificate
        val another = freshConstraintIdentity().identity.certificate
        val encoded = b64(cert.encoded)
        val other = b64(another.encoded)
        repeat(500) {
            val a = random.nextBoolean()
            val b = random.nextBoolean()
            val c = random.nextBoolean()
            val wrongSerial = cert.serialNumber.add(java.math.BigInteger.ONE).toString(16)
            val clauses = listOf(
                "encodedcert:" + (if (a) encoded else other) + ";qualified:" +
                    (if (b) cert.serialNumber.toString(16) else wrongSerial),
                "encodedcert:" + (if (c) encoded else other),
            )
            val props = clauses.mapIndexed { index, clause -> "filters." + (index + 1) + "=" + clause }
                .joinToString("\n")
            accepted(parse("sign", sign + ("properties" to b64(props.toByteArray())))).use {
                assertEquals((a && b) || c, it.matchesCertificate(cert))
                assertTrue(it.requiresExactCertificate)
            }
        }
        for (props in listOf(
            "filters.1=encodedcert:$encoded\nfilters.2=unknown:true",
            "filters.1=encodedcert:$encoded\nfilters.2=nonexpired:false",
            "filters.1=encodedcert:$encoded\nfilters.3=authcert:true",
            "filters.1=encodedcert:$encoded\nfilter=authcert:true",
        )) rejected(parse("sign", sign + ("properties" to b64(props.toByteArray()))))
        val constraint = checkNotNull(NativeCertificateConstraint.parseGroups(listOf(
            "encodedcert:$encoded", "encodedcert:$other",
        )))
        val copy = constraint.copy()
        constraint.close()
        assertFalse(constraint.matches(cert))
        copy.use { assertTrue(it.matches(cert)); assertTrue(it.matches(another)) }
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun uri(operation: String, values: Map<String, String>) = "afirma://$operation?" +
        values.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, "UTF-8") }
    private fun parse(operation: String, values: Map<String, String>) =
        AfirmaServletInvocationParser.parse(uri(operation, values), page)
    private fun accepted(result: AfirmaServletParseResult): AfirmaServletInvocation {
        assertTrue(result.toString(), result is AfirmaServletParseResult.Accepted)
        return (result as AfirmaServletParseResult.Accepted).invocation
    }
    private fun rejected(result: AfirmaServletParseResult) {
        if (result is AfirmaServletParseResult.Accepted) result.invocation.close()
        assertFalse(result.toString(), result is AfirmaServletParseResult.Accepted)
    }
}
