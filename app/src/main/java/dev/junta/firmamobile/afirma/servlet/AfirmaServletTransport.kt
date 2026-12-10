package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.network.BoundedPublicDns
import dev.junta.firmamobile.network.chainCompletingSslContext
import dev.junta.firmamobile.network.chainCompletingTrustManager
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.Response

internal const val AFIRMA_MAX_RESULT_CHARS = NativeAfirmaLimits.RESULT_CHARS

internal enum class AfirmaDeliveryResult {
    ACKNOWLEDGED,
    HANDED_TO_PAGE,
    REJECTED,
    NOT_SENT,
    UNCERTAIN,
}

/** One explicitly approved upload; ACKNOWLEDGED means storage replied OK, not
 * that a government service accepted the signature or submitted a document. */
internal fun interface AfirmaResultTransport {
    suspend fun store(endpoint: URI, sessionId: String, result: String): AfirmaDeliveryResult
}

internal enum class AfirmaRetrievalProblem { NOT_SENT, UNAVAILABLE, UNCERTAIN, TOO_LARGE, INVALID, UNSUPPORTED, CANCELLED, EXPIRED }
internal class AfirmaRetrievalException(val problem: AfirmaRetrievalProblem) : IOException("AutoFirma configuration retrieval: $problem")
internal fun interface AfirmaRequestTransport {
    suspend fun retrieve(endpoint: URI, fileId: String): AfirmaRetrievedBytes
}

internal object AfirmaEndpointPolicy {
    fun canonical(uri: URI): HttpUrl {
        require(accepts(uri)) { "Invalid AutoFirma endpoint" }
        return uri.toASCIIString().toHttpUrl()
    }

    /** Same encoded path, authority and non-default port as the actual HTTP request. */
    fun recipient(uri: URI): String = canonical(uri).newBuilder().query(null).build().toString()

    private val DNS = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+", RegexOption.IGNORE_CASE)
    private val NUMERIC_TLD = Regex("(?:[0-9]+|0x[0-9a-f]+)", RegexOption.IGNORE_CASE)
    private val BLOCKED_TLDS = setOf("localhost", "local", "internal", "arpa")
    fun accepts(uri: URI): Boolean = runCatching {
        val text = uri.toASCIIString()
        val host = uri.host ?: return false
        val port = if (uri.port == -1) 443 else uri.port
        val tld = host.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
        uri.scheme.equals("https", true) && !uri.isOpaque &&
            uri.rawUserInfo == null && uri.rawFragment == null &&
            text.length <= 8192 && text.none { it.isISOControl() || it == '\\' } &&
            host.length <= 253 && DNS.matches(host) &&
            host.any { !it.isDigit() && it != '.' } &&
            tld !in BLOCKED_TLDS && !NUMERIC_TLD.matches(tld) && port in 1..65535
    }.getOrDefault(false)
}

/** Fresh client configuration, no site cookies, authorization or client key.
 * DNS results are validated before the connect; redirects and retries are off.
 * Existing HTTPS query routing is preserved, but the protocol's own form keys
 * must not also be supplied by the endpoint URL (ambiguous duplicate params).
 */
