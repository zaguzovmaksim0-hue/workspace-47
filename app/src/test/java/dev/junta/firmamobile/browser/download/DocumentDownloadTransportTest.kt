package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.network.BoundedPublicDns
import java.net.URI
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.net.InetAddress
import java.time.Instant
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class DocumentDownloadTransportTest {
    @Test fun sameOriginSessionGetIsExactAndDoesNotCarryAuthorization() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF-synthetic").build())
        val plan = f.plan("/download?token=synthetic%2Fvalue", cookies = CookieLookup { "sid=synthetic" })
        val result = runBlocking { f.transport.fetch(plan, f.directory) }
        result.use {
            assertEquals("%PDF-synthetic", it.file.readText()); assertEquals(14L, it.bytes)
            assertEquals(64, it.sha256.length)
        }
        assertFalse(result.file.exists())
        val request = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("GET", request.method); assertEquals("sid=synthetic", request.headers["Cookie"])
        assertNull(request.headers["Authorization"]); assertNull(request.headers["Origin"])
        assertEquals("https://download.example/", request.headers["Referer"])
        assertEquals("/download?token=synthetic%2Fvalue", request.target)
        assertEquals(1, f.server.requestCount)
    }
    @Test fun httpsRedirectIsFollowedWithFreshCookiesForEachHop() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/final.pdf")
            .addHeader("Set-Cookie", "hop=chain; Path=/").build())
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF-final").build())
        val asked = mutableListOf<String>()
        val plan = f.plan(cookies = CookieLookup { url -> asked += url; "sid=synthetic" })
        runBlocking { f.transport.fetch(plan, f.directory) }.use { assertEquals("%PDF-final", it.file.readText()) }
        val first = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        val second = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("/download", first.target); assertEquals("/final.pdf", second.target)
        assertEquals("sid=synthetic; hop=chain", second.headers["Cookie"])
        assertEquals(2, asked.size); assertTrue(asked[1].endsWith("/final.pdf"))
    }
    @Test fun receiptRedirectRetiresOnlyTheChangedBrowserCookie() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(303).addHeader("Location", "/receipt/file.pdf")
            .addHeader("Set-Cookie", "sid=; Max-Age=0; Path=/receipt; Secure").build())
        f.server.enqueue(MockResponse.Builder().code(200).body("%PDF-test").build())
        val plan = f.plan(cookies = CookieLookup { "sid=previous; language=es" })
        runBlocking { f.transport.fetch(plan, f.directory) }.close()
        assertEquals("sid=previous; language=es", checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS)).headers["Cookie"])
        assertEquals("language=es", checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS)).headers["Cookie"])
    }

    @Test fun onlyFinalSuccessfulResponseSuppliesSanitizedFileName() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/final.pdf")
            .addHeader("Content-Disposition", "attachment; filename=redirect.pdf").build())
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf")
            .addHeader("Content-Disposition", "attachment; filename=legacy.pdf; filename*=UTF-8''Resoluci%C3%B3n+.pdf")
            .body("%PDF-final").build())
        val plan = f.plan()
        runBlocking { f.transport.fetch(plan, f.directory) }.use {
            assertEquals("Resolución+.pdf", it.fileName)
            assertEquals("%PDF-final", it.file.readText())
            assertTrue(it.file.name.endsWith(".part"))
        }
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/final.pdf")
            .addHeader("Content-Disposition", "attachment; filename=redirect.pdf").build())
        f.server.enqueue(MockResponse.Builder().code(200).body("%PDF-final").build())
        runBlocking { f.transport.fetch(plan, f.directory) }.use { assertNull(it.fileName) }
    }

    @Test fun sameNamedBrowserCookiesForDifferentPathsAreAllSent() {
        val url = "https://download.example/a/b".toHttpUrl()
        assertEquals("sid=path; sid=root; x=1", DocumentDownloadTransport.cookieHeader("sid=path; sid=root; x=1", emptyList()))
        val fresh = checkNotNull(okhttp3.Cookie.parse(url, "sid=new"))
        assertEquals("x=1; sid=new", DocumentDownloadTransport.cookieHeader("sid=path; sid=root; x=1", listOf(fresh)))
    }
    @Test fun redirectToPlainHttpIsRefused() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "http://download.example/document").build())
        val error = assertThrows(DocumentDownloadException::class.java) { runBlocking { f.transport.fetch(f.plan(cookies = CookieLookup { "sid=synthetic" }), f.directory) } }
        assertEquals(DocumentDownloadProblem.REDIRECT, error.problem)
        assertEquals(1, f.server.requestCount); assertTrue(f.directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun endlessRedirectsStop() = fixture { f ->
        repeat(12) { f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/again$it").build()) }
        val error = assertThrows(DocumentDownloadException::class.java) { runBlocking { f.transport.fetch(f.plan(), f.directory) } }
        assertEquals(DocumentDownloadProblem.REDIRECT, error.problem)
        assertEquals(11, f.server.requestCount); assertTrue(f.directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun crossSiteRedirectBackToSourceSiteNeverSendsBrowserCookies() = multiHostFixture { f ->
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://download.example/final.pdf").build())
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF-final").build())
        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://download.example/page", "https://other.example/start", "test.pdf", "application/pdf", -1,
            "Fixture", CookieLookup { "sid=synthetic" },
        ))
        assertFalse(plan.sendsSession)
        assertNull(plan.cookies)
        runBlocking { f.transport.fetch(plan, f.directory) }.use { assertEquals("%PDF-final", it.file.readText()) }
        val first = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        val second = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertNull(first.headers["Cookie"])
        assertNull(second.headers["Cookie"])
    }

    @Test fun sameSiteToForeignAndBackNeverReactivatesBrowserCookies() = multiHostFixture { f ->
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://other.example/bounce").build())
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://download.example/final.pdf").build())
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF-final").build())
        val consulted = mutableListOf<String>()
        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://download.example/page", "https://download.example/start", "test.pdf", "application/pdf", -1,
            "Fixture", CookieLookup { consulted += it; "sid=synthetic" },
        ))
        assertTrue(plan.sendsSession)
        runBlocking { f.transport.fetch(plan, f.directory) }.use { assertEquals("%PDF-final", it.file.readText()) }
        val first = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        val second = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        val third = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("sid=synthetic", first.headers["Cookie"])
        assertNull(second.headers["Cookie"])
        assertNull(third.headers["Cookie"])
        assertEquals(listOf("https://download.example/start"), consulted)
    }

    @Test fun redirectChainBrowserCookieInvariantHoldsAcrossRandomizedHops() = multiHostFixture { f ->
        val rng = java.util.Random(470638L)
        val origins = listOf(
            "https://download.example" to true,
            "https://download.example:4443" to false,
            "https://download.example:8443" to false,
            "https://other.example" to false,
        )
        repeat(30) { caseIndex ->
            val hopCount = 1 + rng.nextInt(4)
            val chain = List(hopCount) { origins[rng.nextInt(origins.size)] }
            val provideCookies = rng.nextBoolean()
            val cookies = if (provideCookies) CookieLookup { "sid=synthetic" } else null
            for (i in 0 until hopCount - 1) {
                val nextUrl = "${chain[i + 1].first}/hop-$caseIndex-${i + 1}"
                f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", nextUrl).build())
            }
            f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF").build())
            val plan = checkNotNull(DocumentDownloadPlan.create(
                "https://download.example/page", "${chain[0].first}/hop-$caseIndex-0", "test.pdf",
                "application/pdf", -1, "Fixture", cookies,
            ))
            runBlocking { f.transport.fetch(plan, f.directory) }.close()
            var stillSameSite = plan.sendsSession
            for (i in 0 until hopCount) {
                stillSameSite = stillSameSite && chain[i].second
                val req = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
                if (stillSameSite) {
                    assertEquals("case=$caseIndex hop=$i", "sid=synthetic", req.headers["Cookie"])
                } else {
                    assertNull("case=$caseIndex hop=$i", req.headers["Cookie"])
                }
            }
        }
    }

    @Test fun anotherSiteDoesNotReceiveThePageCookies() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF").build())
        val plan = f.plan(page = "https://portal.example/page", cookies = CookieLookup { "sid=synthetic" })
        runBlocking { f.transport.fetch(plan, f.directory) }.close()
        val request = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertNull(request.headers["Cookie"]); assertEquals("https://portal.example/", request.headers["Referer"])
    }
    @Test fun methodPreservingRedirectKeepsFormOnlyForTheApprovedOrigin() = fixture { f ->
        for (code in listOf(307, 308)) {
            for (target in listOf("https://other.example/file", "https://download.example:8443/file")) {
                val before = f.server.requestCount
                f.server.enqueue(MockResponse.Builder().code(code).addHeader("Location", target).build())
                val form = checkNotNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("field", "fixture"))))
                val plan = f.plan(form = form)
                try {
                    val failure = assertThrows(DocumentDownloadException::class.java) {
                        runBlocking { f.transport.fetch(plan, f.directory) }
                    }
                    assertEquals(DocumentDownloadProblem.REDIRECT, failure.problem)
                    assertEquals(before + 1, f.server.requestCount)
                } finally { plan.discard() }
            }
            f.server.enqueue(MockResponse.Builder().code(code).addHeader("Location", "/same-origin").build())
            f.server.enqueue(MockResponse.Builder().code(200).body("document").build())
            val form = checkNotNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("field", "fixture"))))
            val plan = f.plan(form = form)
            try { runBlocking { f.transport.fetch(plan, f.directory) }.close() } finally { plan.discard() }
            // Drain the two rejected redirects' first requests and the successful pair.
            repeat(3) { assertNotNull(f.server.takeRequest(1, TimeUnit.SECONDS)) }
            val final = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("POST", final.method)
            assertEquals("/same-origin", final.target)
        }
    }

    @Test fun alternatePortRedirectSendsNoCookiesAndOnlyThePageOriginAsReferrer() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://download.example:8443/receipt")
            .addHeader("Set-Cookie", "hop=one; Secure").build())
        f.server.enqueue(MockResponse.Builder().code(200).body("document").build())
        val plan = f.plan(page = "https://download.example/private", cookies = CookieLookup { "session=one" })
        runBlocking { f.transport.fetch(plan, f.directory) }.close()
        assertNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        val second = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertNull(second.headers["Cookie"])
        assertEquals("https://download.example/", second.headers["Referer"])
    }
    @Test fun confirmedFormIsResubmittedOnceWithItsOriginAndBody() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(303).addHeader("Location", "/justificante.pdf").build())
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF-form").build())
        val form = checkNotNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("javax.faces.ViewState", "1:2"), FormEntry.Text("nombre", "Peña López"))))
        val plan = f.plan(form = form, cookies = CookieLookup { "JSESSIONID=synthetic" })
        runBlocking { f.transport.fetch(plan, f.directory) }.use { assertEquals("%PDF-form", it.file.readText()) }
        val post = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("POST", post.method); assertEquals("https://download.example", post.headers["Origin"])
        assertEquals("application/x-www-form-urlencoded", post.headers["Content-Type"])
        assertEquals("javax.faces.ViewState=1%3A2&nombre=Pe%C3%B1a+L%C3%B3pez", post.body?.utf8())
        assertEquals("JSESSIONID=synthetic", post.headers["Cookie"])
        val get = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("GET", get.method); assertEquals("/justificante.pdf", get.target)
        assertEquals(2, f.server.requestCount)
    }
    @Test fun temporaryRedirectKeepsTheFormPost() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(307).addHeader("Location", "/other").build())
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF").build())
        val plan = f.plan(form = checkNotNull(FormSubmission.encode(null, null, listOf(FormEntry.Text("a", "b")))))
        runBlocking { f.transport.fetch(plan, f.directory) }.close()
        checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        val second = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("POST", second.method); assertEquals("a=b", second.body?.utf8())
    }
    @Test fun certificateSessionPresentsTheClientCertificateToItsHost() {
        val client = HeldCertificate.Builder().commonName("Synthetic Holder").build()
        mtlsFixture(client) { f ->
            f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf").body("%PDF-mtls").build())
            val identity = ClientTlsIdentity("download.example") { identity(client) }
            runBlocking { f.transport.fetch(f.plan(identity = identity), f.directory) }.use { assertEquals("%PDF-mtls", it.file.readText()) }
            val request = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("CN=Synthetic Holder", (request.handshake!!.peerCertificates.first() as java.security.cert.X509Certificate).subjectX500Principal.name)
        }
    }
    @Test fun sameHostDifferentPortRedirectCannotPresentClientCertificate() =
        twoEndpointTlsFixture("download.example", requireForeignCert = true) { source, foreign, transport, directory, client ->
            val start = "https://download.example:${source.port}"
            val next = "https://download.example:${foreign.port}"
            source.enqueue(MockResponse.Builder().code(302).addHeader("Location", "$next/receipt").build())
            foreign.enqueue(MockResponse.Builder().code(200).body("%PDF-should-not-arrive").build())
            val plan = tlsPlan(start, source.port, client)
            assertThrows(DocumentDownloadException::class.java) {
                runBlocking { transport.fetch(plan, directory) }
            }
            assertNotNull(source.takeRequest(1, TimeUnit.SECONDS)?.handshake?.peerCertificates?.firstOrNull())
            assertEquals(0, foreign.requestCount)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        }

    @Test fun crossHostRedirectCannotPresentClientCertificate() =
        twoEndpointTlsFixture("other.example", requireForeignCert = true) { source, foreign, transport, directory, client ->
            val start = "https://download.example:${source.port}"
            val next = "https://other.example:${foreign.port}"
            source.enqueue(MockResponse.Builder().code(302).addHeader("Location", "$next/receipt").build())
            foreign.enqueue(MockResponse.Builder().code(200).body("%PDF-should-not-arrive").build())
            val plan = tlsPlan(start, source.port, client)
            assertThrows(DocumentDownloadException::class.java) {
                runBlocking { transport.fetch(plan, directory) }
            }
            assertNotNull(source.takeRequest(1, TimeUnit.SECONDS)?.handshake?.peerCertificates?.firstOrNull())
            assertEquals(0, foreign.requestCount)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        }

    @Test fun redirectBackNeverReactivatesCertificateEvenWhenOriginalEndpointSolicitsIt() =
        twoEndpointTlsFixture("other.example") { source, foreign, transport, directory, client ->
            val start = "https://download.example:${source.port}"
            val next = "https://other.example:${foreign.port}"
            source.enqueue(MockResponse.Builder().code(302).addHeader("Location", "$next/bounce").build())
            foreign.enqueue(MockResponse.Builder().code(302).addHeader("Location", "$start/receipt").build())
            source.enqueue(MockResponse.Builder().code(200).body("%PDF-should-not-arrive").build())
            val plan = tlsPlan(start, source.port, client)
            assertThrows(DocumentDownloadException::class.java) {
                runBlocking { transport.fetch(plan, directory) }
            }
            assertNotNull(source.takeRequest(1, TimeUnit.SECONDS)?.handshake?.peerCertificates?.firstOrNull())
            assertTrue(checkNotNull(foreign.takeRequest(1, TimeUnit.SECONDS)).handshake!!.peerCertificates.isEmpty())
            assertEquals(1, source.requestCount)
            assertEquals(1, foreign.requestCount)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        }

    @Test fun sessionLockDuringActiveTransferCancelsCallAndDeletesPartialFile() {
        val client = HeldCertificate.Builder().commonName("Synthetic Holder").build()
        mtlsFixture(client) { f ->
            val session = CertificateSession()
            val identity = identity(client)
            session.unlock(identity)
            val target = URI("https://download.example/download")
            val transfer = DownloadTransferAuthorization(target, "GET")
            val registration = session.observeGeneration(session.currentGeneration(), transfer::close)
            val plan = f.plan(identity = ClientTlsIdentity("download.example", transfer = transfer) {
                session.identityForSigning()
            })
            f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf")
                .body("%PDF-" + "x".repeat(64 * 1024)).build())
            val partial = CompletableDeferred<Long>()
            val release = CountDownLatch(1)
            try {
                runBlocking {
                    val task = async {
                        runCatching {
                            f.transport.fetch(plan, f.directory) { count ->
                                if (partial.complete(count)) check(release.await(10, TimeUnit.SECONDS))
                            }
                        }
                    }
                    try {
                        withTimeout(10_000) { partial.await() }
                        session.lock()
                        session.unlock(identity)
                        assertTrue(transfer.isClosed())
                    } finally {
                        release.countDown()
                    }
                    val result = withTimeout(10_000) { task.await() }
                    result.getOrNull()?.close()
                    assertTrue(result.isFailure)
                }
                assertTrue(awaitDownloadLaneIdle(10_000L))
                assertEquals(1, f.server.requestCount)
                assertTrue(f.directory.listFiles().orEmpty().isEmpty())
            } finally {
                release.countDown()
                registration.close()
                plan.discard()
            }
        }
    }

    private fun tlsPlan(origin: String, port: Int, client: HeldCertificate): DocumentDownloadPlan =
        checkNotNull(DocumentDownloadPlan.create(
            "$origin/page", "$origin/download", "receipt.pdf", "application/pdf", -1, "Fixture",
            clientIdentity = ClientTlsIdentity("download.example", port) { identity(client) },
        ))

    /** Real independent ports, no interceptor rewriting the TLS destination. */
    private fun twoEndpointTlsFixture(
        otherHost: String,
        requireForeignCert: Boolean = false,
        block: (MockWebServer, MockWebServer, DocumentDownloadTransport, java.io.File, HeldCertificate) -> Unit,
    ) {
        val client = HeldCertificate.Builder().commonName("Synthetic Holder").build()
        val builder = HeldCertificate.Builder().commonName("download.example")
            .addSubjectAlternativeName("download.example")
        if (otherHost != "download.example") builder.addSubjectAlternativeName(otherHost)
        val certificate = builder.build()
        val served = HandshakeCertificates.Builder().heldCertificate(certificate)
            .addTrustedCertificate(client.certificate).build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val source = MockWebServer()
        val foreign = MockWebServer()
        val directory = Files.createTempDirectory("two-endpoint-tls-").toFile()
        try {
            source.useHttps(served.sslSocketFactory())
            foreign.useHttps(served.sslSocketFactory())
            source.requireClientAuth()
            if (requireForeignCert) foreign.requireClientAuth()
            source.start(InetAddress.getByName("127.0.0.1"), 0)
            foreign.start(InetAddress.getByName("127.0.0.1"), 0)
            val dns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByName("127.0.0.1"))
            }
            val transport = DocumentDownloadTransport(
                dns = dns,
                clientBuilder = { OkHttpClient.Builder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager) },
                trustManager = { trusted.trustManager },
                admit = { it.isHttps && it.host in setOf("download.example", otherHost) },
            )
            block(source, foreign, transport, directory, client)
        } finally {
            source.close()
            foreign.close()
            directory.deleteRecursively()
        }
    }

    @Test fun lockedCertificateSessionFailsInsteadOfSendingWithoutIt() {
        val client = HeldCertificate.Builder().commonName("Synthetic Holder").build()
        mtlsFixture(client) { f ->
            val e = assertThrows(DocumentDownloadException::class.java) {
                runBlocking { f.transport.fetch(f.plan(identity = ClientTlsIdentity("download.example") { null }), f.directory) }
            }
            assertEquals(DocumentDownloadProblem.AUTHENTICATION, e.problem); assertEquals(0, f.server.requestCount)
        }
    }
    @Test fun retryAfterZeroCannotRepeatAOneUseGet() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(503).addHeader("Retry-After", "0").body("retry").build())
        f.server.enqueue(MockResponse.Builder().code(200).body("should never be requested").build())
        assertThrows(DocumentDownloadException::class.java) { runBlocking { f.transport.fetch(f.plan(), f.directory) } }
        assertEquals(1, f.server.requestCount)
        assertNotNull(f.server.takeRequest(1, TimeUnit.SECONDS)); assertNull(f.server.takeRequest(200, TimeUnit.MILLISECONDS))
        assertTrue(f.directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun aLoginHtmlPageDoesNotBecomeAFakePdf() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "text/html").body("<html>Login</html>").build())
        val e = assertThrows(DocumentDownloadException::class.java) { runBlocking { f.transport.fetch(f.plan(), f.directory) } }
        assertEquals(DocumentDownloadProblem.NOT_DOCUMENT, e.problem)
        assertTrue(f.directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun authenticationFailureDoesNotNegotiateOrSaveTheResponse() = fixture { f ->
        f.server.enqueue(MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Basic realm=synthetic").body("login").build())
        val e = assertThrows(DocumentDownloadException::class.java) { runBlocking { f.transport.fetch(f.plan(), f.directory) } }
        assertEquals(DocumentDownloadProblem.AUTHENTICATION, e.problem)
        assertEquals(1, f.server.requestCount); assertTrue(f.directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun untrustedTlsCannotReceiveTheSessionCookie() = fixture { f ->
        val transport = DocumentDownloadTransport(dns = f.dns)
        assertThrows(DocumentDownloadException::class.java) { runBlocking { transport.fetch(f.plan(cookies = CookieLookup { "sid=synthetic" }), f.directory) } }
        assertEquals(0, f.server.requestCount); assertTrue(f.directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun cancellationDeletesPartialStagingWithoutASecondRequest() = fixture { f ->
        val body = "%PDF-" + "x".repeat(64 * 1024)
        val partialWritten = CompletableDeferred<Long>()
        val releaseProgress = CountDownLatch(1)
        f.server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/pdf")
            .body(body).build())
        val partial = runBlocking {
            val task = async {
                f.transport.fetch(f.plan(), f.directory) { bytes ->
                    // Progress is published after the bytes have reached staging.
                    // Hold the first write so even a fast runner cannot finish the body.
                    if (partialWritten.complete(bytes)) {
                        check(releaseProgress.await(15, TimeUnit.SECONDS)) { "Partial-write barrier was not released" }
                    }
                }
            }
            try {
                val written = withTimeout(10_000) { partialWritten.await() }
                val request = checkNotNull(f.server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("GET", request.method); assertEquals("/download", request.target)
                assertEquals(1, f.server.requestCount)
                val file = f.directory.listFiles().orEmpty().single()
                assertEquals(written, file.length())
                assertTrue("Cancellation must interrupt a nonempty, incomplete file", written in 1L until body.length.toLong())
                assertArrayEquals(body.toByteArray().copyOf(written.toInt()), file.readBytes())
                assertTrue("The transfer must still be in progress", task.isActive)
                task.cancelAndJoin()
                assertTrue(task.isCancelled)
                file
            } finally {
                releaseProgress.countDown()
                task.cancelAndJoin()
            }
        }
        // Wait until the shared bounded download lane releases its admission permit,
        // which happens in finally after the response callback finishes cleanup.
        assertTrue("Response callback did not finish", awaitDownloadLaneIdle(10_000L))
        assertFalse(partial.exists())
        assertTrue(f.directory.listFiles().orEmpty().isEmpty())
        assertEquals(1, f.server.requestCount)
        assertNull(f.server.takeRequest(200, TimeUnit.MILLISECONDS))
    }
    @Test fun staleCleanupNeverDeletesAnActivePreparedFileOrAnUnrelatedFile() {
        val dir = Files.createTempDirectory("stage-retention-").toFile()
        val now = System.currentTimeMillis()
        val live = StagedDocument.createFile(dir).apply { writeText("held"); setLastModified(now - 7_200_000L) }
        val orphan = java.io.File(dir, "document-orphan.part").apply { writeText("old"); setLastModified(now - 7_200_000L) }
        val unrelated = java.io.File(dir, "report.pdf").apply { writeText("keep"); setLastModified(now - 7_200_000L) }
        try {
            StagedDocument.pruneStale(dir, now)
            assertTrue(live.exists()); assertTrue(unrelated.exists()); assertFalse(orphan.exists())
            StagedDocument.abandon(live); assertFalse(live.exists())
        } finally { StagedDocument.abandon(live); dir.deleteRecursively() }
    }

    private fun multiHostFixture(block: (Fixture) -> Unit) {
        val hosts = setOf("download.example", "other.example")
        val certBuilder = HeldCertificate.Builder().commonName("download.example")
        hosts.forEach { certBuilder.addSubjectAlternativeName(it) }
        val certificate = certBuilder.build()
        val served = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer(); server.useHttps(served.sslSocketFactory()); server.start(InetAddress.getByName("127.0.0.1"), 0)
        val fixture = Fixture(server, trusted, hosts)
        try { block(fixture) } finally { server.close(); fixture.directory.deleteRecursively() }
    }

    private class Fixture(
        val server: MockWebServer,
        val trusted: HandshakeCertificates,
        private val allowedHosts: Set<String> = setOf("download.example"),
    ) {
        val directory = Files.createTempDirectory("document-test-").toFile()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                check(hostname in allowedHosts)
                return listOf(InetAddress.getByName("127.0.0.1"))
            }
        }
        lateinit var dispatcher: Dispatcher
            private set
        val transport = DocumentDownloadTransport(dns = dns, clientBuilder = {
            OkHttpClient.Builder().dispatcher(Dispatcher().also { dispatcher = it })
                .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
                .addInterceptor { chain ->
                    val request = chain.request()
                    chain.proceed(request.newBuilder().url(request.url.newBuilder().port(server.port).build()).build())
                }
        }, trustManager = { trusted.trustManager },
            // The fixture server cannot listen on 443; only the port is relaxed.
            admit = { it.isHttps && it.host in allowedHosts })
        fun plan(path: String = "/download", cookies: CookieLookup? = null, page: String = "https://download.example/",
            form: FormSubmission? = null, identity: ClientTlsIdentity? = null): DocumentDownloadPlan {
            return checkNotNull(DocumentDownloadPlan.create(page, "https://download.example$path", "test.pdf", "application/pdf", -1, "Fixture", cookies, form, identity))
        }
    }
    private fun identity(held: HeldCertificate) = UnlockedIdentity(held.keyPair.private, held.certificate, listOf(held.certificate),
        CertificateSummary("Synthetic Holder", "Synthetic Holder", Instant.EPOCH, Instant.now().plusSeconds(3600)))

    private fun mtlsFixture(client: HeldCertificate, block: (Fixture) -> Unit) {
        val certificate = HeldCertificate.Builder().commonName("download.example").addSubjectAlternativeName("download.example").build()
        val served = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(client.certificate).build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer(); server.useHttps(served.sslSocketFactory()); server.requireClientAuth()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val fixture = Fixture(server, trusted)
        try { block(fixture) } finally { server.close(); fixture.directory.deleteRecursively() }
    }

    private fun awaitDownloadLaneIdle(timeoutMillis: Long): Boolean {
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (BoundedPublicDns.DOCUMENT_DOWNLOAD_LANE.availablePermitsForTest() < 12) {
            if (System.nanoTime() >= deadlineNanos) return false
            Thread.sleep(10)
        }
        return true
    }

    private fun fixture(block: (Fixture) -> Unit) {
        val certificate = HeldCertificate.Builder().commonName("download.example").addSubjectAlternativeName("download.example").build()
        val served = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer(); server.useHttps(served.sslSocketFactory()); server.start(InetAddress.getByName("127.0.0.1"), 0)
        val fixture = Fixture(server, trusted)
        try { block(fixture) } finally { server.close(); fixture.directory.deleteRecursively() }
    }
}
