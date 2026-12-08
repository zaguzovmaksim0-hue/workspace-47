package dev.junta.firmamobile.network

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

class ProfileHttpRequest internal constructor(
    val url: ValidatedNetworkUrl,
    body: ByteArray,
    internal val requestId: UUID = UUID.randomUUID(),
    internal val encodedQuery: String? = null,
) : Closeable {
    private var ownedBody: ByteArray? = body

    init {
        val hasBody = body.isNotEmpty()
        val hasQuery = !encodedQuery.isNullOrEmpty()
        require(hasBody.xor(hasQuery) && body.size <= MAX_REQUEST_BYTES)
        require(encodedQuery == null || isSafeEncodedQuery(encodedQuery))
    }

    @Synchronized
    internal fun <T> withBody(block: (ByteArray) -> T): T =
        block(checkNotNull(ownedBody) { "HTTP request body is closed" })

    @Synchronized
    internal fun duplicateForRetry(): ProfileHttpRequest = duplicateWithRequestId(requestId)

    @Synchronized
    internal fun duplicateWithRequestId(requestId: UUID): ProfileHttpRequest = ProfileHttpRequest(
        url = url,
        body = checkNotNull(ownedBody) { "HTTP request body is closed" }.copyOf(),
        requestId = requestId,
        encodedQuery = encodedQuery,
    )

    @Synchronized
    override fun close() {
        ownedBody?.fill(0)
        ownedBody = null
    }

    internal companion object {
        const val MAX_REQUEST_BYTES = 4 * 1024 * 1024
        const val MAX_QUERY_CHARS = 4 * 1024 * 1024
        private val SAFE_QUERY = Regex("[A-Za-z0-9_.~=&;-]+")

        private fun isSafeEncodedQuery(value: String): Boolean =
            value.isNotEmpty() && value.length <= MAX_QUERY_CHARS &&
                SAFE_QUERY.matches(value) && !value.startsWith('&') && !value.endsWith('&')
    }
}

class ProfileHttpResponse internal constructor(
    body: ByteArray,
) : Closeable {
    private var ownedBody: ByteArray? = body

    @Synchronized
    internal fun <T> withBody(block: (ByteArray) -> T): T =
        block(checkNotNull(ownedBody) { "HTTP response body is closed" })

    @Synchronized
    override fun close() {
        ownedBody?.fill(0)
        ownedBody = null
    }
}

enum class ProfileHttpFailure {
    INVALID_ENDPOINT,
    PRIVATE_ADDRESS,
    REDIRECT_BLOCKED,
    SESSION_EXPIRED,
    CONTENT_TYPE_INVALID,
    RESPONSE_TOO_LARGE,
    HTTP_ERROR,
    NETWORK_ERROR,
    DIRECT_CONNECT_UNAVAILABLE,
    TUNNEL_AUTH_UNAVAILABLE,
    TUNNEL_CONNECT_UNAVAILABLE,
    UPSTREAM_CONNECT_UNAVAILABLE,
    NETWORK_RESULT_UNCERTAIN,
}

sealed interface ProfileHttpResult {
    /** Numeric response metadata only; null when no valid HTTP status was observed. */
    val httpStatusCode: Int?

    data class Success(val response: ProfileHttpResponse) : ProfileHttpResult {
        // This transport admits protocol responses only for HTTP 200.
        override val httpStatusCode: Int = HttpURLConnection.HTTP_OK
    }

    class Failure internal constructor(
        internal val detail: ProfileHttpFailureDetail,
        httpStatusCode: Int?,
    ) : ProfileHttpResult {
        override val httpStatusCode: Int? = httpStatusCode?.takeIf { it in MIN_HTTP_STATUS..MAX_HTTP_STATUS }
        val code: ProfileHttpFailure
            get() = detail.code

        internal constructor(detail: ProfileHttpFailureDetail) : this(detail, null)

        constructor(code: ProfileHttpFailure) : this(
            ProfileHttpFailureDetail(
                code = code,
                phase = ProfileHttpFailurePhase.UNKNOWN,
                httpWriteStarted = true,
            ),
        )

        private companion object {
            const val MIN_HTTP_STATUS = 100
            const val MAX_HTTP_STATUS = 599
        }
    }
}

fun interface ProfileHttpTransport {
    fun post(
        request: ProfileHttpRequest,
        cancellation: ProfileHttpCancellation,
    ): ProfileHttpResult
}

class ProfileHttpCancellation internal constructor() {
    private val cancelled = AtomicBoolean(false)
    private val attempt = AtomicReference<ProfileHttpCallPhaseTracker?>(null)
    private var routeFallbackBound = false
    private val cancelActions = IdentityHashMap<() -> Unit, Int>()

