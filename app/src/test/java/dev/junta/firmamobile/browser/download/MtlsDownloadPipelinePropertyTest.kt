package dev.junta.firmamobile.browser.download

import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.InteractiveTlsDownloadLease
import dev.junta.firmamobile.browser.InteractiveTlsEndpoint
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class MtlsDownloadPipelinePropertyTest {
    @Test fun singleUseTransfersExpireAtTheBoundaryAndClockRollbackIsTerminal() {
        val url = URI("https://sede.example/receipt")
        val life = DownloadTransferAuthorization.LIFETIME_NANOS
        val rng = Random(626601)
        repeat(128) { i ->
            val start = rng.nextLong(1, Long.MAX_VALUE - life)
            var now = start
            val grant = DownloadTransferAuthorization(url, "GET") { now }
            assertFalse(grant.begin(url, "POST"))
            if (i % 2 == 0) {
                assertTrue(grant.begin(url, "GET"))
                assertFalse(grant.begin(url, "GET"))
            }
            var cancellations = 0
            if (grant.isActive()) grant.watchCancellation { cancellations++ }
            now = if (rng.nextBoolean()) start - 1 else start + life
            assertTrue(grant.isClosed())
            assertEquals(if (i % 2 == 0) 1 else 0, cancellations)
            now = start
            assertFalse(grant.begin(url, "GET"))
            assertFalse(grant.finish())
            grant.close()
            assertEquals(if (i % 2 == 0) 1 else 0, cancellations)
            val fresh = DownloadTransferAuthorization(url, "GET") { now }
            now = start + life - 1
            assertTrue(fresh.begin(url, "GET"))
            assertTrue(fresh.finish())
            assertFalse(fresh.finish())
        }
    }

    @Test fun receiptBytesMustBeNonemptyBoundedAndComplete() {
        val rng = Random(626602)
        for (expected in listOf(-1L, 0L)) {
            val error = assertThrows(DocumentDownloadException::class.java) {
                copyReceipt(byteArrayOf().inputStream(), ByteArrayOutputStream(), expected)
            }
            assertEquals(DocumentDownloadProblem.NOT_DOCUMENT, error.problem)
        }
        repeat(80) {
            val bytes = rng.nextBytes(rng.nextInt(1, 1500))
            val output = ByteArrayOutputStream()
            assertEquals(bytes.size.toLong(), copyReceipt(bytes.inputStream(), output, bytes.size.toLong()).bytes)
            assertArrayEquals(bytes, output.toByteArray())
            assertThrows(IOException::class.java) {
                copyReceipt(bytes.inputStream(), ByteArrayOutputStream(), bytes.size + 1L)
            }
        }
        val untouched = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            copyReceipt(byteArrayOf(1).inputStream(), untouched, DocumentDownloadPlan.MAX_BYTES + 1)
        }
        assertEquals(0, untouched.size())
    }

    @Test fun emptyOrTruncatedInlineReceiptCannotReachTheSaveProcess() {
        val dir = Files.createTempDirectory("inline-receipt").toFile()
        val store = DownloadTicketStore()
        try {
            val empty = StagedDocument.createFile(dir)
            val inline = checkNotNull(DocumentDownloadPlan.inline(
                "https://sede.example/p", StagedDocument(empty, 0L, ""), "recibo.pdf", null, null,
            ))
            assertNull(store.offer(inline))
            inline.discard()
            assertFalse(empty.exists())

            val modified = StagedDocument.createFile(dir).apply { writeText("receipt") }
            val staged = StagedDocument(modified, modified.length(), "fixture")
            val valid = checkNotNull(DocumentDownloadPlan.inline(
                "https://sede.example/p", staged, "recibo.pdf", null, null,
            ))
            val token = checkNotNull(store.offer(valid))
            modified.writeText("")
            assertNull(store.take(token))
            assertFalse(modified.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun inconsistentInlineMetadataIsDiscardedDuringStaging() {
        val dir = Files.createTempDirectory("invalid-inline-receipt").toFile()
        try {
            for ((written, metadata) in listOf(1 to 2L, 2 to -1L)) {
                val file = StagedDocument.createFile(dir).apply { writeBytes(ByteArray(written)) }
                val staged = StagedDocument(file, metadata, "fixture")
                assertNull(DocumentDownloadPlan.inline("https://sede.example/p", staged, "recibo.pdf", null, null))
                assertFalse(file.exists())
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun receiptNamesRespectCharsetsQuotedWhitespaceAndSafeDisplay() {
        val quoted = "attachment; filename=\"copia\ttarde.pdf\""
        assertEquals("copia tarde.pdf", DownloadFileName.fromContentDisposition(quoted))
        val rng = Random(626603)
        val alphabet = "áéíóúñüçABC +-"
        repeat(80) {
            val part = List(rng.nextInt(1, 20)) { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")
            val name = "acuse-${part}A.pdf"
            val charset = if (rng.nextBoolean()) Charsets.UTF_8 else Charsets.ISO_8859_1
            val encoded = URLEncoder.encode(name, charset.name()).replace("+", "%20")
            val base = "attachment; filename=recibo.pdf; filename*=${charset.name()}'es'"
            assertEquals(name, DownloadFileName.fromContentDisposition(base + encoded))
            assertEquals("recibo.pdf", DownloadFileName.fromContentDisposition(base + encoded + "%"))
        }
        val untrusted = "attachment; filename*=UTF-8''a%2Fb%E2%80%AE.pdf"
        val safe = checkNotNull(DownloadFileName.fromContentDisposition(untrusted))
        assertFalse(safe.contains('/'))
        assertFalse(safe.contains('\u202e'))
    }

    @Test fun explicitReservationAcceptsOnlyAnHttpsRepresentationAndADownloadVerb() {
        val endpoint = InteractiveTlsEndpoint("sede.example", 443)
        val lease = InteractiveTlsDownloadLease(Any(), 1L, endpoint, "fixture", 0L)
        val url = URI("https://sede.example/receipt")
        assertNull(lease.reserve(URI("https://sede.example/receipt#page"), "GET"))
        assertNull(lease.reserve(URI("https://reader@sede.example/receipt"), "GET"))
        assertNull(lease.reserve(url, "HEAD"))
        assertNotNull(lease.reserve(url, "POST"))
    }

    @Test fun consumingReservationDoesNotConsultTheProviderButAConnectionRequiresIt() {
        val url = URI("https://sede.example/receipt")
        val providerCalls = AtomicInteger()
        val requests = AtomicInteger()
        fun grant() = ClientTlsIdentity("sede.example", transfer = DownloadTransferAuthorization(url, "GET")) {
            providerCalls.incrementAndGet()
            null
        }
        val pureReservation = grant()
        assertTrue(pureReservation.begin(url, "GET"))
        assertTrue(pureReservation.isActive())
        assertFalse(pureReservation.begin(url, "GET"))
        assertEquals(0, providerCalls.get())
        pureReservation.close()

        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://sede.example/page", url.toString(), "recibo.pdf", null, -1, null, clientIdentity = grant(),
        ))
        val transport = DocumentDownloadTransport(clientBuilder = {
            OkHttpClient.Builder().addInterceptor {
                requests.incrementAndGet()
                throw IOException("Fixture: no request expected")
            }
        })
        val dir = Files.createTempDirectory("no-identity-receipt").toFile()
        try {
            val failure = assertThrows(DocumentDownloadException::class.java) {
                runBlocking { transport.fetch(plan, dir) }
            }
            assertEquals(DocumentDownloadProblem.AUTHENTICATION, failure.problem)
            assertEquals(1, providerCalls.get())
            assertEquals(0, requests.get())
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally { plan.discard(); dir.deleteRecursively() }
    }

    @Test fun changingTheCertificateCannotAuthorizeAnExistingKeyManagerOrCompletedReceipt() {
        val url = URI("https://sede.example/receipt")
        val first = fixtureIdentity("Uno")
        val second = fixtureIdentity("Dos")
        var selected: UnlockedIdentity? = first
        val grant = ClientTlsIdentity("sede.example") { selected }
        assertTrue(grant.begin(url, "GET"))
        val manager = checkNotNull(grant.keyManager())
        val alias = checkNotNull(manager.chooseClientAlias(arrayOf(first.certificate.publicKey.algorithm), null, null))
        assertNotNull(manager.getCertificateChain(alias))
        selected = second
        assertNull(manager.getPrivateKey(alias))
        assertNull(grant.keyManager())
        assertFalse(grant.finish())
        selected = first
        assertFalse(grant.isAuthorized())
        assertFalse(grant.begin(url, "GET"))
    }

    @Test fun onlyOneCallerCanFinishADedicatedSessionTransfer() {
        val selected = fixtureIdentity("Titular")
        val identity = ClientTlsIdentity("sede.example") { selected }
        assertTrue(identity.begin(URI("https://sede.example/receipt"), "GET"))
        val start = CountDownLatch(1)
        val winners = AtomicInteger()
        val workers = List(4) {
            Thread {
                check(start.await(5, TimeUnit.SECONDS))
                if (identity.finish()) winners.incrementAndGet()
            }.also { it.start() }
        }
        start.countDown()
        workers.forEach { it.join(5_000); assertFalse(it.isAlive) }
        assertEquals(1, winners.get())
    }

    private fun fixtureIdentity(name: String): UnlockedIdentity {
        val cert = HeldCertificate.Builder().commonName(name).build()
        return UnlockedIdentity(cert.keyPair.private, cert.certificate, listOf(cert.certificate),
            CertificateSummary(name, name, Instant.EPOCH, Instant.MAX))
    }
}

/** The Android OkHttp public suffix asset must be initialized for real registrable-domain assertions. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class MtlsDownloadSiteRedirectPropertyTest {
    @Before fun initializeOkHttp() { OkHttp.initialize(ApplicationProvider.getApplicationContext()) }

    @Test fun allRedirectCodesKeepBrowserCookiesWithinSiteButResponseCookiesWithinOrigin() {
        val rng = Random(6266)
        for (code in listOf(301, 302, 303, 307, 308)) {
            val site = "organismo-${rng.nextInt(100_000)}.es"
            val start = "https://www.$site"
            val sibling = "https://sede.$site/file"
            val next = listOf("$start/same", sibling, "$start/return", "https://other.example/file", "$start/final")
            val cookies = mutableListOf<String?>()
            val consulted = mutableListOf<String>()
            val transport = DocumentDownloadTransport(clientBuilder = {
                OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    val step = cookies.size
                    cookies += request.header("Cookie")
                    val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
                    if (step == 0) response.header("Set-Cookie", "hop=fixture; Domain=$site; Path=/; Secure")
                    if (step < next.size) response.header("Location", next[step]).code(code)
                    else response.code(200)
                    response.body("receipt".toResponseBody()).build()
                }
            })
            val plan = checkNotNull(DocumentDownloadPlan.create(
                "$start/page", "$start/request", "recibo.pdf", "application/pdf", -1, "fixture",
                CookieLookup { consulted += it; if (it == sibling) "browser=destination" else "browser=fixture" },
            ))
            val dir = Files.createTempDirectory("receipt").toFile()
            try {
                runBlocking { transport.fetch(plan, dir) }.use { assertEquals("receipt", it.file.readText()) }
                assertEquals(listOf("browser=fixture", "browser=fixture; hop=fixture", "browser=destination",
                    "browser=fixture", null, null), cookies)
                assertEquals(listOf("$start/request", "$start/same", sibling, "$start/return"), consulted)
            } finally { plan.discard(); dir.deleteRecursively() }
        }
    }
}
