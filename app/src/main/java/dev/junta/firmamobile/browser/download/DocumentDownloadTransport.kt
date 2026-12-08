package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.network.PublicIpAddressPolicy
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Proxy
import java.net.UnknownHostException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal enum class DocumentDownloadProblem { NETWORK, SERVER, REDIRECT, AUTHENTICATION, TOO_LARGE, NOT_DOCUMENT, CANCELLED, STORAGE }
internal class DocumentDownloadException(val problem: DocumentDownloadProblem) : IOException("Document transfer: $problem")
internal class StagedDocument(
    val file: File,
    val bytes: Long,
    val sha256: String,
    val fileName: String? = null,
) : AutoCloseable {
    init { synchronized(active) { active.add(file.absolutePath) } }
    override fun close() { abandon(file) }
    companion object {
        private val active = mutableSetOf<String>()
        fun createFile(directory: File): File = synchronized(active) {
            File.createTempFile("document-", ".part", directory).also { active.add(it.absolutePath) }
        }
        fun abandon(file: File) = synchronized(active) {
            file.delete(); active.remove(file.absolutePath)
            Unit
        }
        fun pruneStale(directory: File, nowMillis: Long) = synchronized(active) {
            directory.listFiles()?.filter {
                it.isFile && it.name.startsWith("document-") && it.name.endsWith(".part") &&
                    it.lastModified() < nowMillis - 3_600_000L && it.absolutePath !in active
            }?.forEach { it.delete() }
            Unit
        }
    }
}

/** One newly and explicitly approved request, not the already-consumed WebView
 * response: a GET, or the resubmission of the form the user confirmed. HTTPS
 * redirects are followed hop by hop, each checked like the first address. */