internal class AfirmaServletTransport(
    private val dns: Dns = BoundedPublicDns.publicDns("Non-public intermediate server"),
    private val clientBuilder: () -> OkHttpClient.Builder = {
        OkHttpClient.Builder()
            .sslSocketFactory(chainCompletingSslContext.socketFactory, chainCompletingTrustManager)
    },
) : AfirmaResultTransport, AfirmaRequestTransport {
    override suspend fun store(endpoint: URI, sessionId: String, result: String): AfirmaDeliveryResult {
        if (!AfirmaEndpointPolicy.accepts(endpoint) || !SESSION_ID.matches(sessionId) ||
            result.isEmpty() || result.length > MAX_RESULT_CHARS || result.any { it.code !in 0x20..0x7e }
        ) return AfirmaDeliveryResult.NOT_SENT
        val encodedForm = FormBody.Builder()
            .add("op", "put").add("v", "1_0").add("id", sessionId).add("dat", result).build()
        val written = AtomicBoolean(false)
        val requestBody = object : RequestBody() {
            override fun contentType() = encodedForm.contentType()
            override fun contentLength() = encodedForm.contentLength()
            // retryOnConnectionFailure=false alone does not prevent 503 +
            // Retry-After:0 follow-ups. A signature upload is strictly one-shot.
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                if (!written.compareAndSet(false, true)) throw IOException("Result upload cannot be repeated")
                encodedForm.writeTo(sink)
            }
        }
        val request = runCatching {
            Request.Builder().url(AfirmaEndpointPolicy.canonical(endpoint)).post(requestBody).build()
        }
            .getOrNull() ?: return AfirmaDeliveryResult.NOT_SENT
        if (request.url.queryParameterNames.any { it.lowercase(java.util.Locale.ROOT) in RESERVED_QUERY_KEYS }) {
            return AfirmaDeliveryResult.NOT_SENT
        }
        val bodyStarted = AtomicBoolean(false)
        val client = clientBuilder()
            .dispatcher(BoundedPublicDns.AFIRMA_SERVLET_LANE.dispatcher)
            .proxy(Proxy.NO_PROXY)
            .dns(dns)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(okhttp3.Authenticator.NONE)
            .proxyAuthenticator(okhttp3.Authenticator.NONE)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS)
            .connectionPool(BoundedPublicDns.SHARED_EPHEMERAL_CONNECTION_POOL)
            .eventListener(object : EventListener() {
                override fun requestBodyStart(call: Call) { bodyStarted.set(true) }
            }).build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            val prepared = BoundedPublicDns.AFIRMA_SERVLET_LANE.prepare(
                call = call,
                deadlineMillis = TimeUnit.SECONDS.toMillis(45),
                callback = object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(
                            if (bodyStarted.get()) AfirmaDeliveryResult.UNCERTAIN else AfirmaDeliveryResult.NOT_SENT,
                        )
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val value = response.use {
                            try {
                                val body = it.body
                                if (it.code != 200) return@use AfirmaDeliveryResult.REJECTED
                                val source = body.source()
                                if (source.request(MAX_ACK_BYTES + 1L)) return@use AfirmaDeliveryResult.REJECTED
                                val bytes = source.readByteArray()
                                try {
                                    val ackOk = bytes.size <= MAX_ACK_BYTES &&
                                        bytes.toString(Charsets.US_ASCII).trim() == "OK"
                                    if (ackOk) {
                                        AfirmaDeliveryResult.ACKNOWLEDGED
                                    } else AfirmaDeliveryResult.REJECTED
                                } finally { bytes.fill(0) }
                            } catch (_: IOException) {
                                AfirmaDeliveryResult.UNCERTAIN
                            }
                        }
                        if (continuation.isActive) continuation.resume(value)
                    }
                },
            )
            continuation.invokeOnCancellation { prepared.abandon() }
            prepared.start()
        }
    }

    override suspend fun retrieve(endpoint: URI, fileId: String): AfirmaRetrievedBytes {
        if (!AfirmaEndpointPolicy.accepts(endpoint) || !SESSION_ID.matches(fileId)) {
            throw AfirmaRetrievalException(AfirmaRetrievalProblem.NOT_SENT)
        }
        val form = FormBody.Builder().add("op", "get").add("v", "1_0").add("id", fileId).build()
        val written = AtomicBoolean(false)
        val body = object : RequestBody() {
            override fun contentType() = form.contentType()
            override fun contentLength() = form.contentLength()
            // The official retriever deletes the file after read. Even a GET
            // protocol operation is not safe to retry after an uncertain POST.
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                if (!written.compareAndSet(false, true)) throw IOException("Configuration retrieval is one-shot")
                form.writeTo(sink)
            }
        }
        val request = runCatching { Request.Builder().url(AfirmaEndpointPolicy.canonical(endpoint)).post(body).build() }
            .getOrNull() ?: throw AfirmaRetrievalException(AfirmaRetrievalProblem.NOT_SENT)
        if (request.url.queryParameterNames.any { it.lowercase(java.util.Locale.ROOT) in RESERVED_QUERY_KEYS }) {
            throw AfirmaRetrievalException(AfirmaRetrievalProblem.NOT_SENT)
        }
        val sent = AtomicBoolean(false)
        val client = clientBuilder().dispatcher(BoundedPublicDns.AFIRMA_SERVLET_LANE.dispatcher)
            .proxy(Proxy.NO_PROXY).dns(dns).cookieJar(CookieJar.NO_COOKIES)
            .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS)
            .connectionPool(BoundedPublicDns.SHARED_EPHEMERAL_CONNECTION_POOL)
            .eventListener(object : EventListener() { override fun requestBodyStart(call: Call) { sent.set(true) } })
            .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            val prepared = BoundedPublicDns.AFIRMA_SERVLET_LANE.prepare(
                call = call,
                deadlineMillis = TimeUnit.SECONDS.toMillis(45),
                callback = object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(AfirmaRetrievalException(
                            if (sent.get()) AfirmaRetrievalProblem.UNCERTAIN else AfirmaRetrievalProblem.NOT_SENT,
                        )))
                    }
                    override fun onResponse(call: Call, response: Response) {
                        var owned: AfirmaRetrievedBytes? = null
                        var failure: AfirmaRetrievalException? = null
                        try {
                            response.use {
                                if (it.code != 200) throw AfirmaRetrievalException(AfirmaRetrievalProblem.UNAVAILABLE)
                                val body = it.body
                                if (body.contentLength() > AfirmaDeferredInvocation.MAX_WIRE_BYTES) {
                                    throw AfirmaRetrievalException(AfirmaRetrievalProblem.TOO_LARGE)
                                }
                                val stream = body.source()
                                if (stream.request(AfirmaDeferredInvocation.MAX_WIRE_BYTES + 1L)) {
                                    throw AfirmaRetrievalException(AfirmaRetrievalProblem.TOO_LARGE)
                                }
                                val bytes = stream.readByteArray()
                                if (bytes.isEmpty()) throw AfirmaRetrievalException(AfirmaRetrievalProblem.INVALID)
                                if (bytes.size >= 4 && bytes[0].toInt().toChar().equals('e', true) &&
                                    bytes[1].toInt().toChar().equals('r', true) &&
                                    bytes[2].toInt().toChar().equals('r', true) &&
                                    bytes[3] == 45.toByte()
                                ) {
                                    bytes.fill(0)
                                    throw AfirmaRetrievalException(AfirmaRetrievalProblem.UNAVAILABLE)
                                }
                                owned = AfirmaRetrievedBytes(bytes)
                            }
                        } catch (e: AfirmaRetrievalException) { failure = e }
                        catch (_: IOException) { failure = AfirmaRetrievalException(AfirmaRetrievalProblem.UNCERTAIN) }
                        catch (_: Exception) { failure = AfirmaRetrievalException(AfirmaRetrievalProblem.INVALID) }
                        val value = owned
                        if (value != null) {
                            if (continuation.isActive) {
                                continuation.resume(value, onCancellation = { _, result, _ -> result.close() })
                            } else value.close()
                        } else if (continuation.isActive) {
                            val err = failure ?: AfirmaRetrievalException(AfirmaRetrievalProblem.INVALID)
                            continuation.resumeWith(Result.failure(err))
                        }
                    }
                },
            )
            continuation.invokeOnCancellation { prepared.abandon() }
            prepared.start()
        }
    }

    private companion object {
        val SESSION_ID = Regex("[A-Za-z0-9_-]{1,128}")
        val RESERVED_QUERY_KEYS = setOf("op", "v", "id", "dat")
        const val MAX_RESULT_CHARS = AFIRMA_MAX_RESULT_CHARS
        const val MAX_ACK_BYTES = 256
    }
}
