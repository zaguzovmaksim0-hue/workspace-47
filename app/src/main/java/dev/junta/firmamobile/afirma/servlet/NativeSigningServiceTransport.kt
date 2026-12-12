package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.BoundedClearingAccumulator
import dev.junta.firmamobile.network.BoundedPublicDns
import dev.junta.firmamobile.network.chainCompletingSslContext
import dev.junta.firmamobile.network.chainCompletingTrustManager
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/** A phase may have reached its service before a response is lost. Never
 * describe that as a safe retry, and never log request fields or response XML. */
internal class NativeServiceException(val requestStarted: Boolean, val status: Int? = null) : IOException("Signing service phase did not complete")
internal fun interface NativeSigningServiceTransport {
    suspend fun exchange(endpoint: URI, form: Map<String, String>): AfirmaRetrievedBytes
}

internal class NativeHttpsSigningService(
    private val dns: Dns = BoundedPublicDns.publicDns("Non-public signing service"),
    private val clientBuilder: () -> OkHttpClient.Builder = {
        OkHttpClient.Builder()
            .sslSocketFactory(chainCompletingSslContext.socketFactory, chainCompletingTrustManager)
    },
) : NativeSigningServiceTransport {
    override suspend fun exchange(endpoint: URI, form: Map<String, String>): AfirmaRetrievedBytes {
        require(AfirmaEndpointPolicy.accepts(endpoint) && form.size in 1..32)
        require(form.keys.all { it.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,63}")) })
        require(NativeAfirmaLimits.acceptsPhaseForm(form))
        val maxResponse = if (form["op"] == "post" && "doc" in form) {
            NativeAfirmaLimits.PHASE_POST_WIRE_BYTES
        } else NativeAfirmaLimits.PHASE_METADATA_BYTES
        val encoded = FormBody.Builder().apply { form.forEach { (key, value) -> add(key, value) } }.build()
        val sent = AtomicBoolean(false)
        val body = object : RequestBody() {
            override fun contentType() = encoded.contentType()
            override fun contentLength() = encoded.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                if (!sent.compareAndSet(false, true)) throw IOException("Signing phase cannot be replayed")
                encoded.writeTo(sink)
            }
        }
        val request = Request.Builder().url(AfirmaEndpointPolicy.canonical(endpoint)).post(body).build()
        require(request.url.queryParameterNames.none { name -> form.keys.any { it.equals(name, true) } })
        val client = clientBuilder().dispatcher(BoundedPublicDns.NATIVE_SIGNING_LANE.dispatcher)
            .proxy(Proxy.NO_PROXY).dns(dns).cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS)
            .connectionPool(BoundedPublicDns.SHARED_EPHEMERAL_CONNECTION_POOL).build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            val prepared = BoundedPublicDns.NATIVE_SIGNING_LANE.prepare(
                call = call,
                deadlineMillis = TimeUnit.SECONDS.toMillis(60),
                callback = object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.failure(NativeServiceException(sent.get())))
                        }
                    }
                    override fun onResponse(call: Call, response: Response) {
                        var pending: AfirmaRetrievedBytes? = null
                        val result = runCatching {
                            response.use {
                                if (it.code != 200) throw NativeServiceException(sent.get(), it.code)
                                readResponse(it.body, maxResponse, sent.get()).also { bytes -> pending = bytes }
                            }
                        }.getOrElse { error ->
                            pending?.close()
                            if (error !is Exception) throw error
                            if (continuation.isActive) {
                                continuation.resumeWith(Result.failure(phaseFailure(error, sent.get())))
                            }
                            return
                        }
                        continuation.resume(result, onCancellation = { _, value, _ -> value.close() })
                    }
                },
            )
            continuation.invokeOnCancellation { prepared.abandon() }
            prepared.start()
        }
    }

    // An I/O error after the headers has the same replay ambiguity as onFailure.
    // Preserve explicit status failures and never expose the network exception text.
    private fun phaseFailure(error: Exception, sent: Boolean): Exception = when (error) {
        is NativeServiceException -> error
        is IOException -> NativeServiceException(sent)
        else -> error
    }

    private fun readResponse(
        source: okhttp3.ResponseBody,
        maxResponse: Int,
        sent: Boolean,
    ): AfirmaRetrievedBytes {
        val buffer = BoundedClearingAccumulator(maxResponse)
        try {
            require(source.contentLength() <= maxResponse)
            source.byteStream().use { input -> readBounded(input, buffer) }
            val bytes = buffer.toByteArray()
            if (bytes.isEmpty() || source.contentLength() >= 0 && bytes.size.toLong() != source.contentLength()) {
                bytes.fill(0)
                throw NativeServiceException(sent)
            }
            return AfirmaRetrievedBytes(bytes)
        } catch (_: IllegalArgumentException) {
            throw NativeServiceException(sent)
        } finally { buffer.clear() }
    }

    private fun readBounded(input: java.io.InputStream, buffer: BoundedClearingAccumulator) {
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        try {
            while (true) {
                val count = input.read(chunk)
                if (count == -1) break
                buffer.write(chunk, 0, count)
            }
        } finally { chunk.fill(0) }
    }

}