    fun register(action: () -> Unit): Closeable {
        val invokeNow = synchronized(this) {
            if (cancelled.get()) {
                true
            } else {
                cancelActions[action] = (cancelActions[action] ?: 0) + 1
                false
            }
        }
        if (invokeNow) {
            runCleanup(action)
            return Closeable { }
        }
        val released = AtomicBoolean(false)
        return Closeable {
            if (released.compareAndSet(false, true)) release(action)
        }
    }

    @Synchronized
    private fun release(action: () -> Unit) {
        val count = cancelActions[action] ?: return
        if (count == 1) cancelActions.remove(action) else cancelActions[action] = count - 1
    }

    // Closing a socket must not prevent cancelling the call or DNS lookup that owns it.
    private fun runCleanup(action: () -> Unit) {
        runCatching(action).onFailure { if (it !is Exception) throw it }
    }

    fun cancel() {
        val actions = synchronized(this) {
            if (!cancelled.compareAndSet(false, true)) {
                emptyList()
            } else {
                cancelActions.keys.toList().also { cancelActions.clear() }
            }
        }
        actions.forEach(::runCleanup)
    }

    fun isCancelled(): Boolean = cancelled.get()

    internal fun bindRouteFallback(): Boolean = synchronized(this) {
        if (cancelled.get() || routeFallbackBound) return@synchronized false
        routeFallbackBound = true
        true
    }

    internal fun beginAttempt(tracker: ProfileHttpCallPhaseTracker): Boolean = synchronized(this) {
        if (cancelled.get()) return@synchronized false
        attempt.set(tracker)
        tracker.beginDns()
        true
    }

    internal fun snapshotFailure(code: ProfileHttpFailure): ProfileHttpFailureDetail =
        attempt.get()?.failure(code) ?: ProfileHttpFailureDetail(
            code = code,
            phase = ProfileHttpFailurePhase.UNKNOWN,
            httpWriteStarted = true,
        )
}

internal fun interface DnsResolver {
    fun resolve(host: String): List<InetAddress>
}

internal data class RawProfileHttpResponse(
    val statusCode: Int,
    val contentType: String?,
    val location: String?,
    val body: ByteArray,
)

internal fun interface ProfileHttpExecutor {
    fun post(
        url: URI,
        resolvedAddresses: List<InetAddress>,
        body: ByteArray,
        connectTimeoutMillis: Int,
        readTimeoutMillis: Int,
        maxResponseBytes: Int,
        cancellation: ProfileHttpCancellation,
        tracker: ProfileHttpCallPhaseTracker,
    ): RawProfileHttpResponse
}

internal class ProfileResponseTooLargeException : Exception()