internal class DocumentDownloadTransport(
    private val dns: Dns = publicDns(),
    private val clientBuilder: () -> OkHttpClient.Builder = { OkHttpClient.Builder() },
    private val trustManager: () -> X509TrustManager = ::systemTrustManager,
    /** Every hop must be an address the browser could have opened: public HTTPS. */
    private val admit: (HttpUrl) -> Boolean = { PublicBrowserAddress.parseNavigation(it.toString()) != null },
) {
    private class HopTag { val sent = AtomicBoolean(false) }
    private sealed interface Outcome {
        class Done(val staged: StagedDocument) : Outcome
        class Redirect(val location: HttpUrl, val code: Int) : Outcome
    }

    suspend fun fetch(plan: DocumentDownloadPlan, directory: File, progress: (Long) -> Unit = {}): StagedDocument {
        val identity = plan.clientIdentity
        val target = plan.url ?: throw DocumentDownloadException(DocumentDownloadProblem.NETWORK)
        if (identity?.begin(target, if (plan.form == null) "GET" else "POST") == false) {
            throw DocumentDownloadException(DocumentDownloadProblem.AUTHENTICATION)
        }
        try {
            // Consuming a reservation is not sufficient authorization to start a request.
            requireActive(plan)
            val result = fetchClaimed(plan, directory, progress)
            if (identity?.finish() == false) {
                result.close()
                throw DocumentDownloadException(DocumentDownloadProblem.AUTHENTICATION)
            }
            return result
        } finally {
            identity?.close()
        }
    }

    private suspend fun fetchClaimed(
        plan: DocumentDownloadPlan, directory: File, progress: (Long) -> Unit,
    ): StagedDocument {
        val start = plan.url?.toASCIIString()?.toHttpUrlOrNull()
            ?: throw DocumentDownloadException(DocumentDownloadProblem.NETWORK)
        val file = stageFile(directory)
        var base: OkHttpClient? = null
        try {
            val client = baseClient()
            base = client
            return followRedirects(client, plan, start, file, progress)
        } catch (failure: Throwable) {
            StagedDocument.abandon(file)
            throw transferFailure(failure)
        } finally {
            base?.let { it.connectionPool.evictAll(); it.dispatcher.executorService.shutdown() }
        }
    }

    private suspend fun followRedirects(
        client: OkHttpClient, plan: DocumentDownloadPlan, start: HttpUrl, file: File, progress: (Long) -> Unit,
    ): StagedDocument {
        val received = ResponseCookies()
        var url = start
        var post = plan.form != null
        var sameSiteChain = plan.sendsSession
        var sameOriginChain = true
        repeat(MAX_REDIRECTS + 1) { hop ->
            requireActive(plan)
            checkDestination(start, url, post)
            // Browser cookies are looked up for each destination, not copied from the previous hop.
            sameSiteChain = sameSiteChain && isSameSiteStandardPort(plan.referrer, url)
            val request = request(plan, url, post, sameSiteChain, received)
            sameOriginChain = sameOriginChain && sameOrigin(start, url)
            // Never re-enter a credentialed origin after leaving it. An explicit
            // interactive capability authorizes only the initial exact request.
            val sendIdentity = sameOriginChain && (hop == 0 || plan.clientIdentity?.transfer == null)
            val hopClient = if (sendIdentity) clientFor(client, plan, url) else client
            val outcome = try {
                exchange(hopClient, request, plan, file, received, progress)
            } finally {
                plan.clientIdentity?.transfer?.clearCancellation()
            }
            when (outcome) {
                is Outcome.Done -> {
                    requireActive(plan, outcome.staged)
                    return outcome.staged
                }
                is Outcome.Redirect -> {
                    post = post && outcome.code in METHOD_PRESERVING_REDIRECTS
                    url = outcome.location
                }
            }
        }
        throw DocumentDownloadException(DocumentDownloadProblem.REDIRECT)
    }

    private fun checkDestination(approved: HttpUrl, target: HttpUrl, post: Boolean) {
        if (!admit(target) || (post && !sameOrigin(approved, target))) {
            throw DocumentDownloadException(DocumentDownloadProblem.REDIRECT)
        }
    }

    private fun baseClient(): OkHttpClient = clientBuilder().proxy(Proxy.NO_PROXY).dns(dns)
        .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .addNetworkInterceptor { chain ->
            // OkHttp can follow 503 Retry-After:0 even with ordinary connection
            // retries disabled. Never send any hop of the chain twice.
            val tag = chain.request().tag(HopTag::class.java) ?: throw IOException("Untracked document request")
            if (!tag.sent.compareAndSet(false, true)) throw IOException("Document request already sent")
            chain.proceed(chain.request())
        }.build()

    /** The certificate is offered only to the exact endpoint of the certificate session. */
    private fun clientFor(base: OkHttpClient, plan: DocumentDownloadPlan, url: HttpUrl): OkHttpClient {
        val identity = plan.clientIdentity?.takeIf {
            it.appliesTo(url.host, url.port)
        } ?: return base
        val keys = try { identity.keyManager() } catch (_: Exception) { null }
            ?: throw DocumentDownloadException(DocumentDownloadProblem.AUTHENTICATION)
        val trust = trustManager()
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(keys), arrayOf(trust), null) }
        return base.newBuilder().sslSocketFactory(context.socketFactory, trust).build()
    }

    private fun request(
        plan: DocumentDownloadPlan,
        url: HttpUrl,
        post: Boolean,
        allowBrowserCookies: Boolean,
        received: ResponseCookies,
    ): Request {
        val page = plan.referrer
        val pagePort = if (page.port < 0) DOWNLOAD_HTTPS_PORT else page.port
        val sameOrigin = page.host.equals(url.host, ignoreCase = true) && pagePort == url.port
        val builder = Request.Builder().url(url).tag(HopTag::class.java, HopTag())
            .header("User-Agent", plan.userAgent.ifEmpty { "FirmaMobile" })
            // strict-origin-when-cross-origin, the browser default.
            .header("Referer", if (sameOrigin) page.toASCIIString() else "${plan.sourceOrigin}/")
        val browser = plan.cookies?.takeIf { allowBrowserCookies }
            ?.let { runCatching { it.cookieFor(url.toString()) }.getOrNull() }
        cookieHeader(browser, received.forUrl(url))?.let { builder.header("Cookie", it) }
        val form = plan.form
        if (post && form != null) {
            builder.header("Origin", plan.sourceOrigin)
            builder.post(form.body().toRequestBody(form.contentType.toMediaType()))
        } else builder.get()
        return builder.build()
    }

    private suspend fun exchange(client: OkHttpClient, request: Request, plan: DocumentDownloadPlan, file: File,
        received: ResponseCookies, progress: (Long) -> Unit): Outcome =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            plan.clientIdentity?.transfer?.watchCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(DocumentDownloadException(DocumentDownloadProblem.NETWORK)))
                }
                override fun onResponse(call: Call, response: Response) {
                    var outcome: Outcome? = null
                    var problem = DocumentDownloadProblem.NETWORK
                    try {
                        response.use {
                            received.save(request.url, it.headers("Set-Cookie"))
                            when {
                                it.code in REDIRECT_CODES -> {
                                    val next = it.header("Location")?.let(request.url::resolve)
                                        ?.takeIf { location -> location.isHttps }
                                        ?: throw DocumentDownloadException(DocumentDownloadProblem.REDIRECT)
                                    outcome = Outcome.Redirect(next.newBuilder().fragment(null).build(), it.code)
                                    return@use
                                }
                                it.code in 300..399 -> throw DocumentDownloadException(DocumentDownloadProblem.REDIRECT)
                                it.code == 401 || it.code == 403 -> throw DocumentDownloadException(DocumentDownloadProblem.AUTHENTICATION)
                                it.code != 200 -> throw DocumentDownloadException(DocumentDownloadProblem.SERVER)
                            }
                            val body = it.body
                            val length = body.contentLength()
                            if (length > DocumentDownloadPlan.MAX_BYTES) throw DocumentDownloadException(DocumentDownloadProblem.TOO_LARGE)
                            // A login/error HTML page is not silently saved as the PDF
                            // that the browser said was being downloaded.
                            val type = body.contentType()?.let { t -> t.type + "/" + t.subtype }
                            if (type == "text/html" && plan.mimeType != "text/html") {
                                throw DocumentDownloadException(DocumentDownloadProblem.NOT_DOCUMENT)
                            }
                            if (!continuation.isActive) throw DocumentDownloadException(DocumentDownloadProblem.CANCELLED)
                            val receipt = body.byteStream().use { input -> file.outputStream().use { output ->
                                copyReceipt(input, output, length,
                                    active = {
                                        continuation.isActive && !call.isCanceled() &&
                                            plan.clientIdentity?.isAuthorized() != false
                                    }, progress = progress)
                            } }
                            if (!continuation.isActive) throw DocumentDownloadException(DocumentDownloadProblem.CANCELLED)
                            val name = DownloadFileName.fromContentDisposition(
                                it.headers("Content-Disposition").singleOrNull(),
                            )
                            outcome = Outcome.Done(StagedDocument(file, receipt.bytes, receipt.sha256, name))
                        }
                    } catch (failure: DocumentDownloadException) { problem = failure.problem }
                    catch (_: Exception) { problem = if (file.length() >= DocumentDownloadPlan.MAX_BYTES) DocumentDownloadProblem.TOO_LARGE else DocumentDownloadProblem.NETWORK }
                    val result = outcome
                    when {
                        result == null -> {
                            // The caller may already have abandoned the file on
                            // cancellation; remove anything this callback wrote since.
                            StagedDocument.abandon(file)
                            if (continuation.isActive) continuation.resumeWith(Result.failure(DocumentDownloadException(problem)))
                        }
                        continuation.isActive -> continuation.resume(result, onCancellation = { _, value, _ ->
                            (value as? Outcome.Done)?.staged?.close()
                        })
                        else -> (result as? Outcome.Done)?.staged?.close()
                    }
                }
            })
        }

    /** Cookies set by servers within this one download chain; never written back to the browser. */
    private class ResponseCookies {
        private val cookies = mutableListOf<Cookie>()
        private var origin = ""

        // Domain cookies are valid for subdomains in a general cookie jar. A receipt
        // transfer is narrower: leaving the issuing origin permanently drops its jar.
        private fun moveTo(url: HttpUrl) {
            val next = "${url.scheme}://${url.host}:${url.port}"
            if (next != origin) { cookies.clear(); origin = next }
        }
        @Synchronized fun save(url: HttpUrl, headers: List<String>) {
            moveTo(url)
            for (cookie in headers.take(64).mapNotNull { Cookie.parse(url, it) }) {
                cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                if (cookie.expiresAt > System.currentTimeMillis() && cookies.size < 64) cookies.add(cookie)
            }
        }
        @Synchronized fun forUrl(url: HttpUrl): List<Cookie> {
            moveTo(url)
            return cookies.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 10
        private val METHOD_PRESERVING_REDIRECTS = setOf(307, 308)
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        private fun isSameSiteStandardPort(page: java.net.URI, url: HttpUrl): Boolean =
            url.isHttps && url.port == DOWNLOAD_HTTPS_PORT &&
                DocumentDownloadPlan.site(page.host) == DocumentDownloadPlan.site(url.host)

        private fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
            first.scheme.equals(second.scheme, ignoreCase = true) &&
                first.host.equals(second.host, ignoreCase = true) &&
                first.port == second.port

        /** Browser cookies in their order, including same-named cookies for different paths;
         * a cookie the chain's server just set replaces the browser's cookies of that name. */
        internal fun cookieHeader(browser: String?, received: List<Cookie>): String? {
            val replaced = received.map { it.name }.toSet()
            val pairs = browser?.split(';')?.map { it.trim() }
                ?.filter { it.isNotEmpty() && it.substringBefore('=') !in replaced }.orEmpty() +
                received.map { it.name + "=" + it.value }
            val header = pairs.joinToString("; ")
            return header.takeIf { it.isNotEmpty() && it.length <= 32768 && it.all { c -> c.code in 0x20..0x7e } }
        }

        private fun systemTrustManager(): X509TrustManager =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
                .trustManagers.filterIsInstance<X509TrustManager>().first()

        private fun publicDns(): Dns = object : Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty() || addresses.any { !PublicIpAddressPolicy.isPublicRoutable(it) }) {
                    throw UnknownHostException("Public document server required")
                }
                return addresses
            }
        }
    }
}

