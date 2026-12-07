package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.signing.jcaName
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NativeWireAlgorithmOperationTest {
    @Test
    fun reviewChangesAlgorithmAndInvalidatesEarlierConsentToken() = runBlocking<Unit> {
        val rsa = freshSyntheticIdentity()
        val ec = syntheticEcIdentity()
        var identity = rsa
        var prompt: AfirmaConsentPrompt? = null
        val owner = Any()
        val invocation = acceptedGeneral("sign", generalFields(byteArrayOf(1), "CAdES") + ("algorithm" to "SHA256"))
        val operation = NativeAfirmaOperation(invocation, AfirmaResultTransport { _, _, _ ->
            error("Review cannot send")
        }, generalClockFor(rsa))
        val controller = AfirmaConsentController(this, { o: Any, epoch -> o === owner && epoch == 1L },
            { identity }, { true }, { prompt = it }, { 1L })
        try {
            assertTrue(controller.offer(owner, 1, operation))
            val old = checkNotNull(prompt)
            assertTrue(old.canConfirm)
            assertEquals("SHA256withRSA", old.details.algorithm)
            identity = ec
            controller.refreshIdentity()
            val updated = checkNotNull(prompt)
            assertTrue(updated.canConfirm)
            assertEquals("SHA256withECDSA", updated.details.algorithm)
            assertNotEquals(old.token, updated.token)
            assertFalse(controller.confirm(old.token))
        } finally {
            controller.close()
        }
    }

    @Test
    fun localAndRemoteBatchAndTriphaseUseSameResolvedDigest() = runBlocking<Unit> {
        for ((index, digest) in listOf("SHA256", "SHA384", "SHA512").withIndex()) {
            val ec = syntheticEcIdentity(listOf("secp256r1", "secp384r1", "secp521r1")[index])
            val rsa = freshSyntheticIdentity()
            for ((identity, algorithm) in listOf(
                ec to SigningAlgorithm.valueOf(digest + "_WITH_ECDSA"),
                rsa to SigningAlgorithm.valueOf(digest + "_WITH_RSA"),
            )) for (wire in listOf(digest, digest + "withRSA")) {
                localBatch(identity, wire, algorithm)
                remoteBatch(identity, wire, algorithm, true)
                remoteBatch(identity, wire, algorithm, false)
                triphase(identity, wire, algorithm)
            }
        }
    }

    private suspend fun localBatch(identity: UnlockedIdentity, wire: String, algorithm: SigningAlgorithm) {
        val descriptor = jsonDescriptor(wire)
        val fields = batchFields(descriptor, true) + ("localBatchProcess" to "true")
        var stored: String? = null
        NativeMultiPhaseOperation(acceptedGeneral("batch", fields),
            NativeSigningServiceTransport { _, _ -> error("Local batch must not contact a service") },
            AfirmaResultTransport { _, _, result -> stored = result; AfirmaDeliveryResult.ACKNOWLEDGED },
            generalClockFor(identity)).use { op ->
            assertTrue(op.certificateCompatible(identity))
            assertEquals(algorithm.jcaName(), op.detailsForIdentity(identity).algorithm)
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, op.execute(identity) {})
            val report = NativeProtocolJson.parse(AfirmaIntermediateCipher.decode(checkNotNull(stored), null))
            val row = NativeTriphaseCodec.objectValue((report["signs"] as List<*>).single())
            assertEquals("DONE_AND_SAVED", row["result"])
            val cms = Base64.getDecoder().decode(row["signature"] as String)
            assertTrue(NativeCadesEngine(clock = generalClockFor(identity)).verify(
                cms, CONTENT, identity.certificate, algorithm, true))
        }
    }

    private suspend fun remoteBatch(identity: UnlockedIdentity, wire: String, algorithm: SigningAlgorithm, json: Boolean) {
        val descriptor = if (json) jsonDescriptor(wire) else
            """<signbatch algorithm="$wire"><singlesign id="doc"><datasource>YWJj</datasource><format>CAdES</format><suboperation>sign</suboperation></singlesign></signbatch>""".toByteArray()
        val fields = batchFields(descriptor, json) + mapOf(
            "batchpresignerurl" to "https://service.example/pre",
            "batchpostsignerurl" to "https://service.example/post")
        var calls = 0
        NativeMultiPhaseOperation(acceptedGeneral("batch", fields), NativeSigningServiceTransport { _, form ->
            val received = Base64.getUrlDecoder().decode(form.getValue(if (json) "json" else "xml"))
            val concrete = if (json) NativeProtocolJson.parse(received)["algorithm"]
                else NativeSigningXml.parse(received).documentElement.getAttribute("algorithm")
            assertEquals(algorithm.jcaName(), concrete)
            assertEquals(algorithm, checkNotNull(NativeBatchDescriptor.parse(received, json)).algorithm)
            if (++calls == 1) {
                val session = session()
                if (json) AfirmaRetrievedBytes(NativeProtocolJson.encode(mapOf(
                    "td" to NativeProtocolJson.parse(NativeTriphaseCodec.encodeJson(session)))))
                else AfirmaRetrievedBytes(checkNotNull(NativeTriphaseXml.encode(session)))
            } else {
                val bytes = Base64.getUrlDecoder().decode(form.getValue("tridata"))
                val signed = if (json) NativeTriphaseCodec.parseJson(NativeProtocolJson.parse(bytes))
                    else checkNotNull(NativeTriphaseXml.parse(bytes))
                verifyPk1(signed, identity, algorithm)
                AfirmaRetrievedBytes(if (json) """{"signs":[{"id":"doc","result":"DONE_AND_SAVED"}]}""".toByteArray()
                    else "<signs><sign id='doc'><result>OK</result></sign></signs>".toByteArray())
            }
        }, AfirmaResultTransport { _, _, _ -> AfirmaDeliveryResult.ACKNOWLEDGED }, generalClockFor(identity)).use { op ->
            assertTrue(op.certificateCompatible(identity))
            assertEquals(algorithm.jcaName(), op.detailsForIdentity(identity).algorithm)
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, op.execute(identity) {})
            assertEquals(2, calls)
        }
    }

    private suspend fun triphase(identity: UnlockedIdentity, wire: String, algorithm: SigningAlgorithm) {
        val invocation = acceptedGeneral("sign", generalFields(CONTENT, "CAdEStri") + mapOf(
            "algorithm" to wire, "serverurl" to "https://service.example/triphase"))
        var calls = 0
        NativeMultiPhaseOperation(invocation, NativeSigningServiceTransport { _, form ->
            assertEquals(algorithm.jcaName(), form["algo"])
            calls++
            if (form["op"] == "pre") {
                AfirmaRetrievedBytes(url64(checkNotNull(NativeTriphaseXml.encode(session()))).toByteArray())
            } else {
                val signed = checkNotNull(NativeTriphaseXml.parse(Base64.getUrlDecoder().decode(form.getValue("session"))))
                verifyPk1(signed, identity, algorithm)
                AfirmaRetrievedBytes(("OK NEWID=" + url64(CONTENT)).toByteArray())
            }
        }, AfirmaResultTransport { _, _, _ -> AfirmaDeliveryResult.ACKNOWLEDGED }, generalClockFor(identity)).use { op ->
            assertTrue(op.certificateCompatible(identity))
            assertEquals(algorithm.jcaName(), op.detailsForIdentity(identity).algorithm)
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, op.execute(identity) {})
            assertEquals(2, calls)
        }
    }

    private fun session() = NativeTriSession("CAdES", listOf(NativeTriSign("doc", null,
        mapOf("PRE" to Base64.getEncoder().encodeToString(CONTENT), "NEED_PRE" to "false"))))

    private fun verifyPk1(session: NativeTriSession, identity: UnlockedIdentity, algorithm: SigningAlgorithm) {
        val pk1 = Base64.getDecoder().decode(session.signs.single().parameters.getValue("PK1"))
        assertTrue(Signature.getInstance(algorithm.jcaName()).run {
            initVerify(identity.certificate.publicKey)
            update(CONTENT)
            verify(pk1)
        })
    }

    private fun jsonDescriptor(wire: String): ByteArray = NativeProtocolJson.encode(mapOf(
        "algorithm" to wire, "format" to "CAdES",
        "singlesigns" to listOf(mapOf("id" to "doc", "datareference" to "YWJj"))))

    private fun batchFields(bytes: ByteArray, json: Boolean) = mapOf(
        "id" to "Batch123", "stservlet" to "https://storage.example/put",
        "dat" to url64(bytes), "jsonbatch" to json.toString())

    companion object {
        private val CONTENT = "abc".toByteArray()
    }
}
