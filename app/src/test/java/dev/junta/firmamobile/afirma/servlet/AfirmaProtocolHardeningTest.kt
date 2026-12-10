package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Failure
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Format
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Rejected
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.URLEncoder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Base64
import java.util.Date
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import org.bouncycastle.asn1.ASN1Boolean
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.oiw.OIWObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.tsp.MessageImprint
import org.bouncycastle.asn1.tsp.TimeStampReq
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class AfirmaProtocolHardeningTest {

    @Test
    fun signingXmlEnforcesStructuralBudgetForSmallPayloadsAndDeepNesting() {
        val wide = ("<r>" + "<e/>".repeat(20_001) + "</r>").toByteArray()
        assertTrue(wide.size < NativeAfirmaLimits.PHASE_METADATA_BYTES)
        assertThrows(IllegalArgumentException::class.java) {
            NativeSigningXml.parse(wide)
        }
        val deep = ("<a>".repeat(80) + "</a>".repeat(80)).toByteArray()
        assertTrue(deep.size < NativeAfirmaLimits.PHASE_METADATA_BYTES)
        assertThrows(IllegalArgumentException::class.java) {
            NativeSigningXml.parse(deep)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeSigningXml.parse("<ok/>".toByteArray(), preflight = false)
        }
        val valid = NativeSigningXml.parse("<ok><child/></ok>".toByteArray())
        assertEquals("ok", valid.documentElement.localName)
    }

    @Test
    fun pdfSignatureHistoryHandlesCommentsAndFormFeedWhitespaceInFooters() {
        val base = nativePadesFixture()
        val withComments = rewriteLastFooter(base, "\u000C% rev comment\n", " ".repeat(80) + "% eof comment\r\n")
        PDDocument.load(withComments).use { doc ->
            val history = NativePdfSignatureHistory.inspect(withComments, doc)
            assertNotNull(history)
            assertTrue(history!!.isEmpty())
        }

        val identity = freshSyntheticIdentity()
        val clock = generalClockFor(identity)
        val options = checkNotNull(NativePadesOptions.parseWithPolicy(emptyMap()))
        val signedResult = NativePadesEngine(clock).sign(
            base, identity, SigningAlgorithm.SHA256_WITH_RSA, options, false,
        ) as LocalSignatureResult.Success
        val signed = signedResult.signature.use { it.withBytes(ByteArray::copyOf) }
        try {
            val obfuscated = rewriteLastFooter(signed, "\u0000\u000C% hidden\n", "\u000C" + " ".repeat(70))
            val stripped = ByteArrayOutputStream().use { out ->
                PDDocument.load(obfuscated).use { doc ->
                    val acroForm = doc.documentCatalog.cosObject
                        .getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
                    acroForm?.setItem(COSName.FIELDS, COSArray())
                    acroForm?.isNeedToBeUpdated = true
                    doc.documentCatalog.cosObject.isNeedToBeUpdated = true
                    doc.saveIncremental(out)
                }
                out.toByteArray()
            }
            PDDocument.load(stripped).use { doc ->
                assertNull(NativePdfSignatureHistory.inspect(stripped, doc))
                assertNull(NativePdfSignatureHistory.inspectForVerification(stripped, doc))
            }
        } finally {
            signed.fill(0)
        }
    }

    @Test
    fun timestampIntegrityEnforcesDigestAllowlistAndNullOrAbsentParameters() {
        val revision = "pdf-revision-bytes".toByteArray()
        val generator = createTsaGenerator()

        val sha256Absent = buildTimestamp(generator, revision, NISTObjectIdentifiers.id_sha256, "SHA-256", null)
        assertTrue(NativePdfTimestampIntegrity.verify(sha256Absent, revision))

        val sha256Null = buildTimestamp(
            generator, revision, NISTObjectIdentifiers.id_sha256, "SHA-256", DERNull.INSTANCE,
        )
        assertTrue(NativePdfTimestampIntegrity.verify(sha256Null, revision))

        val sha384 = buildTimestamp(generator, revision, NISTObjectIdentifiers.id_sha384, "SHA-384", null)
        assertTrue(NativePdfTimestampIntegrity.verify(sha384, revision))

        val sha512 = buildTimestamp(generator, revision, NISTObjectIdentifiers.id_sha512, "SHA-512", null)
        assertTrue(NativePdfTimestampIntegrity.verify(sha512, revision))

        val sha1 = buildTimestamp(generator, revision, OIWObjectIdentifiers.idSHA1, "SHA-1", null)
        assertFalse(NativePdfTimestampIntegrity.verify(sha1, revision))

        val md5 = buildTimestamp(generator, revision, PKCSObjectIdentifiers.md5, "MD5", null)
        assertFalse(NativePdfTimestampIntegrity.verify(md5, revision))

        val badParams = buildTimestamp(
            generator, revision, NISTObjectIdentifiers.id_sha256, "SHA-256", ASN1Integer(1L),
        )
        assertFalse(NativePdfTimestampIntegrity.verify(badParams, revision))
    }

    @Test
    fun localBatchDoesNotPoisonBudgetAfterOversizedItemWhenStopOnErrorFalse() = runBlocking {
        val identity = freshSyntheticIdentity()
        val clock = generalClockFor(identity)
        val largeA = ByteArray(3_600_000) { (it and 0x7F).toByte() }
        val largeB = ByteArray(3_600_000) { ((it + 1) and 0x7F).toByte() }
        val small = "small-trailing-doc".toByteArray()
        val items = listOf(
            batchItem("large-1", "XAdES", "sign", largeA),
            batchItem("large-2", "XAdES", "sign", largeB),
            batchItem("small-3", "CAdES", "sign", small),
        )
        var outcomes: List<Map<String, Any?>> = emptyList()
        val operation = NativeMultiPhaseOperation(
            localBatchInvocation(items, stopOnError = false),
            NativeSigningServiceTransport { _, _ -> error("Local batch must not call remote service") },
            AfirmaResultTransport { _, _, wire ->
                val decoded = AfirmaIntermediateCipher.decode(wire, null)
                try {
                    outcomes = (NativeProtocolJson.parseBatchResult(decoded)["signs"] as List<*>)
                        .map(NativeTriphaseCodec::objectValue)
                } finally {
                    decoded.fill(0)
                }
                AfirmaDeliveryResult.ACKNOWLEDGED
            },
            clock,
        )
        try {
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, operation.execute(identity) {})
            assertEquals(
                listOf("DONE_AND_SAVED", "ERROR_PRE", "DONE_AND_SAVED"),
                outcomes.map { it["result"] },
            )
        } finally {
            operation.close()
        }
    }

    @Test
    fun localBatchConsentCountsXadesSignaturePolicyItems() {
        val xml = "<doc>hello</doc>".toByteArray()
        val items = listOf(
            batchItem("xades-age", "XAdES", "sign", xml, mapOf("expPolicy" to "FirmaAGE")),
            batchItem(
                "xades-explicit",
                "XAdES Enveloped",
                "sign",
                xml,
                mapOf("policyIdentifier" to "2.16.724.1.3.1.1.2.1.9"),
            ),
            batchItem("xades-cosign", "XAdES", "cosign", xml, mapOf("expPolicy" to "FirmaAGE")),
            batchItem("xades-plain", "XAdES", "sign", xml),
        )
        val operation = NativeMultiPhaseOperation(
            localBatchInvocation(items, stopOnError = false),
            NativeSigningServiceTransport { _, _ -> error("Must not call remote service") },
            AfirmaResultTransport { _, _, _ -> error("Must not upload") },
        )
        try {
            assertEquals(2, operation.details.signaturePolicyItems)
        } finally {
            operation.close()
        }
    }

    @Test
    fun formatResolverEnforcesXmlStructuralBudgetAndBoundedPrefixSniffing() {
        val deep = ("<a>".repeat(2_000) + "</a>".repeat(2_000)).toByteArray()
        val deepError = assertThrows(Rejected::class.java) {
            AutoFirmaFormatResolver.resolve(deep)
        }
        assertEquals(Failure.UNSAFE_XML, deepError.failure)

        val wide = ("<r>" + "<a/>".repeat(20_001) + "</r>").toByteArray()
        val wideError = assertThrows(Rejected::class.java) {
            AutoFirmaFormatResolver.resolve(wide)
        }
        assertEquals(Failure.UNSAFE_XML, wideError.failure)

        val lowerDoctype = "<!doctype a><a/>".toByteArray()
        val doctypeError = assertThrows(Rejected::class.java) {
            AutoFirmaFormatResolver.resolve(lowerDoctype)
        }
        assertEquals(Failure.UNSAFE_XML, doctypeError.failure)

        val paddedXml = (" ".repeat(5_000) + "<root>ok</root>").toByteArray()
        assertEquals(Format.XADES, AutoFirmaFormatResolver.resolve(paddedXml))
        assertTrue(AutoFirmaXmlEncoding.supportsLocalSigning(paddedXml))
        val paddedLatin1 = (" ".repeat(5_000) + "<?xml version='1.0' encoding='ISO-8859-1'?><r/>")
            .toByteArray(Charsets.ISO_8859_1)
        assertFalse(AutoFirmaXmlEncoding.supportsLocalSigning(paddedLatin1))
        val utf8Bom = byteArrayOf(-17, -69, -65) + "<?xml version='1.0' encoding='UTF-8'?><r/>".toByteArray()
        assertTrue(AutoFirmaXmlEncoding.supportsLocalSigning(utf8Bom))
        val utf16Le = byteArrayOf(-1, -2) + "<r/>".toByteArray(Charsets.UTF_16LE)
        assertFalse(AutoFirmaXmlEncoding.supportsLocalSigning(utf16Le))
        assertNull(AutoFirmaXmlEncoding.decodeCandidate("%PDF-1.7\nbody".toByteArray()))
    }

    @Test
    fun externalRetrievalReturnsFalseOnCancelledScopeAndCleansUpBeforeEntry() {
        val cancelledScope = CoroutineScope(Dispatchers.Unconfined + Job().apply { cancel() })
        var cancelledPrompt: ExternalAfirmaFetchPrompt? = null
        val cancelledRetrieval = ExternalAfirmaRetrieval(
            scope = cancelledScope,
            resolver = AfirmaRequestResolver { error("Must not resolve on cancelled scope") },
            canRespond = { true },
            onPrompt = { cancelledPrompt = it },
            onPrepared = { _, _ -> error("Must not prepare") },
            monotonicNanos = { 1_000L },
        )
        assertTrue(cancelledRetrieval.offer(deferredRequest("cancelled-${UUID.randomUUID()}")))
        val cancelledToken = checkNotNull(cancelledPrompt).token
        assertFalse(cancelledRetrieval.confirm(cancelledToken))
        assertEquals(AfirmaRetrievalProblem.CANCELLED, cancelledPrompt?.problem)
        assertFalse(cancelledPrompt?.loading == true)

        val queued = QueuedDispatcher()
        val parentJob = Job()
        val pausedScope = CoroutineScope(queued + parentJob)
        var pausedPrompt: ExternalAfirmaFetchPrompt? = null
        val pausedRetrieval = ExternalAfirmaRetrieval(
            scope = pausedScope,
            resolver = AfirmaRequestResolver { error("Must not resolve after pre-entry cancel") },
            canRespond = { true },
            onPrompt = { pausedPrompt = it },
            onPrepared = { _, _ -> error("Must not prepare") },
            monotonicNanos = { 1_000L },
        )
        assertTrue(pausedRetrieval.offer(deferredRequest("paused-${UUID.randomUUID()}")))
        val pausedToken = checkNotNull(pausedPrompt).token
        assertTrue(pausedRetrieval.confirm(pausedToken))
        assertTrue(pausedPrompt?.loading == true)
        parentJob.cancel()
        queued.runAll()
        assertEquals(AfirmaRetrievalProblem.CANCELLED, pausedPrompt?.problem)
        assertFalse(pausedPrompt?.loading == true)
    }

    private fun rewriteLastFooter(
        pdf: ByteArray,
        betweenKeywordAndOffset: String,
        betweenOffsetAndEof: String,
    ): ByteArray {
        val text = String(pdf, Charsets.ISO_8859_1)
        val match = Regex("startxref\\s+(\\d+)\\s+%%EOF").findAll(text).last()
        val replacement = "startxref${betweenKeywordAndOffset}${match.groupValues[1]}${betweenOffsetAndEof}%%EOF"
        val updated = text.substring(0, match.range.first) + replacement + text.substring(match.range.last + 1)
        return updated.toByteArray(Charsets.ISO_8859_1)
    }

    private fun createTsaGenerator(): TimeStampTokenGenerator {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Hardening Synthetic TSA")
        val cert = JcaX509v3CertificateBuilder(
            name, BigInteger.ONE, Date(0), Date(4_102_444_800_000L), name, key.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(key.private))
        val digest = JcaDigestCalculatorProviderBuilder().build()
        val signer = JcaSignerInfoGeneratorBuilder(digest).build(
            JcaContentSignerBuilder("SHA256withRSA").build(key.private), cert,
        )
        return TimeStampTokenGenerator(
            signer,
            digest.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            ASN1ObjectIdentifier("1.2.3.4"),
        ).apply { addCertificates(CollectionStore(listOf(cert))) }
    }

    private fun buildTimestamp(
        generator: TimeStampTokenGenerator,
        revision: ByteArray,
        oid: ASN1ObjectIdentifier,
        jcaDigest: String,
        params: ASN1Encodable?,
    ): ByteArray {
        val hash = MessageDigest.getInstance(jcaDigest).digest(revision)
        val algId = if (params == null) AlgorithmIdentifier(oid) else AlgorithmIdentifier(oid, params)
        val request = TimeStampRequest(
            TimeStampReq(MessageImprint(algId, hash), null, null, ASN1Boolean.TRUE, null),
        )
        return generator.generate(request, BigInteger.ONE, Date(1_767_225_600_000L)).encoded
    }

    private fun batchItem(
        id: String,
        format: String,
        operation: String,
        data: ByteArray,
        properties: Map<String, String> = emptyMap(),
    ): Map<String, String> = mapOf(
        "id" to id,
        "format" to format,
        "suboperation" to operation,
        "datareference" to url64(data),
        "extraparams" to url64(NativeJavaProperties.encode(properties)),
    )

    private fun localBatchInvocation(items: List<Map<String, String>>, stopOnError: Boolean) = acceptedGeneral(
        "batch",
        mapOf(
            "id" to "HardeningBatch1",
            "stservlet" to "https://storage.example/put",
            "jsonbatch" to "true",
            "localBatchProcess" to "true",
            "dat" to url64(
                NativeProtocolJson.encodeBatchDescriptor(
                    mapOf(
                        "algorithm" to "SHA256withRSA",
                        "stoponerror" to stopOnError,
                        "singlesigns" to items,
                    ),
                ),
            ),
        ),
    )

    private fun deferredRequest(fileId: String): AfirmaDeferredInvocation {
        val raw = "afirma://sign?fileid=${form(fileId)}&rid=Response" +
            "&rtservlet=${form("https://retrieve.example/get")}" +
            "&stservlet=${form("https://storage.example/put")}"
        return (AfirmaServletInvocationParser.parseExternal(raw) as AfirmaServletParseResult.Deferred).invocation
    }

    private fun url64(bytes: ByteArray): String = Base64.getUrlEncoder().encodeToString(bytes)
    private fun form(value: String): String = URLEncoder.encode(value, "UTF-8")

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runAll() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }
}
