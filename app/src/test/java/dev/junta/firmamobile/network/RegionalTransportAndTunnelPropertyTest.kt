package dev.junta.firmamobile.network

import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.signing.JuntaOfvirtualTriPhaseAdapter
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.random.Random
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionalTransportAndTunnelPropertyTest {
    @Test
    fun observedStatusOutweighsPreWriteMetadataAndSurvivesNormalization() {
        val random = Random(SEED)
        val preWrite = listOf(
            ProfileHttpFailurePhase.DNS_BEFORE_CONNECT,
            ProfileHttpFailurePhase.TCP_BEFORE_HTTP_BYTES,
            ProfileHttpFailurePhase.TLS_BEFORE_HTTP_BYTES,
        )
        repeat(96) {
            val status = random.nextInt(100, 600)
            val phase = preWrite.random(random)
            val failure = ProfileHttpResult.Failure(
                ProfileHttpFailureDetail(ProfileHttpFailure.NETWORK_ERROR, phase, false), status,
            )
            val result = routeFailure(failure)
            assertEquals(ProfileHttpFailure.NETWORK_RESULT_UNCERTAIN, result.code)
            assertEquals(status, result.httpStatusCode)
            assertFalse(result.detail.safeForRouteFallback)
        }
    }

    @Test
    fun separateEncodedQueryDoesNotBelongToAnExactTunnelEndpoint() {
        val failure = ProfileHttpResult.Failure(
            ProfileHttpFailureDetail(
                ProfileHttpFailure.NETWORK_ERROR, ProfileHttpFailurePhase.DNS_BEFORE_CONNECT, httpWriteStarted = false,
            ),
        )
        assertEquals(ProfileHttpFailure.DIRECT_CONNECT_UNAVAILABLE, routeFailure(failure, "part=sample").code)
    }

    @Test
    fun onlyDocumentedWireTupleCanUseTheQaTunnel() {
        val id = ProfileId("junta-ofvirtual")
        val wire = URI(JuntaOfvirtualTriPhaseAdapter.ENDPOINT)
        assertTrue(SecureTunnelPolicy.QA.allows(id, wire))
        val variants = listOf(
            URI("http", wire.authority, wire.path, null, null),
            URI("https", "${wire.host}:443", wire.path, null, null),
            URI("https", wire.host.uppercase(java.util.Locale.ROOT), wire.path, null, null),
            URI("https", wire.host, wire.path, "step=1", null),
            URI("https", wire.host, wire.path, null, "step"),
        )
        for (candidate in variants) assertFalse(SecureTunnelPolicy.QA.allows(id, candidate))
        assertFalse(SecureTunnelPolicy.RELEASE.allows(id, wire))
    }

    @Test
    fun observingBodyWriteIsSufficientEvenWithoutHeaderCallback() {
        val random = Random(SEED)
        val call = OkHttpClient().newCall(Request.Builder().url("https://example.test/").build())
        repeat(32) {
            val tracker = ProfileHttpCallPhaseTracker()
            tracker.beginDns()
            tracker.requestBodyStart(call)
            repeat(random.nextInt(1, 16)) {
                if (random.nextBoolean()) tracker.beginDns() else tracker.secureConnectStart(call)
            }
            val detail = tracker.failure(ProfileHttpFailure.NETWORK_ERROR)
            assertEquals(ProfileHttpFailurePhase.HTTP_WRITE_STARTED, detail.phase)
            assertFalse(detail.safeForRouteFallback)
        }
    }

    @Test
    fun staPreservesOpaqueUnicodeSpellingOnWireWithoutNormalizingToAnotherId() {
        val random = Random(SEED)
        val policy = MelillaBatchUrlPolicy()
        for ((suffix, wire) in listOf("ñ" to "%C3%B1", "n\u0303" to "n%CC%83", "ç" to "%C3%A7")) {
            repeat(16) {
                val id = "turno-${random.nextInt(1000)}"
                val base = "${MelillaBatchUrlPolicy.ORIGIN}/sta/AutofirmaLote/postsign/$id"
                val raw = policy.validate("$base$suffix") as MelillaBatchUrlValidation.Allowed
                val encoded = policy.validate("$base$wire") as MelillaBatchUrlValidation.Allowed
                assertEquals(raw.binding, encoded.binding)
                assertEquals("$id$suffix", raw.binding.operationId)
                assertEquals(encoded.url, raw.url)
                val response = StaBatchHttpTransport(policy::validate) { endpoint ->
                    ProfileHttpTransport { request, _ ->
                        assertEquals(endpoint, request.url.uri)
                        ProfileHttpResult.Success(ProfileHttpResponse(byteArrayOf(1)))
                    }
                }
                request(raw.url).use { req ->
                    (response.post(req, ProfileHttpCancellation()) as ProfileHttpResult.Success).response.close()
                }
            }
        }
    }

    @Test
    fun oversizedRegionalWirePathIsRejectedBeforeTransportAndCancellationIsPreWrite() {
        val policy = MelillaBatchUrlPolicy()
        val base = "${MelillaBatchUrlPolicy.ORIGIN}/sta/AutofirmaLote/postsign/"
        val long = policy.validate(base + "%C3%B1".repeat(400)) as MelillaBatchUrlValidation.Allowed
        val transport = StaBatchHttpTransport(policy::validate)
        val result = request(long.url).use { transport.post(it, ProfileHttpCancellation()) }
            as ProfileHttpResult.Failure
        assertEquals(ProfileHttpFailure.INVALID_ENDPOINT, result.code)
        val cancelled = ProfileHttpCancellation().apply { cancel() }
        val stopped = request(URI(base + "turno")).use { transport.post(it, cancelled) } as ProfileHttpResult.Failure
        assertEquals(ProfileHttpFailure.NETWORK_ERROR, stopped.code)
        assertFalse(stopped.detail.httpWriteStarted)
    }

    @Test
    fun exactRegionalRoutesPairOnlyTheirOwnOperationAndSession() {
        val random = Random(SEED)
        val caib = CaibBatchUrlPolicy()
        val lugo = LugoBatchUrlPolicy()
        repeat(32) {
            val token = (1..28).joinToString("") { "0123456789abcdef".random(random).toString() }
            val caibBase = "${CaibBatchUrlPolicy.ORIGIN}/portafibback/public/signmodule/requestPlugin/$token/-1"
            val session = token + "abcd"
            val lugoBase = "${LugoBatchUrlPolicy.ORIGIN}/opencms/clientsigner"
            val caibPre = "$caibBase/BatchPresigner"
            val caibPost = "$caibBase/BatchPostsigner"
            val lugoPre = "$lugoBase/BatchPresigner/service/$session"
            val lugoPost = "$lugoBase/BatchPostsigner/service/$session"
            assertNotNull(caib.validatePair(caibPre, caibPost))
            assertNotNull(lugo.validatePair(lugoPre, lugoPost))
            assertNull(caib.validatePair(caibPre, "$caibPost?debug=1"))
            assertNull(lugo.validatePair(lugoPre, "$lugoPost#fragment"))
            assertNull(lugo.validatePair(lugoPre, caibPost))
        }
    }

    @Test
    fun admittedStaTransportEnforcesSizeAndDoesNotFollowRedirects() {
        val url = URI("${MelillaBatchUrlPolicy.ORIGIN}/sta/AutofirmaLote/presign/turno")
        val dns = Executors.newSingleThreadExecutor()
        try {
            val cases = listOf(
                Triple(200, 0, null),
                Triple(200, 1, ProfileHttpFailure.RESPONSE_TOO_LARGE),
                Triple(307, 0, ProfileHttpFailure.REDIRECT_BLOCKED),
            )
            for ((status, delta, expectedFailure) in cases) {
                val transport = StaBatchHttpTransport(MelillaBatchUrlPolicy()::validate) { endpoint ->
                    syntheticHttpResponse(endpoint, dns, status, delta)
                }
                val result = request(url).use { transport.post(it, ProfileHttpCancellation()) }
                assertRegionalResponse(result, expectedFailure)
            }
        } finally {
            dns.shutdownNow()
        }
    }

    private fun routeFailure(failure: ProfileHttpResult.Failure, query: String? = null): ProfileHttpResult.Failure {
        val url = URI(JuntaOfvirtualTriPhaseAdapter.ENDPOINT)
        val transport = DirectFirstProfileHttpTransport(
            ProfileId("junta-ofvirtual"), url, SecureTunnelPolicy.QA,
            direct = ProfileHttpTransport { _, _ -> failure },
            tunnel = ProfileHttpTransport { _, _ -> throw AssertionError("Unexpected second POST") },
            observer = TunnelRouteObserver { _, _ -> },
        )
        return request(url, query).use { transport.post(it, ProfileHttpCancellation()) } as ProfileHttpResult.Failure
    }

    private fun request(uri: URI, query: String? = null) =
        ProfileHttpRequest(
            ValidatedNetworkUrl(uri), if (query == null) byteArrayOf(1) else byteArrayOf(), encodedQuery = query,
        )

    private companion object {
        const val SEED = 0x471101
    }
}

private const val EXPECTED_RESPONSE_CAP = 2 * 1024 * 1024

private fun syntheticHttpResponse(endpoint: URI, dns: ExecutorService, status: Int, delta: Int) =
    HttpsProfileHttpTransport(
        SafeNetworkUrlPolicy(setOf(endpoint)),
        dnsResolver = DnsResolver { listOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))) },
        dnsExecutor = dns,
        executor = ProfileHttpExecutor { _, _, _, _, _, cap, _, _ ->
            assertEquals(EXPECTED_RESPONSE_CAP, cap)
            val bytes = ByteArray(if (status == 200) cap + delta else 0)
            RawProfileHttpResponse(status, "text/plain", null, bytes)
        },
    )

private fun assertRegionalResponse(result: ProfileHttpResult, expected: ProfileHttpFailure?) {
    if (expected == null) {
        (result as ProfileHttpResult.Success).response.use { response ->
            response.withBody { body -> assertEquals(EXPECTED_RESPONSE_CAP, body.size) }
        }
    } else {
        assertEquals(expected, (result as ProfileHttpResult.Failure).code)
    }
}
