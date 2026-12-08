package dev.junta.firmamobile.afirma.servlet

import java.net.URI
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class AfirmaCanonicalRecipientTest {
    @Test fun encodedSlashAndDotSegmentsMatchNetworkRequestWithoutQuery() {
        val fixtures = mapOf(
            "https://EXAMPLE.org:9443/a%2Fb?secret=hidden" to "https://example.org:9443/a%2Fb",
            "https://example.org/a/%2e%2e/b?secret=hidden" to "https://example.org/b",
            "https://example.org/a/../b" to "https://example.org/b",
            "https://example.org:443" to "https://example.org/",
        )
        for ((raw, expected) in fixtures) {
            val endpoint = URI(raw)
            val actual = Request.Builder().url(AfirmaEndpointPolicy.canonical(endpoint)).build().url
            assertEquals(expected, AfirmaEndpointPolicy.recipient(endpoint))
            assertEquals(actual.newBuilder().query(null).build().toString(), expected)
            assertEquals(expected, ExternalAfirmaContext.from("fixture").withRetrieval(endpoint).retrievalDisplay)
            assertFalse(expected.contains("hidden"))
        }
    }

    @Test fun actualTransportRequestsRetainTheReviewedEncodedPathAndPort() = runBlocking {
        val seen = mutableListOf<okhttp3.HttpUrl>()
        val transport = AfirmaServletTransport(
            dns = Dns { error("No real DNS or network is permitted") },
            clientBuilder = {
                OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    seen += request.url
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body("OK".toResponseBody()).build()
                }
            },
        )
        for (path in listOf("/a%2Fb", "/a/%2e%2e/b", "/a/../b")) {
            val endpoint = URI("https://EXAMPLE.org:9443$path?secret=hidden")
            val reviewed = AfirmaEndpointPolicy.recipient(endpoint)
            transport.retrieve(endpoint, "Test-File").use { assertEquals(2, it.size) }
            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, transport.store(endpoint, "Test-Id", "test"))
            for (url in seen.takeLast(2)) {
                assertEquals(reviewed, url.newBuilder().query(null).build().toString())
                assertEquals("secret=hidden", url.encodedQuery)
                assertEquals(9443, url.port)
            }
        }
        assertEquals(6, seen.size)
    }
}