class HttpsProfileHttpTransport internal constructor(
    private val urlPolicy: SafeNetworkUrlPolicy = SafeNetworkUrlPolicy(),
    private val dnsResolver: DnsResolver = DnsResolver { host ->
        InetAddress.getAllByName(host).toList()
    },
    private val tunnelSocketFactoryProvider: TunnelSocketFactoryProvider? = null,
    private val executor: ProfileHttpExecutor = OkHttpProfileHttpExecutor(tunnelSocketFactoryProvider),
    private val dnsTimeoutMillis: Long = DNS_TIMEOUT_MILLIS,
    private val dnsExecutor: ExecutorService = DNS_EXECUTOR,
) : ProfileHttpTransport {
    init {
        require(dnsTimeoutMillis > 0)
    }

    override fun post(
        request: ProfileHttpRequest,
        cancellation: ProfileHttpCancellation,
    ): ProfileHttpResult {
        val validated = urlPolicy.validateRequest(request.url.uri)
        if (validated !is NetworkUrlValidation.Allowed) {
            return ProfileHttpResult.Failure(cancellation.snapshotFailure(ProfileHttpFailure.INVALID_ENDPOINT))
        }
        val tracker = ProfileHttpCallPhaseTracker()
        if (!cancellation.beginAttempt(tracker)) {
            return ProfileHttpResult.Failure(cancellation.snapshotFailure(ProfileHttpFailure.NETWORK_ERROR))
        }
        // Use the canonical authority admitted by the policy for DNS, TLS and the HTTP request.
        val endpoint = validated.url.uri
        val addresses = resolveWithDeadline(endpoint.host, cancellation)
        if (addresses == null) {
            return ProfileHttpResult.Failure(tracker.dnsFailure(ProfileHttpFailure.NETWORK_ERROR))
        }
        val approvedAddresses = addresses.filter(PublicIpAddressPolicy::isPublicRoutable)
        if (approvedAddresses.isEmpty()) {
            return ProfileHttpResult.Failure(tracker.dnsFailure(ProfileHttpFailure.PRIVATE_ADDRESS))
        }

        val bodyCopy = try {
            request.withBody { it.copyOf() }
        } catch (_: Exception) {
            return ProfileHttpResult.Failure(tracker.failure(ProfileHttpFailure.NETWORK_ERROR))
        }
        val executionUrl = try {
            request.encodedQuery?.let { query -> URI(endpoint.toASCIIString() + "?" + query) } ?: endpoint
        } catch (_: Exception) {
            bodyCopy.fill(0)
            return ProfileHttpResult.Failure(tracker.failure(ProfileHttpFailure.INVALID_ENDPOINT))
        }
        val raw = try {
            executor.post(
                url = executionUrl,
                resolvedAddresses = approvedAddresses,
                body = bodyCopy,
                connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS,
                readTimeoutMillis = READ_TIMEOUT_MILLIS,
                maxResponseBytes = MAX_RESPONSE_BYTES,
                cancellation = cancellation,
                tracker = tracker,
            )
        } catch (_: ProfileResponseTooLargeException) {
            tracker.responseHeadersObserved()
            return ProfileHttpResult.Failure(tracker.failure(ProfileHttpFailure.RESPONSE_TOO_LARGE))
        } catch (_: Exception) {
            return ProfileHttpResult.Failure(tracker.failure(ProfileHttpFailure.NETWORK_ERROR))
        } finally {
            bodyCopy.fill(0)
        }

        // The returned HTTP response is write evidence even if the executor did not emit listener callbacks.
        tracker.responseHeadersObserved()
        fun fail(code: ProfileHttpFailure): ProfileHttpResult.Failure {
            raw.body.fill(0)
            return ProfileHttpResult.Failure(tracker.failure(code), raw.statusCode)
        }

        return when {
            raw.statusCode in 300..399 || raw.location != null ->
                fail(ProfileHttpFailure.REDIRECT_BLOCKED)
            raw.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED ||
                raw.statusCode == HttpURLConnection.HTTP_FORBIDDEN ->
                fail(ProfileHttpFailure.SESSION_EXPIRED)
            raw.statusCode != HttpURLConnection.HTTP_OK ->
                fail(ProfileHttpFailure.HTTP_ERROR)
            raw.body.size > MAX_RESPONSE_BYTES ->
                fail(ProfileHttpFailure.RESPONSE_TOO_LARGE)
            raw.contentType?.substringBefore(';')?.trim()?.lowercase() == TEXT_HTML ||
                raw.body.looksLikeHtml() ->
                fail(ProfileHttpFailure.SESSION_EXPIRED)
            !raw.contentType.isAcceptedProtocolType() ->
                fail(ProfileHttpFailure.CONTENT_TYPE_INVALID)
            else -> ProfileHttpResult.Success(ProfileHttpResponse(raw.body))
        }
    }

    private fun resolveWithDeadline(
        host: String,
        cancellation: ProfileHttpCancellation,
    ): List<InetAddress>? {
        val future = try {
            dnsExecutor.submit(Callable { dnsResolver.resolve(host) })
        } catch (_: RejectedExecutionException) {
            return null
        }
        return cancellation.register { future.cancel(true) }.use {
            try {
                future.get(dnsTimeoutMillis, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                future.cancel(true)
                null
            } catch (_: CancellationException) {
                null
            } catch (_: ExecutionException) {
                null
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                future.cancel(true)
                null
            }
        }
    }

    private fun ByteArray.looksLikeHtml(): Boolean {
        var start = 0
        while (start < size && this[start].toInt().toChar().isWhitespace()) start++
        return matchesAsciiIgnoreCase(start, "<html") ||
            matchesAsciiIgnoreCase(start, "<!doctype html")
    }

    private fun ByteArray.matchesAsciiIgnoreCase(start: Int, expected: String): Boolean {
        if (start + expected.length > size) return false
        return expected.indices.all { index ->
            this[start + index].toInt().toChar().lowercaseChar() == expected[index].lowercaseChar()
        }
    }

    private fun String?.isAcceptedProtocolType(): Boolean {
        if (this == null) return false
        // REAL E2E 42603787415: Lugo's clientsigner answers text/xml; each adapter still parses the body strictly.
        return substringBefore(';').trim().lowercase() in setOf(TEXT_PLAIN, TEXT_XML)
    }

    internal companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 15_000
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val DNS_TIMEOUT_MILLIS = 5_000L
        private const val TEXT_HTML = "text/html"
        private const val TEXT_PLAIN = "text/plain"
        private const val TEXT_XML = "text/xml"
        private val DNS_EXECUTOR = ThreadPoolExecutor(
            0,
            2,
            30,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            { task -> Thread(task, "profile-dns").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }
    }
}

internal class OkHttpProfileHttpExecutor(
    private val tunnelSocketFactoryProvider: TunnelSocketFactoryProvider? = null,
    private val clientBuilderFactory: () -> OkHttpClient.Builder = { OkHttpClient.Builder() },
) : ProfileHttpExecutor {
    override fun post(
        url: URI,
        resolvedAddresses: List<InetAddress>,
        body: ByteArray,
        connectTimeoutMillis: Int,
        readTimeoutMillis: Int,
        maxResponseBytes: Int,
        cancellation: ProfileHttpCancellation,
        tracker: ProfileHttpCallPhaseTracker,
    ): RawProfileHttpResponse {
        val approvedAddresses = resolvedAddresses.distinct()
        if (approvedAddresses.isEmpty()) throw UnknownHostException("No approved address")
        val client = buildClient(
            expectedHost = url.host,
            approvedAddresses = approvedAddresses,
            connectTimeoutMillis = connectTimeoutMillis,
            readTimeoutMillis = readTimeoutMillis,
            tracker = tracker,
            cancellation = cancellation,
        )
        val request = buildRequest(url, body)
        val call = client.newCall(request)
        return cancellation.register(call::cancel).use {
            call.execute().use { response ->
                RawProfileHttpResponse(
                    statusCode = response.code,
                    contentType = response.header("Content-Type"),
                    location = response.header("Location"),
                    body = if (response.code == HttpURLConnection.HTTP_OK) {
                        response.body.byteStream().use { it.readBounded(maxResponseBytes) }
                    } else {
                        ByteArray(0)
                    },
                )
            }
        }
    }

    internal fun buildRequest(url: URI, body: ByteArray): Request = Request.Builder()
        .url(url.toASCIIString())
        .header("Accept", "text/plain")
        .header("Origin", "https://${url.host}")
        .header("Cache-Control", "no-store")
        .post(OneShotFormRequestBody(body))
        .build()

    internal fun buildClient(
        expectedHost: String,
        approvedAddresses: List<InetAddress>,
        connectTimeoutMillis: Int,
        readTimeoutMillis: Int,
        tracker: ProfileHttpCallPhaseTracker,
        cancellation: ProfileHttpCancellation? = null,
    ): OkHttpClient {
        val approved = approvedAddresses.distinct()
        require(expectedHost.isNotBlank() && approved.isNotEmpty())
        val builder = clientBuilderFactory()
            .dns(
                Dns { hostname ->
                    if (hostname != expectedHost) {
                        throw UnknownHostException("Hostname is outside the endpoint contract")
                    }
                    approved
                },
            )
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .cache(null)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .protocols(listOf(Protocol.HTTP_1_1))
            .eventListenerFactory(EventListener.Factory { tracker })
            .connectTimeout(connectTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(readTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((connectTimeoutMillis + readTimeoutMillis).toLong(), TimeUnit.MILLISECONDS)
            .addNetworkInterceptor { chain ->
                val connectedAddress = chain.connection()?.route()?.socketAddress?.address
                if (connectedAddress !in approved) {
                    throw IOException("Connected address is outside the approved DNS set")
                }
                chain.proceed(chain.request())
            }
        tunnelSocketFactoryProvider?.let { provider ->
            builder.socketFactory(
                provider.create(
                    expectedUpstreamHost = expectedHost,
                    approvedUpstreamAddresses = approved.toSet(),
                    cancellation = requireNotNull(cancellation),
                ),
            )
        }
        return builder.build()
    }

    private fun InputStream.readBounded(maxBytes: Int): ByteArray {
        val output = ClearingByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        return try {
            var total = 0
            while (true) {
                val read = read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) throw ProfileResponseTooLargeException()
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } finally {
            buffer.fill(0)
            output.clear()
        }
    }

    private class ClearingByteArrayOutputStream : ByteArrayOutputStream() {
        fun clear() {
            buf.fill(0)
            reset()
        }
    }

    private class OneShotFormRequestBody(
        private val bytes: ByteArray,
    ) : RequestBody() {
        override fun contentType() = FORM_CONTENT_TYPE

        override fun contentLength(): Long = bytes.size.toLong()

        override fun isOneShot(): Boolean = true

        override fun writeTo(sink: BufferedSink) {
            sink.write(bytes)
        }
    }

    private companion object {
        val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()
    }
}