/** A successful response must contain at least one byte, even when the length is unknown. */
internal fun copyReceipt(
    input: InputStream, output: OutputStream, expectedLength: Long,
    active: () -> Boolean = { true }, progress: (Long) -> Unit = {},
): BoundedDocumentCopy.Receipt {
    if (expectedLength == 0L) throw DocumentDownloadException(DocumentDownloadProblem.NOT_DOCUMENT)
    val receipt = BoundedDocumentCopy.copy(
        input, output, DocumentDownloadPlan.MAX_BYTES, expectedLength, active, progress,
    )
    if (receipt.bytes == 0L) throw DocumentDownloadException(DocumentDownloadProblem.NOT_DOCUMENT)
    return receipt
}

private fun stageFile(directory: File): File = try {
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Staging unavailable")
    StagedDocument.createFile(directory)
} catch (_: Exception) { throw DocumentDownloadException(DocumentDownloadProblem.STORAGE) }

private fun transferFailure(failure: Throwable): Throwable =
    if (failure is CancellationException || failure is DocumentDownloadException) failure
    else DocumentDownloadException(DocumentDownloadProblem.NETWORK)

private fun requireActive(plan: DocumentDownloadPlan, staged: StagedDocument? = null) {
    if (plan.clientIdentity?.isAuthorized() == false) {
        staged?.close()
        throw DocumentDownloadException(DocumentDownloadProblem.AUTHENTICATION)
    }
}
