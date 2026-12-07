package dev.junta.firmamobile.browser.download

import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.net.InetAddress
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** OkHttp reads the public suffix list from its Android asset, as on the device. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class DownloadSiteScopeTest {
    private val lookup = CookieLookup { "session=synthetic" }

    @Before fun initializeOkHttp() { OkHttp.initialize(ApplicationProvider.getApplicationContext()) }

    @Test fun subdomainOfTheSameOrganismShareTheSession() {
        val plan = DocumentDownloadPlan.create("https://www.organismo.es/tramite", "https://sede.organismo.es/file",
            "a.pdf", null, 1, "agent", lookup)!!
        assertTrue(plan.sameSite); assertTrue(plan.sendsSession)
        assertEquals("organismo.es", DocumentDownloadPlan.site("SEDE.organismo.es"))
    }

    @Test fun sameSiteRedirectQueriesDestinationCookieWithoutLeakingOriginCredentials() {
        val client = HeldCertificate.Builder().commonName("Synthetic Holder").build()
        val certificate = HeldCertificate.Builder().commonName("www.organismo.es")
            .addSubjectAlternativeName("www.organismo.es")
            .addSubjectAlternativeName("sede.organismo.es").build()
        val served = HandshakeCertificates.Builder().heldCertificate(certificate)
            .addTrustedCertificate(client.certificate).build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val directory = Files.createTempDirectory("same-site-receipt").toFile()
        val server = MockWebServer()
        try {
            server.useHttps(served.sslSocketFactory())
            server.requestClientAuth()
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse.Builder().code(302)
                .addHeader("Location", "https://sede.organismo.es/file")
                .addHeader("Set-Cookie", "hop=source; Domain=organismo.es; Path=/; Secure").build())
            server.enqueue(MockResponse.Builder().code(200).body("%PDF-final").build())
            val consulted = mutableListOf<String>()
            val identity = UnlockedIdentity(client.keyPair.private, client.certificate, listOf(client.certificate),
                CertificateSummary("Synthetic Holder", "Synthetic Holder", Instant.EPOCH, Instant.MAX))
            val plan = checkNotNull(DocumentDownloadPlan.create(
                "https://www.organismo.es/page", "https://www.organismo.es/receipt", "a.pdf", null, -1, "agent",
                CookieLookup { url ->
                    consulted += url
                    if (url == "https://sede.organismo.es/file") "sid=destination" else "sid=source"
                },
                clientIdentity = ClientTlsIdentity("www.organismo.es") { identity },
            ))
            try {
                runBlocking { siteTransport(server, trusted).fetch(plan, directory) }.use {
                    assertEquals("%PDF-final", it.file.readText())
                }
                val first = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                val second = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals(listOf("https://www.organismo.es/receipt", "https://sede.organismo.es/file"), consulted)
                assertEquals("sid=source", first.headers["Cookie"])
                assertEquals("sid=destination", second.headers["Cookie"])
                assertEquals(client.certificate, first.handshake?.peerCertificates?.singleOrNull())
                assertTrue(checkNotNull(second.handshake).peerCertificates.isEmpty())
            } finally { plan.discard() }
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    private fun siteTransport(server: MockWebServer, trusted: HandshakeCertificates) = DocumentDownloadTransport(
        dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
        },
        clientBuilder = {
            OkHttpClient.Builder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
                .addInterceptor { chain ->
                    // Keep the logical URL on port 443; only route the fixture connection to a local port.
                    val request = chain.request()
                    chain.proceed(request.newBuilder().url(request.url.newBuilder().port(server.port).build()).build())
                }
        },
        trustManager = { trusted.trustManager },
        admit = { it.isHttps && it.host in setOf("www.organismo.es", "sede.organismo.es") },
    )

    @Test fun publicSuffixIsNotASharedSite() {
        val plan = DocumentDownloadPlan.create("https://uno.gob.es/p", "https://dos.gob.es/f", "a.pdf", null, 1, "agent", lookup)!!
        assertFalse(plan.sameSite); assertFalse(plan.sendsSession)
        assertNull(plan.cookies)
        assertEquals("uno.gob.es", DocumentDownloadPlan.site("uno.gob.es"))
    }
}
