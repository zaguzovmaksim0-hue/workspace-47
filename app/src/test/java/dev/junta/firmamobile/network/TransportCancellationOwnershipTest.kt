package dev.junta.firmamobile.network

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportCancellationOwnershipTest {
    @Test
    fun releasingAnOlderRegistrationDoesNotDisarmTheRemainingOwner() {
        val token = ProfileHttpCancellation()
        var count = 0
        val cleanup: () -> Unit = { count++ }
        val older = token.register(cleanup)
        val newer = token.register(cleanup)
        older.close()
        older.close()
        token.cancel()
        newer.close()
        assertEquals(1, count)
    }

    @Test
    fun aFailingCleanupDoesNotSkipAnotherCleanupOrEscapeLateRegistration() {
        val token = ProfileHttpCancellation()
        var count = 0
        token.register { throw IOException("offline fixture") }
        token.register { count++ }
        token.cancel()
        token.register { throw IOException("offline fixture") }.close()
        assertEquals(1, count)
        assertTrue(token.isCancelled())
    }

    @Test
    fun successfulResponseAloneClosesThePreWriteWindow() {
        checkResponsePhase(200)
    }

    @Test
    fun seededResponseCodesAreWriteEvidenceWithoutAListenerCallback() {
        val random = Random(0xC411)
        repeat(48) { checkResponsePhase(if (it % 3 == 0) 200 else random.nextInt(100, 600)) }
    }

    private fun checkResponsePhase(status: Int) {
        val policy = SafeNetworkUrlPolicy()
        val url = (policy.validateEndpoint(SafeNetworkUrlPolicy.JUNTA_TRIPHASE_ENDPOINT) as NetworkUrlValidation.Allowed).url
        val cancellation = ProfileHttpCancellation()
        val transport = HttpsProfileHttpTransport(
            urlPolicy = policy,
            dnsResolver = DnsResolver { listOf(InetAddress.getByAddress(byteArrayOf(93, 1, 2, 3))) },
            dnsExecutor = DirectTestExecutorService(),
            executor = ProfileHttpExecutor { _, _, _, _, _, _, _, _ ->
                RawProfileHttpResponse(status, "text/plain", null, byteArrayOf(1))
            },
        )
        ProfileHttpRequest(url, byteArrayOf(1)).use { request ->
            val result = transport.post(request, cancellation)
            assertEquals(status, result.httpStatusCode)
            if (result is ProfileHttpResult.Success) result.response.close()
        }
        val finalPhase = cancellation.snapshotFailure(ProfileHttpFailure.NETWORK_ERROR)
        assertEquals(ProfileHttpFailurePhase.READ_AFTER_HTTP_WRITE, finalPhase.phase)
        assertTrue(finalPhase.httpWriteStarted)
        assertTrue(!finalPhase.safeForRouteFallback)
    }

    @Test
    fun seededCancellationClosesEachStillOwnedResourceExactlyOnce() {
        val random = Random(0x574E10)
        repeat(96) {
            val token = ProfileHttpCancellation()
            val resources = random.nextInt(2, 9)
            val calls = IntArray(resources)
            val actions = List<() -> Unit>(resources) { index -> {
                calls[index]++
                if (index % 3 == 0) throw IOException("offline fixture")
            } }
            val owners = mutableListOf<Pair<Int, Closeable>>()
            repeat(random.nextInt(8, 48)) {
                val index = random.nextInt(resources)
                owners += index to token.register(actions[index])
            }
            val live = mutableSetOf<Int>()
            for ((index, handle) in owners.shuffled(random)) {
                if (random.nextBoolean()) {
                    handle.close()
                    handle.close()
                } else {
                    live += index
                }
            }
            token.cancel()
            owners.forEach { it.second.close() }
            token.cancel()
            assertEquals(calls.indices.map { if (it in live) 1 else 0 }, calls.toList())
        }
    }
}
