package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.jcaName
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExternalAfirmaRetrievalTest {
    @Test fun seededEncryptedAndHostileRequestsPreserveTheExternalBoundary() = runBlocking {
        val random = Random(0x5A1F_2026)
        repeat(600) { index ->
            val file = "File-${random.nextInt(Int.MAX_VALUE)}"
            val payload = random.nextBytes(random.nextInt(1, 128))
            val key = random.nextInt(10_000_000, 99_999_999).toString()
            val variant = index % 6
            val inner = when (variant) {
                1 -> mapOf("fileid" to "Nested", "rtservlet" to RETRIEVE)
                2 -> mapOf("properties" to b64("headless=true".toByteArray()))
                3 -> mapOf("stservlet" to "https://other.example/store")
                4 -> mapOf("id" to "different")
                else -> emptyMap()
            }
            val request = deferred(file, "&key=$key")
            val response = if (variant == 5) "0.!!!!".toByteArray()
                else AfirmaIntermediateCipher.encode(xml(payload, inner).toByteArray(), key).toByteArray()
            var fetches = 0
            var preparations = 0
            val resolver = AfirmaDeferredResolver(
                transport = AfirmaRequestTransport { endpoint, id ->
                    assertEquals(URI(RETRIEVE), endpoint); assertEquals(file, id); fetches++
                    AfirmaRetrievedBytes(response)
                },
                operationFactory = {
                    preparations++
                    assertNull(it.sourceOrigin)
                    assertSame(request.externalContext, it.externalContext)
                    assertArrayEquals(payload, it.payloadCopy())
                    assertEquals(URI(STORAGE), it.storageUrl)
                    TestOperation(it)
                },
                parsingDispatcher = Dispatchers.Unconfined,
            )
            if (variant == 0) {
                resolver.resolve(request).use {
                    assertEquals("https://retrieve.example/get", it.details.externalContext!!.retrievalDisplay)
                    assertEquals("https://storage.example/put", it.details.destination)
                    assertEquals("sign", it.details.operation)
                }
                assertEquals(1, preparations)
            } else {
                val expected = if (variant in 1..2) AfirmaRetrievalProblem.UNSUPPORTED else AfirmaRetrievalProblem.INVALID
                expectProblem(expected) { resolver.resolve(request) }
                assertEquals(0, preparations)
            }
            assertEquals(1, fetches)
            assertTrue(response.all { it == 0.toByte() })
        }
    }

    @Test fun aesCbcAndExplicitPlaintextMatchExistingCarrierContract() = runBlocking {
        val payload = "signed document".toByteArray()
        val key = ByteArray(16) { (it + 1).toByte() }
        val iv = ByteArray(16) { (it + 2).toByte() }
        val cipherJson = """{"algo":"AES","key":"${b64(key)}","iv":"${b64(iv)}"}"""
        val response = AfirmaAesParameters(key, iv).use { it.encode(xml(payload).toByteArray()).toByteArray() }
        val encrypted = deferred("aes", "&cipher=${form(b64(cipherJson.toByteArray()))}")
        for ((request, wire) in listOf(encrypted to response, deferred("plain") to xml(payload).toByteArray())) {
            val resolver = AfirmaDeferredResolver(AfirmaRequestTransport { _, _ -> AfirmaRetrievedBytes(wire) },
                operationFactory = { TestOperation(it) }, parsingDispatcher = Dispatchers.Unconfined)
            resolver.resolve(request).use { assertSame(request.externalContext, it.details.externalContext) }
            assertTrue(wire.all { it == 0.toByte() })
        }
        key.fill(0); iv.fill(0)
    }

    @Test fun retrievedCadesResolvesAndSignsWithAllSupportedEcCurves() = runBlocking<Unit> {
        val curves = listOf("secp256r1", "secp384r1", "secp521r1")
        val digests = listOf("SHA256", "SHA384", "SHA512")
        for ((curve, digest) in curves.zip(digests)) {
            val identity = syntheticEcIdentity(curve)
            val algorithm = SigningAlgorithm.valueOf(digest + "_WITH_ECDSA")
            val clock = generalClockFor(identity)
            for (wireAlgorithm in listOf(digest, digest + "withRSA", algorithm.jcaName())) {
                val payload = "retrieved-$curve-$wireAlgorithm".toByteArray()
                val request = deferred("ec-$curve-$wireAlgorithm")
                val wire = xml(payload, mapOf("algorithm" to wireAlgorithm,
                    "properties" to b64("mode=explicit".toByteArray()))).toByteArray()
                var uploads = 0
                var approved = false
                val resolver = AfirmaDeferredResolver(
                    AfirmaRequestTransport { endpoint, id ->
                        assertEquals(URI(RETRIEVE), endpoint)
                        assertEquals(request.fileId, id)
                        AfirmaRetrievedBytes(wire)
                    },
                    operationFactory = { invocation ->
                        NativeAfirmaOperation(invocation, AfirmaResultTransport { endpoint, id, result ->
                            assertTrue(approved)
                            assertEquals(URI(STORAGE), endpoint)
                            assertEquals("Response", id)
                            val parts = result.split('|')
                            assertEquals(2, parts.size)
                            assertArrayEquals(identity.certificate.encoded,
                                AfirmaIntermediateCipher.decode(parts[0], "87654321"))
                            val cms = AfirmaIntermediateCipher.decode(parts[1], "87654321")
                            assertTrue(NativeCadesEngine(clock = clock).verify(
                                cms, payload, identity.certificate, algorithm, true))
                            uploads++
                            AfirmaDeliveryResult.ACKNOWLEDGED
                        }, clock)
                    },
                    parsingDispatcher = Dispatchers.Unconfined,
                )
                resolver.resolve(request).use { operation ->
                    assertSame(request.externalContext, operation.details.externalContext)
                    assertEquals(0, uploads)
                    assertTrue(operation.certificateCompatible(identity))
                    assertEquals(algorithm.jcaName(), operation.detailsForIdentity(identity).algorithm)
                    assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, operation.execute(identity) {
                        approved = true
                    })
                    assertEquals(1, uploads)
                }
                assertTrue(wire.all { it == 0.toByte() })
            }
        }
    }

    @Test fun invalidEndpointsAndKeysAreRefusedBeforeTransport() {
        for (endpoint in listOf("http://retrieve.example/get", "https://127.0.0.1/get", "https://[::1]/get",
            "https://192.168.1.1/get", "https://a.local/get", "https://a.localhost/get",
            "https://retrieve.example/get?%6fP=put", "https://retrieve.example/get?v=1_0",
            "https://retrieve.example/get?id=x", "https://retrieve.example/get?dat=x")) {
            for (field in listOf("rtservlet", "stservlet")) {
                val safe = if (field == "rtservlet") RETRIEVE else STORAGE
                assertTrue(AfirmaServletInvocationParser.parseExternal(raw("test").replace(form(safe), form(endpoint)))
                    is AfirmaServletParseResult.Invalid)
            }
        }
        for (extra in listOf("&key=123", "&key=1234567890123456", "&key=1234567%00", "&cipher=!!!!")) {
            assertTrue(AfirmaServletInvocationParser.parseExternal(raw("test") + extra) is AfirmaServletParseResult.Invalid)
        }
        for (id in listOf("", "a/b", "a".repeat(129))) {
            assertTrue(AfirmaServletInvocationParser.parseExternal(raw(id)) is AfirmaServletParseResult.Invalid)
        }
    }

    @Test fun boundedErrorAndOversizedResponseNeverPrepare() = runBlocking {
        val responses = listOf(
            "ERR-06".toByteArray() to AfirmaRetrievalProblem.UNAVAILABLE,
            ByteArray(AfirmaDeferredInvocation.MAX_WIRE_BYTES + 1) to AfirmaRetrievalProblem.TOO_LARGE,
        )
        for ((wire, problem) in responses) {
            val resolver = AfirmaDeferredResolver(AfirmaRequestTransport { _, _ -> AfirmaRetrievedBytes(wire) },
                operationFactory = { error("must not prepare") }, parsingDispatcher = Dispatchers.Unconfined)
            expectProblem(problem) { resolver.resolve(deferred("error", "&key=12345678")) }
            assertTrue(wire.all { it == 0.toByte() })
        }
    }

    @Test fun fetchApprovalDoesNotReadIdentityOrSignAndNewConsentKeepsAdmission() {
        var fetch: ExternalAfirmaFetchPrompt? = null
        var consent: AfirmaConsentPrompt? = null
        var fetches = 0
        var identityReads = 0
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        val resolver = AfirmaDeferredResolver(
            AfirmaRequestTransport { _, _ ->
                fetches++
                AfirmaRetrievedBytes(xml("payload".toByteArray()).toByteArray())
            }, operationFactory = { TestOperation(it) }, parsingDispatcher = Dispatchers.Unconfined)
        val controller = ExternalAfirmaController(scope, { true }, { identityReads++; null },
            prepare = { error("direct preparation is not retrieval") }, onPrompt = { consent = it },
            fetchSupport = ExternalAfirmaFetchSupport(resolver, onPrompt = { fetch = it }))
        val raw = raw(UUID.randomUUID().toString())
        assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(raw))
        val token = fetch!!.token
        assertEquals("https://retrieve.example/get", fetch!!.retrieval)
        assertEquals("https://storage.example/put", fetch!!.destination)
        assertEquals(0, fetches); assertEquals(0, identityReads); assertNull(consent)
        assertFalse(controller.confirm(token))
        assertEquals(ExternalAfirmaReceiveResult.BUSY, controller.receiveResult(raw))
        assertTrue(controller.retrieval.confirm(token))
        assertEquals(1, fetches)
        assertNull(fetch)
        assertTrue(controller.hasPending)
        assertNotNull(consent)
        assertNotEquals(token, consent!!.token)
        assertFalse(controller.confirm(consent!!.token))
        assertEquals(AfirmaConsentProblem.LOCKED, consent!!.problem)
        assertEquals("https://retrieve.example/get", consent!!.details.externalContext!!.retrievalDisplay)
        assertFalse(controller.retrieval.confirm(token))
        controller.dismiss(consent!!.token)
        assertFalse(controller.hasPending)
        controller.close()
    }

    @Test fun backgroundCancelsFetchAndLateResponseCannotReachSigningReview() {
        var fetch: ExternalAfirmaFetchPrompt? = null
        val response = CompletableDeferred<AfirmaRetrievedBytes>()
        var prepares = 0
        val resolver = AfirmaDeferredResolver(AfirmaRequestTransport { _, _ -> response.await() },
            operationFactory = { prepares++; TestOperation(it) }, parsingDispatcher = Dispatchers.Unconfined)
        val controller = ExternalAfirmaController(CoroutineScope(Dispatchers.Unconfined + Job()), { true },
            { error("no identity") }, { error("no inline operation") }, { assertNull(it) },
            fetchSupport = ExternalAfirmaFetchSupport(resolver, onPrompt = { fetch = it }))
        val request = raw(UUID.randomUUID().toString())
        assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(request))
        val token = fetch!!.token
        assertTrue(controller.retrieval.confirm(token))
        assertTrue(fetch!!.loading)
        controller.onBackground()
        assertNull(fetch); assertFalse(controller.hasPending)
        assertFalse(controller.retrieval.confirm(token))
        response.cancel()
        controller.onForeground()
        assertEquals(0, prepares)
        assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(request))
        assertFalse(controller.retrieval.confirm(fetch!!.token)) // destructive-read replay
        assertEquals(AfirmaRetrievalProblem.UNAVAILABLE, fetch!!.problem)
        controller.close()
    }

    @Test fun lockBetweenConfirmationAndNetworkStartPreventsResolver() {
        var unlocked = true
        var fetch: ExternalAfirmaFetchPrompt? = null
        var calls = 0
        val controller = ExternalAfirmaController(CoroutineScope(Dispatchers.Unconfined + Job()), { unlocked },
            { error("identity forbidden") }, { error("inline forbidden") }, { assertNull(it) },
            fetchSupport = ExternalAfirmaFetchSupport(AfirmaRequestResolver {
                calls++
                error("network forbidden")
            }, onPrompt = {
                fetch = it
                if (it?.loading == true) unlocked = false
            }))
        assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(raw(UUID.randomUUID().toString())))
        val token = fetch!!.token
        assertFalse(controller.retrieval.confirm(token))
        assertEquals(0, calls)
        assertEquals(AfirmaRetrievalProblem.CANCELLED, fetch!!.problem)
        unlocked = true
        assertFalse(controller.retrieval.confirm(token))
        controller.close()
    }

    @Test fun registeredDialogFocusAllowsFetchButLockBeforeHandoffRejectsAndClosesResult() {
        var activity = true
        var dialog = false
        var unlocked = true
        var fetch: ExternalAfirmaFetchPrompt? = null
        var calls = 0
        var closed = 0
        val window = Any()
        val lease = ExternalAfirmaOwnerLease({ unlocked }, { activity })
        assertTrue(lease.acquire())
        val resolver = AfirmaDeferredResolver(
            AfirmaRequestTransport { _, _ ->
                calls++
                AfirmaRetrievedBytes(xml("payload".toByteArray()).toByteArray())
            }, operationFactory = {
                unlocked = false
                TestOperation(it) { closed++ }
            }, parsingDispatcher = Dispatchers.Unconfined)
        val controller = ExternalAfirmaController(CoroutineScope(Dispatchers.Unconfined + Job()), lease::valid,
            { error("identity forbidden after lock") }, { error("inline forbidden") }, { assertNull(it) },
            fetchSupport = ExternalAfirmaFetchSupport(resolver, onPrompt = { fetch = it }))
        assertEquals(ExternalAfirmaReceiveResult.OFFERED, controller.receiveResult(raw(UUID.randomUUID().toString())))
        val token = fetch!!.token
        lease.expectDialog()
        lease.register(lease.generation!!, window) { dialog }
        activity = false
        assertFalse(lease.valid())
        dialog = true
        lease.windowChanged(lease.generation!!, window)
        assertTrue(lease.ownsFocusedDialog(lease.generation!!, window))
        assertTrue(controller.retrieval.confirm(token))
        assertEquals(1, calls)
        assertEquals(1, closed)
        assertEquals(AfirmaRetrievalProblem.CANCELLED, fetch!!.problem)
        controller.onBackground()
        assertTrue(lease.revoke())
        unlocked = true
        assertFalse(controller.retrieval.confirm(token))
        controller.close()
    }

    private class TestOperation(private val invocation: AfirmaServletInvocation,
        private val onClose: () -> Unit = {}) : PreparedAfirmaOperation {
        override val details = AfirmaConsentDetails(null, "https://storage.example/put", "sign", "CAdES", "SHA256withRSA",
            invocation.dataSize, MessageDigest.getInstance("SHA-256").digest(invocation.payloadCopy())
                .joinToString("") { "%02x".format(it) }, externalContext = invocation.externalContext)
        override fun certificateCompatible(identity: UnlockedIdentity) = true
        override suspend fun execute(identity: UnlockedIdentity, authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult =
            error("fetch must not sign")
        override fun close() { invocation.close(); onClose() }
    }

    private suspend fun expectProblem(expected: AfirmaRetrievalProblem, resolve: suspend () -> PreparedAfirmaOperation) {
        try {
            resolve().close()
            fail("Expected $expected")
        } catch (error: AfirmaRetrievalException) {
            assertEquals(expected, error.problem)
        }
    }

    private fun deferred(fileId: String, extra: String = "") =
        (AfirmaServletInvocationParser.parseExternal(raw(fileId) + extra) as AfirmaServletParseResult.Deferred).invocation

    private fun raw(fileId: String) = "afirma://sign?fileid=${form(fileId)}&rid=Response" +
        "&rtservlet=${form(RETRIEVE)}&stservlet=${form(STORAGE)}"

    private fun xml(payload: ByteArray, extra: Map<String, String> = emptyMap()) = "<sign>" + (linkedMapOf(
        "id" to "Response", "stservlet" to STORAGE, "key" to "87654321", "format" to "CAdES",
        "algorithm" to "SHA256withRSA", "dat" to b64(payload),
    ) + extra).entries.joinToString("") { "<e k='${it.key}' v='${form(it.value)}'/>" } + "</sign>"

    private fun b64(value: ByteArray) = Base64.getUrlEncoder().encodeToString(value)
    private fun form(value: String) = URLEncoder.encode(value, "UTF-8")

    private companion object {
        const val RETRIEVE = "https://retrieve.example/get?secret=route"
        const val STORAGE = "https://storage.example/put?secret=route"
    }
}
