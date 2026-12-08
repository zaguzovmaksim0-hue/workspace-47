package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Failure
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Format
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Rejected
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class AutoFirmaFormatResolverTest {
    @Test fun pdfPrefixHasAnExactBoundAndDoesNotMutateInput() {
        for (offset in listOf(0, 1, 1019)) {
            val bytes = ByteArray(offset) + "%PDF-1.7".toByteArray()
            assertEquals(Format.PADES, AutoFirmaFormatResolver.resolve(bytes))
        }
        assertEquals(Format.CADES, AutoFirmaFormatResolver.resolve(ByteArray(1020) + "%PDF-".toByteArray()))
        assertEquals(Format.CADES, AutoFirmaFormatResolver.resolve("%PDF".toByteArray()))
    }

    @Test fun xmlRequiresACompleteDocumentAndSupportsUnicodeBomAndWhitespace() {
        val document = " \r\n<root xmlns='urn:fixture'>España</root>"
        for (bytes in listOf(
            document.toByteArray(),
            ("\uFEFF" + document).toByteArray(),
            utf16(document, true),
            utf16(document, false),
            "<?xml version='1.0'?><!-- comment --><root/>".toByteArray(),
        )) {
            assertEquals(Format.XADES, AutoFirmaFormatResolver.resolve(bytes))
        }
        for (text in listOf("<root>", "<a/><b/>", "<root>&missing;</root>", "plain <root/>", "  ")) {
            assertEquals(Format.CADES, AutoFirmaFormatResolver.resolve(text.toByteArray()))
        }
        assertEquals(Format.XADES, AutoFirmaFormatResolver.resolve("<FacturaeOther/>".toByteArray()))
        assertEquals(Format.XADES, AutoFirmaFormatResolver.resolve("<root><Facturae/></root>".toByteArray()))
    }

    @Test fun facturaeAndUnsafeXmlNeverFallBackToAnotherSigningFormat() {
        for (text in listOf("<Facturae/>", "<f:Facturae xmlns:f='urn:invoice'/>",
            "<?xml version='1.0'?><!-- invoice --><Facturae>%PDF-</Facturae>")) {
            for (bytes in listOf(text.toByteArray(), utf16(text, true), utf16(text, false))) {
                assertRejected(Failure.FACTURAE, bytes)
            }
        }
        assertRejected(Failure.UNSAFE_XML, "<!DOCTYPE a SYSTEM 'https://never.example/xxe'><a/>".toByteArray())
        assertRejected(Failure.EMPTY, ByteArray(0))
    }

    @Test fun seeded500CasesCoverClassificationDeterminismAndCosignAdmission() {
        val random = Random(0x4155544f)
        repeat(500) { index ->
            val value = random.nextInt(1_000_000)
            val whitespace = " ".repeat(random.nextInt(30))
            val xml = "$whitespace<r id='$value'>España</r>"
            val (bytes, expected) = when (index % 10) {
                0 -> (ByteArray(random.nextInt(1020)) + "%PDF-1.7\n$value".toByteArray()) to Format.PADES
                1 -> xml.toByteArray() to Format.XADES
                2 -> ("\uFEFF" + xml).toByteArray() to Format.XADES
                3 -> utf16(xml, random.nextBoolean()) to Format.XADES
                4 -> (byteArrayOf(0) + random.nextBytes(random.nextInt(1, 200))) to Format.CADES
                5 -> "<r>$value".toByteArray() to Format.CADES
                6 -> utf16("$whitespace<Facturae>$value</Facturae>", random.nextBoolean()) to null
                7 -> ByteArray(0) to null
                8 -> (ByteArray(1024 + random.nextInt(20)) + "%PDF-".toByteArray()) to Format.CADES
                else -> "ordinary text $value".toByteArray() to Format.CADES
            }
            val original = bytes.copyOf()
            repeat(2) {
                if (expected == null) {
                    assertRejected(if (bytes.isEmpty()) Failure.EMPTY else Failure.FACTURAE, bytes)
                } else {
                    assertEquals("case $index", expected, AutoFirmaFormatResolver.resolve(bytes))
                }
            }
            assertArrayEquals(original, bytes)
            val coSign = parse("cosign", bytes)
            if (expected == Format.PADES) {
                (coSign as AfirmaServletParseResult.Accepted).invocation.use { assertTrue(it.pdfCoSign) }
            } else {
                assertFalse("cosign case $index", coSign is AfirmaServletParseResult.Accepted)
            }
        }
    }

    @Test fun autoUsesExistingConcreteConsentAndRemoteWireFormat() {
        val fixtures = listOf(
            "%PDF-1.7".toByteArray() to "PAdES",
            "<root/>".toByteArray() to "XAdES",
            byteArrayOf(0, 1, 2) to "CAdES",
        )
        for ((bytes, format) in fixtures) {
            for (remote in listOf(false, true)) {
                val fields = generalFields(bytes, "aUtO") +
                    if (remote) mapOf("serverurl" to "https://service.example/tri") else emptyMap()
                val invocation = acceptedGeneral("sign", fields)
                nativeOperation(invocation).use { operation ->
                    assertTrue(checkNotNull(operation.details.format).contains(format))
                    assertEquals(bytes.size, operation.details.payloadBytes)
                    assertArrayEquals(bytes, invocation.payloadCopy())
                    if (remote) assertEquals(NativeRemoteOptions.wireFormat(format), invocation.remoteOptions?.format)
                }
            }
        }
        assertEquals(AfirmaServletParseResult.Invalid("empty_auto_payload"), parse("sign", ByteArray(0)))
        assertEquals(AfirmaServletParseResult.Unsupported("facturae_not_implemented"),
            parse("sign", "<Facturae/>".toByteArray()))
        assertEquals(AfirmaServletParseResult.Invalid("cades_signature_expected"), parse("countersign", byteArrayOf(1)))
    }

    @Test fun autoResolvesFormatAndWireAlgorithmBeforeConsentForRsaAndEc() {
        val rsa = freshSyntheticIdentity()
        val fixtures = listOf(
            "%PDF-1.7".toByteArray() to "PAdES",
            "<root/>".toByteArray() to "XAdES",
            byteArrayOf(0, 1, 2) to "CAdES",
        )
        val curves = listOf("secp256r1", "secp384r1", "secp521r1")
        for ((index, digest) in listOf("SHA256", "SHA384", "SHA512").withIndex()) {
            val ec = syntheticEcIdentity(curves[index])
            for ((bytes, format) in fixtures) for (remote in listOf(false, true)) {
                val fields = generalFields(bytes, "AUTO") +
                    if (remote) mapOf("serverurl" to "https://service.example/tri") else emptyMap()
                for (wire in listOf(digest, digest + "withRSA", digest + "withECDSA")) {
                    val invocation = acceptedGeneral("sign", fields + ("algorithm" to wire))
                    nativeOperation(invocation, clock = generalClockFor(rsa)).use { operation ->
                        assertTrue(checkNotNull(operation.details.format).contains(format))
                        assertTrue(operation.certificateCompatible(ec))
                        assertEquals(digest + "withECDSA", operation.detailsForIdentity(ec).algorithm)
                        assertEquals(!wire.endsWith("ECDSA"), operation.certificateCompatible(rsa))
                        if (!wire.endsWith("ECDSA")) {
                            assertEquals(digest + "withRSA", operation.detailsForIdentity(rsa).algorithm)
                        }
                    }
                }
            }
        }
    }

    @Test fun cadesCosignPreservesExistingSignaturePackagingUnderAuto() {
        for (detached in listOf(false, true)) {
            val bytes = NativeCadesCoSignFixtures.signed(detached)
            try {
                (parse("cosign", bytes) as AfirmaServletParseResult.Accepted).invocation.use {
                    assertTrue(it.cadesCoSign)
                    assertEquals(detached, it.detached)
                }
            } finally { bytes.fill(0) }
        }
    }

    @Test fun attachedCmsContainingPdfMagicStillCosignsAsCades() {
        val content = "%PDF-1.7 synthetic attachment".toByteArray()
        val signed = NativeCadesEngine(clock = NativeCadesCoSignFixtures.clock).sign(
            content, NativeCadesCoSignFixtures.first.identity, SigningAlgorithm.SHA256_WITH_RSA, false,
        ) as LocalSignatureResult.Success
        val bytes = signed.signature.use { it.withBytes(ByteArray::copyOf) }
        try {
            assertTrue(PdfPreviewSource.hasPdfHeaderInPrefix(bytes))
            (parse("cosign", bytes) as AfirmaServletParseResult.Accepted).invocation.use {
                assertTrue(it.cadesCoSign)
                assertFalse(it.detached)
            }
        } finally { bytes.fill(0) }
    }

    @Test fun seededAutoCounterSignDistinguishesCmsFromEmbeddedPdfAcrossRsaAndEc() {
        val random = Random(0x15A070)
        val rsa = freshSyntheticIdentity()
        val cases = listOf(rsa to SigningAlgorithm.SHA256_WITH_RSA,
            syntheticEcIdentity("secp256r1") to SigningAlgorithm.SHA256_WITH_ECDSA,
            syntheticEcIdentity("secp384r1") to SigningAlgorithm.SHA384_WITH_ECDSA,
            syntheticEcIdentity("secp521r1") to SigningAlgorithm.SHA512_WITH_ECDSA)
        for ((identity, algorithm) in cases) {
            val wire = with(NativeTriphaseCodec) { algorithm.wireName() }
            val engine = NativeCadesEngine(clock = generalClockFor(identity))
            for (offset in listOf(0, 1, 800) + List(12) { random.nextInt(0, 801) }) {
                val content = nativePadesFixture(ByteArray(offset) { 'x'.code.toByte() })
                for (detached in listOf(false, true)) {
                    val signed = engine.sign(content, identity, algorithm, detached) as LocalSignatureResult.Success
                    val bytes = signed.signature.use { it.withBytes(ByteArray::copyOf) }
                    try {
                        if (!detached) assertTrue(PdfPreviewSource.hasPdfHeaderInPrefix(bytes))
                        for (operation in listOf("cosign", "countersign")) {
                            acceptedGeneral(operation, generalFields(bytes, "AUTO") + ("algorithm" to wire)).use {
                                assertEquals(detached, it.detached)
                                assertNull(it.padesOptions)
                                assertArrayEquals(bytes, it.payloadCopy())
                                if (operation == "countersign") assertEquals(NativeCounterSignTarget.LEAFS, it.counterSignTarget)
                                else assertTrue(it.cadesCoSign)
                            }
                        }
                    } finally { bytes.fill(0) }
                }
                val fields = generalFields(content, "AUTO") + ("algorithm" to wire)
                val query = fields.entries.joinToString("&") {
                    "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}"
                }
                assertEquals(AfirmaServletParseResult.Unsupported("local_countersign_format_not_implemented"),
                    AfirmaServletInvocationParser.parse("afirma://countersign?$query", "https://portal.example/form"))
            }
            val unsafeXml = "<!DOCTYPE a [<!ENTITY x SYSTEM 'https://never.example/xxe'>]><a>%PDF-&x;</a>"
            for (input in listOf(unsafeXml.toByteArray(), utf16(unsafeXml, true), utf16(unsafeXml, false))) {
                assertEquals(AfirmaServletParseResult.Unsupported("unsafe_auto_xml"), parse("countersign", input))
            }
        }
    }

    private fun parse(operation: String, bytes: ByteArray): AfirmaServletParseResult {
        val query = generalFields(bytes, "AUTO").entries.joinToString("&") {
            "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}"
        }
        return AfirmaServletInvocationParser.parse("afirma://$operation?$query", "https://portal.example/form")
    }

    private fun assertRejected(failure: Failure, bytes: ByteArray) {
        assertEquals(failure, assertThrows(Rejected::class.java) {
            AutoFirmaFormatResolver.resolve(bytes)
        }.failure)
    }

    private fun utf16(text: String, littleEndian: Boolean): ByteArray =
        if (littleEndian) byteArrayOf(-1, -2) + text.toByteArray(Charsets.UTF_16LE)
        else byteArrayOf(-2, -1) + text.toByteArray(Charsets.UTF_16BE)
}
