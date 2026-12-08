package dev.junta.firmamobile.afirma.servlet

import java.util.Base64
import java.net.URI
import java.net.URLEncoder
import dev.junta.firmamobile.signing.OpaqueRsaFixture
import dev.junta.firmamobile.signing.SigningAlgorithm
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.bouncycastle.cms.CMSSignedData
import org.junit.Assert.*
import org.junit.Test

class NativeCadesCounterSignOperationTest {
    private val f get() = NativeCadesCoSignFixtures

    @Test fun directCounterSignSendsOneApprovedNestedSignature() = runBlocking<Unit> {
        val prior = f.signed(false)
        val request = NativeCadesCoSignRequestTest.request(prior, "target=TrEe")
            .replace("afirma://cosign", "afirma://countersign")
        val parsed = AfirmaServletInvocationParser.parse(request, NativeCadesCoSignRequestTest.SOURCE)
            as AfirmaServletParseResult.Accepted
        var approvals = 0
        var sends = 0
        val operation = NativeAfirmaOperation(parsed.invocation, AfirmaResultTransport { _, _, wire ->
            assertEquals(1, approvals)
            sends++
            val parts = wire.split('|')
            assertEquals(2, parts.size)
            val result = AfirmaIntermediateCipher.decode(parts[1], null)
            try {
                assertNested(result)
            } finally { result.fill(0) }
            AfirmaDeliveryResult.ACKNOWLEDGED
        }, f.clock)
        try {
            assertEquals("countersign", operation.details.operation)
            assertEquals(NativeCounterSignScope(NativeCounterSignTarget.TREE, 1), operation.details.counterSignScope)
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, operation.execute(f.second.identity) { approvals++ })
            assertEquals(1, sends)
            assertEquals(1, approvals)
        } finally { operation.close(); prior.fill(0) }
    }

    @Test fun localBatchDoesNotSilentlyTurnCounterSignIntoDocumentSign() = runBlocking<Unit> {
        val prior = f.signed(true)
        val descriptor = NativeProtocolJson.encode(mapOf("algorithm" to "SHA256withRSA", "format" to "CAdES",
            "singlesigns" to listOf(
                mapOf("id" to "counter", "suboperation" to "countersign",
                    "datareference" to Base64.getEncoder().encodeToString(prior)),
                mapOf("id" to "bad", "suboperation" to "countersign",
                    "datareference" to Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))),
            )))
        val invocation = acceptedGeneral("batch", mapOf("id" to "CounterBatch123",
            "stservlet" to "https://storage.synthetic.example/put", "dat" to Base64.getEncoder().encodeToString(descriptor),
            "jsonbatch" to "true", "localBatchProcess" to "true"))
        var approvals = 0
        val operation = NativeMultiPhaseOperation(invocation, NativeSigningServiceTransport { _, _ ->
            error("Local batch must not contact a signing service")
        }, AfirmaResultTransport { _, _, wire ->
            assertEquals(1, approvals)
            val body = AfirmaIntermediateCipher.decode(wire, null)
            try {
                val rows = (NativeProtocolJson.parse(body)["signs"] as List<*>).map(NativeTriphaseCodec::objectValue)
                assertEquals(listOf("DONE_AND_SAVED", "ERROR_PRE"), rows.map { it["result"] })
                val result = Base64.getDecoder().decode(rows.first()["signature"] as String)
                try {
                    assertNull(CMSSignedData(result).signedContent)
                    assertNested(result)
                } finally { result.fill(0) }
                assertNull(rows.last()["signature"])
            } finally { body.fill(0) }
            AfirmaDeliveryResult.ACKNOWLEDGED
        }, f.clock)
        try {
            assertEquals(listOf(NativeCounterSignScope(NativeCounterSignTarget.LEAFS, 1),
                NativeCounterSignScope(NativeCounterSignTarget.LEAFS)),
                operation.details.batchReview!!.documents.map { it.counterSignScope })
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, operation.execute(f.second.identity) { approvals++ })
            assertEquals(1, approvals)
        } finally { operation.close(); prior.fill(0); descriptor.fill(0) }
    }

    @Test fun namedRemoteTargetsCannotReachNetworkOrPrivateKeyEvenThroughConstructedInvocations() =
        OpaqueRsaFixture.use { key ->
            val endpoint = URI("https://service.example/tri")
            val payload = "abc".toByteArray()
            var networkCalls = 0
            val service = NativeSigningServiceTransport { _, _ ->
                networkCalls++; error("Forbidden service call")
            }
            val storage = AfirmaResultTransport { _, _, _ ->
                networkCalls++; error("Forbidden storage call")
            }
            for (target in listOf("signers", "SIGNERS", "SiGnErS")) {
                val remote = NativeRemoteOptions("CAdES", endpoint, endpoint, mapOf("target" to target))
                val item = NativeBatchItem("one", "CAdES", "countersign", "YWJj", mapOf("target" to target))
                val batch = NativeBatchDescriptor(true, SigningAlgorithm.SHA256_WITH_RSA, false, listOf(item))
                val batchRemote = NativeRemoteOptions("batch", endpoint, endpoint, emptyMap(), batch)
                for ((op, options) in listOf(AfirmaServletOperation.COUNTERSIGN to remote,
                    AfirmaServletOperation.BATCH to batchRemote)) {
                    AfirmaServletInvocation(AfirmaServletMetadata(op, "https://portal.example", endpoint,
                        "Target123", null, SigningAlgorithm.SHA256_WITH_RSA, true, remoteOptions = options), payload).use {
                        assertThrows(IllegalArgumentException::class.java) {
                            NativeMultiPhaseOperation(it, service, storage, f.clock)
                        }
                    }
                }
            }
            assertEquals(0, networkCalls)
            assertEquals(0, key.initializations.get())
        }

    @Test fun stopOnErrorRejectsAnyInvalidLocalCounterBeforeConsent() = OpaqueRsaFixture.use { key ->
        val random = Random(0x15B)
        val prior = f.signed(false)
        val valid = mapOf("id" to "good", "format" to "CAdES", "suboperation" to "countersign",
            "datareference" to Base64.getEncoder().encodeToString(prior))
        val sign = mapOf("id" to "ordinary", "format" to "CAdES", "datareference" to "YWJj")
        repeat(24) {
            val invalid = mapOf("id" to "bad", "format" to "CAdES", "suboperation" to "countersign",
                "datareference" to Base64.getEncoder().encodeToString(random.nextBytes(random.nextInt(1, 30))))
            val descriptor = NativeProtocolJson.encode(mapOf("algorithm" to "SHA256withRSA",
                "stoponerror" to true, "singlesigns" to listOf(valid, sign, invalid).shuffled(random)))
            val fields = mapOf("id" to "CounterBatch123", "stservlet" to "https://storage.example/put",
                "dat" to Base64.getEncoder().encodeToString(descriptor), "jsonbatch" to "true",
                "localBatchProcess" to "true")
            val query = fields.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
            assertEquals(AfirmaServletParseResult.Invalid("invalid_local_countersign"),
                AfirmaServletInvocationParser.parse("afirma://batch?$query", "https://portal.example"))
        }
        assertEquals(0, key.initializations.get())
        prior.fill(0)
    }

    @Test fun mixedLocalBatchWithVisiblePadesIsRejectedBeforeConsentOrSigning() = OpaqueRsaFixture.use { key ->
        val prior = f.signed(false)
        val pdf = nativePadesFixture()
        val placement = mapOf("signaturePage" to "1", "signaturePositionOnPageLowerLeftX" to "10",
            "signaturePositionOnPageLowerLeftY" to "20", "signaturePositionOnPageUpperRightX" to "200",
            "signaturePositionOnPageUpperRightY" to "100")
        assertNotNull(NativePadesOptions.parse(placement)?.visiblePlacement)
        val counter = NativeBatchItem("counter", "CAdES", "countersign", url64(prior), emptyMap())
        val visible = NativeBatchItem("visible", "PAdES", "sign", url64(pdf), placement)
        val endpoint = URI("https://storage.example/put")
        var keyAccesses = 0
        val guarded = key.identity.gatedBy(object : dev.junta.firmamobile.certificate.PrivateKeyAccessGate {
            override fun <T> access(privateKey: java.security.PrivateKey, block: (java.security.PrivateKey) -> T): T {
                keyAccesses++
                error("Unapproved placement must not access the key")
            }
        })
        try {
            for (stop in listOf(false, true)) for (items in listOf(listOf(counter, visible), listOf(visible, counter))) {
                val rows = items.map { item ->
                    mapOf("id" to item.id, "format" to item.format, "suboperation" to item.operation,
                        "datareference" to item.dataReference, "extraparams" to url64(
                            item.extraProperties.entries.joinToString("\n") { "${it.key}=${it.value}" }.toByteArray()))
                }
                val descriptor = NativeProtocolJson.encode(mapOf("algorithm" to "SHA256withRSA",
                    "stoponerror" to stop, "singlesigns" to rows))
                val fields = mapOf("id" to "CounterBatch123", "stservlet" to endpoint.toString(),
                    "dat" to url64(descriptor), "jsonbatch" to "true", "localBatchProcess" to "true")
                val query = fields.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
                assertEquals(AfirmaServletParseResult.Unsupported("local_batch_visible_placement_not_approved"),
                    AfirmaServletInvocationParser.parse("afirma://batch?$query", "https://portal.example"))
                val batch = NativeBatchDescriptor(true, SigningAlgorithm.SHA256_WITH_RSA, stop, items)
                val remote = NativeRemoteOptions("batch", null, null, emptyMap(), batch, localBatch = true)
                AfirmaServletInvocation(AfirmaServletMetadata(AfirmaServletOperation.BATCH, "https://portal.example",
                    endpoint, "CounterBatch123", null, SigningAlgorithm.SHA256_WITH_RSA, true,
                    remoteOptions = remote), descriptor).use { invocation ->
                    assertThrows(IllegalArgumentException::class.java) {
                        NativeMultiPhaseOperation(invocation, NativeSigningServiceTransport { _, _ ->
                            error("Forbidden network")
                        }, AfirmaResultTransport { _, _, _ -> error("Forbidden upload") }, f.clock).use { op ->
                            runBlocking { op.execute(guarded) { error("Forbidden approval") } }
                        }
                    }
                }
            }
            assertEquals(0, keyAccesses)
            assertEquals(0, key.initializations.get())
        } finally { prior.fill(0); pdf.fill(0) }
    }

    private fun assertNested(encoded: ByteArray) {
        val cms = CMSSignedData(encoded)
        assertEquals(1, cms.signerInfos.size())
        assertEquals(1, cms.signerInfos.signers.single().counterSignatures.size())
        val history = checkNotNull(NativeCadesHistory.inspect(encoded, NativeCadesEngine.MAX_OUTPUT_BYTES))
        history.use { assertEquals(2, it.counts.total) }
    }
}
