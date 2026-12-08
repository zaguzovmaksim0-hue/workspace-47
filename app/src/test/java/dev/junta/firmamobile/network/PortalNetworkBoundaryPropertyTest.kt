package dev.junta.firmamobile.network

import java.net.IDN
import java.net.InetAddress
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PortalNetworkBoundaryPropertyTest {
    @Test
    fun unicodeBodyAndQueryUseExactlyTheRegisteredAsciiEndpoint() {
        checkEndpoint("trámite", query = false)
        checkEndpoint("peña", query = true)
    }

    @Test
    fun seededRegisteredIdnEndpointsUseOneAuthorityForDnsAndPost() {
        val random = Random(231007)
        val letters = "áéíóúñç"
        repeat(64) {
            val label = "sede" + letters.random(random) + random.nextInt(1_000)
            checkEndpoint(label, query = random.nextBoolean())
        }
    }

    private fun checkEndpoint(label: String, query: Boolean) {
        val host = "$label.example"
        val wireHost = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
        val wireEndpoint = URI("https://$wireHost/recibo")
        val hosts = mutableListOf<String>()
        val sent = mutableListOf<URI>()
        val transport = HttpsProfileHttpTransport(
            urlPolicy = SafeNetworkUrlPolicy(setOf(wireEndpoint)),
            dnsResolver = DnsResolver {
                hosts.add(it)
                listOf(InetAddress.getByAddress(byteArrayOf(93, 1, 2, 3)))
            },
            dnsExecutor = DirectTestExecutorService(),
            executor = ProfileHttpExecutor { uri, _, _, _, _, _, _, _ ->
                sent.add(uri)
                RawProfileHttpResponse(200, "text/plain", null, byteArrayOf(1))
            },
        )
        val input = ValidatedNetworkUrl(URI("https://$host/recibo"))
        val encodedQuery = "op=pre".takeIf { query }
        val body = if (query) byteArrayOf() else byteArrayOf(1)
        ProfileHttpRequest(input, body, encodedQuery = encodedQuery).use {
            val success = transport.post(it, ProfileHttpCancellation()) as ProfileHttpResult.Success
            success.response.close()
        }
        assertEquals(listOf(wireHost), hosts)
        assertEquals(listOf(if (query) URI("$wireEndpoint?$encodedQuery") else wireEndpoint), sent)
    }

    @Test
    fun fixedConnectRequestFitsTheRelayBudgetIncludingAllHeaderBytes() {
        checkRequestBudget(0)
        checkRequestBudget(1)
    }

    @Test
    fun seededConnectSizesAgreeWithTheRelayWireBudget() {
        val random = Random(83629)
        repeat(64) { checkRequestBudget(random.nextInt(-128, 129)) }
    }

    private fun checkRequestBudget(delta: Int) {
        val framing = SecureTunnelProtocol.encodeConnect(SecureTunnelConnectRequest(authorization = charArrayOf('a')))
            .size - 1
        val credential = CharArray(RELAY_REQUEST_HEADER_BYTES - framing + delta) { 'a' }
        val original = credential.copyOf()
        val request = SecureTunnelConnectRequest(authorization = credential)
        if (delta > 0) {
            assertThrows(IllegalArgumentException::class.java) { SecureTunnelProtocol.encodeConnect(request) }
        } else {
            val output = SecureTunnelProtocol.encodeConnect(request)
            try {
                assertEquals(RELAY_REQUEST_HEADER_BYTES + delta, output.size)
            } finally {
                output.fill(0)
            }
        }
        assertArrayEquals(original, credential)
    }

    private companion object {
        const val RELAY_REQUEST_HEADER_BYTES = 8192
    }
}
