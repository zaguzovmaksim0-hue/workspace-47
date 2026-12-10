package dev.junta.firmamobile.network

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Dns

internal data class SecureTunnelRelay(
    val host: String,
    val port: Int,
    val spkiPins: Set<String>,
) {
    init {
        require(host.isNotBlank()) { "Relay host is required" }
        require(port in 1..65535) { "Relay port is invalid" }
        require(spkiPins.isNotEmpty()) { "At least one relay pin is required" }
        spkiPins.forEach(::validatePin)
    }

    private companion object {
        fun validatePin(pin: String) {
            require(pin.startsWith(SPKI_PREFIX)) { "Relay pin is not a SHA-256 SPKI pin" }
            val encoded = pin.removePrefix(SPKI_PREFIX)
            val decoded = try {
                Base64.getDecoder().decode(encoded)
            } catch (_: IllegalArgumentException) {
                throw IllegalArgumentException("Relay pin is not base64")
            }
            require(decoded.size == SHA_256_SIZE && Base64.getEncoder().encodeToString(decoded) == encoded) {
                "Relay pin is not an exact SHA-256 value"
            }
        }

        const val SPKI_PREFIX = "sha256/"
        const val SHA_256_SIZE = 32
    }
}

internal fun interface TunnelCredentialProvider {
    fun acquire(): QATunnelCredential?
}

internal fun interface TunnelSocketFactoryProvider {
    fun create(
        expectedUpstreamHost: String,
        approvedUpstreamAddresses: Set<InetAddress>,
        cancellation: ProfileHttpCancellation,
    ): SocketFactory
}

internal interface SecureTunnelOuterSocketFactory {
    fun createRawSocket(): Socket

    fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket
}

private fun Set<InetAddress>.checkedTargets(): Set<InetAddress> = toSet().also { targets ->
    require(targets.isNotEmpty() && targets.all(PublicIpAddressPolicy::isUnscoped)) {
        "An approved unscoped WS024 address is required"
    }
}

@Suppress("LongParameterList")
internal class SecureTunnelSocketFactory(
    relay: SecureTunnelRelay,
    private val credentialProvider: TunnelCredentialProvider,
    expectedUpstreamHost: String,
    approvedUpstreamAddresses: Set<InetAddress>,
    private val cancellation: ProfileHttpCancellation,
    private val outerSocketFactory: SecureTunnelOuterSocketFactory = PlatformOuterSocketFactory,
    private val relayDns: Dns = Dns.SYSTEM,
    private val nanoClock: () -> Long = System::nanoTime,
) : SocketFactory() {
    private val relay = relay.copy(spkiPins = relay.spkiPins.toSet())
    private val expectedUpstreamHost = expectedUpstreamHost.also {
        require(it == SecureTunnelProtocol.FIXED_AUTHORITY.substringBefore(':')) {
            "Only the fixed WS024 upstream host is supported"
        }
    }
    private val approvedUpstreamAddresses = approvedUpstreamAddresses.checkedTargets()

    override fun createSocket(): Socket = TunnelBackedSocket(
        relay = relay,
        credentialProvider = credentialProvider,
        expectedUpstreamHost = expectedUpstreamHost,
        approvedUpstreamAddresses = approvedUpstreamAddresses,
        cancellation = cancellation,
        outerSocketFactory = outerSocketFactory,
        relayDns = relayDns,
        nanoClock = nanoClock,
    )

    override fun createSocket(host: String?, port: Int): Socket = unsupported()

    override fun createSocket(host: InetAddress?, port: Int): Socket = unsupported()

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = unsupported()

    override fun createSocket(host: InetAddress?, port: Int, localHost: InetAddress?, localPort: Int): Socket = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException(
        "WS024 tunnel sockets must be connected by OkHttp using a validated InetSocketAddress",
    )

    private object PlatformOuterSocketFactory : SecureTunnelOuterSocketFactory {
        override fun createRawSocket(): Socket = Socket()

        override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
            (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(rawSocket, relay.host, relay.port, true) as SSLSocket
    }
}

@Suppress("LongParameterList")
internal class TunnelBackedSocket(
    private val relay: SecureTunnelRelay,
    private val credentialProvider: TunnelCredentialProvider,
    private val expectedUpstreamHost: String,
    approvedUpstreamAddresses: Set<InetAddress>,
    private val cancellation: ProfileHttpCancellation,
    private val outerSocketFactory: SecureTunnelOuterSocketFactory,
    private val relayDns: Dns = Dns.SYSTEM,
    private val nanoClock: () -> Long = System::nanoTime,
) : Socket() {
    private val approvedUpstreamAddresses = approvedUpstreamAddresses.checkedTargets()
    private val lock = Any()

    init {
        require(expectedUpstreamHost == SecureTunnelProtocol.FIXED_AUTHORITY.substringBefore(':')) {
            "Only the fixed WS024 upstream host is supported"
        }
    }

    @Volatile
    private var outerSocket: SSLSocket? = null
    @Volatile
    private var rawSocket: Socket? = null
    private var cancellationRegistration: Closeable? = null
    private var closed = false
    private var connecting = false
    private var connected = false
    private var connectTimedOut = false
    private var inputShutdown = false
    private var outputShutdown = false
    private var logicalAddress: InetAddress? = null
    private var logicalPort = 0
    private var pendingSoTimeout = 0
    private var pendingTcpNoDelay = false
    private var pendingKeepAlive = false

    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        if (timeout < 0) throw IllegalArgumentException("timeout < 0")
        val accepted = validateEndpoint(endpoint)
        val deadlineNanos = if (timeout > 0) {
            nanoClock() + TimeUnit.MILLISECONDS.toNanos(timeout.toLong())
        } else {
            0L
        }
        synchronized(lock) {
            if (closed) throw SocketException("Socket is closed")
            if (connected || connecting || outerSocket != null || rawSocket != null) {
                throw SocketException("Socket is already connected")
            }
            connecting = true
            connectTimedOut = false
        }
        val deadlineFuture = scheduleConnectDeadline(timeout)
        try {
            connectThroughRelay(accepted, timeout, deadlineNanos)
        } catch (error: SocketTimeoutException) {
            throw error
        } catch (error: IOException) {
            val timedOut = synchronized(lock) { connectTimedOut }
            if (timedOut) {
                throw SocketTimeoutException("Tunnel connect timed out").apply { initCause(error) }
            }
            throw error
        } finally {
            deadlineFuture?.cancel(false)
            if (!isConnected) close()
        }
    }

    private fun scheduleConnectDeadline(timeout: Int): ScheduledFuture<*>? {
        if (timeout <= 0) return null
        return CONNECT_DEADLINE_EXECUTOR.schedule(
            { onConnectDeadlineExpired() },
            timeout.toLong(),
            TimeUnit.MILLISECONDS,
        )
    }

    internal fun onConnectDeadlineExpired() {
        val outerToClose: SSLSocket?
        val rawToClose: Socket?
        val registration: Closeable?
        synchronized(lock) {
            if (connected || closed) return
            connectTimedOut = true
            closed = true
            connecting = false
            outerToClose = outerSocket
            outerSocket = null
            rawToClose = rawSocket
            rawSocket = null
            registration = cancellationRegistration
            cancellationRegistration = null
        }
        dispatchNonBlockingAbort(rawToClose, outerToClose, registration)
    }

    private fun dispatchNonBlockingAbort(
        rawToClose: Socket?,
        outerToClose: SSLSocket?,
        registration: Closeable?,
    ) {
        val cleanup = Runnable {
            try {
                // Tear down the raw transport first so blocked TLS handshakes or
                // close_notify writes unblock promptly without stalling cleanup.
                closeQuietly(rawToClose)
            } finally {
                try {
                    closeQuietly(outerToClose)
                } finally {
                    registration?.close()
                }
            }
        }
        try {
            CONNECT_ABORT_EXECUTOR.execute(cleanup)
        } catch (_: RejectedExecutionException) {
            Thread(cleanup, "ws024-tunnel-abort-fallback").apply { isDaemon = true }.start()
        }
    }

    @Suppress("CyclomaticComplexMethod", "ThrowsCount")
    private fun connectThroughRelay(
        accepted: InetSocketAddress,
        timeout: Int,
        deadlineNanos: Long,
    ) {
        val candidates = resolveRelayAddresses(timeout, deadlineNanos)
        synchronized(lock) {
            if (closed || connectTimedOut || cancellation.isCancelled()) {
                throw SocketException("Socket is closed")
            }
            val registration = cancellation.register(::close)
            if (closed || connectTimedOut) {
                registration.close()
                throw SocketException("Socket is closed")
            }
            cancellationRegistration = registration
        }

        val raw = dialFirstReachableRelay(candidates, timeout, deadlineNanos)
        val outer = outerSocketFactory.createTlsSocket(raw, relay)
        synchronized(lock) {
            if (closed || connectTimedOut || cancellation.isCancelled()) {
                closeQuietly(outer)
                throw SocketException("Socket is closed")
            }
            outerSocket = outer
            // Retain ownership of both layers. TLS shutdown may fail before closing its delegate.
            outer.soTimeout = if (timeout > 0) remainingBudgetMillis(timeout, deadlineNanos) else pendingSoTimeout
            outer.tcpNoDelay = pendingTcpNoDelay
            outer.keepAlive = pendingKeepAlive
        }

        configureAndVerifyOuterTls(outer)
        if (timeout > 0) {
            val connectTimeout = remainingBudgetMillis(timeout, deadlineNanos)
            synchronized(lock) {
                if (closed || connectTimedOut || cancellation.isCancelled()) {
                    throw SocketException("Socket is closed")
                }
                outer.soTimeout = connectTimeout
            }
        }
        establishConnect(outer)
        synchronized(lock) {
            if (connectTimedOut || closed || cancellation.isCancelled()) {
                throw SocketException("Socket is closed")
            }
            if (timeout > 0 && deadlineNanos - nanoClock() <= 0L) {
                connectTimedOut = true
                throw SocketTimeoutException("Tunnel connect timed out")
            }
            outer.soTimeout = pendingSoTimeout
            logicalAddress = accepted.address
            logicalPort = accepted.port
            connected = true
            connecting = false
        }
    }

    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "ThrowsCount", "InstanceOfCheckForException")
    private fun dialFirstReachableRelay(
        candidates: List<InetAddress>,
        timeout: Int,
        deadlineNanos: Long,
    ): Socket {
        var lastError: IOException? = null
        for ((index, candidate) in candidates.withIndex()) {
            val raw = outerSocketFactory.createRawSocket()
            synchronized(lock) {
                if (closed || connectTimedOut || cancellation.isCancelled()) {
                    closeQuietly(raw)
                    throw SocketException("Socket is closed")
                }
                rawSocket = raw
            }
            val relayAddr = InetAddress.getByAddress(relay.host, candidate.address)
            try {
                val remainingMillis = remainingBudgetMillis(timeout, deadlineNanos)
                val remainingCandidates = candidates.size - index
                val attemptTimeout = if (timeout == 0 || remainingCandidates <= 1) {
                    remainingMillis
                } else {
                    (remainingMillis / remainingCandidates).coerceAtLeast(1)
                }
                raw.connect(InetSocketAddress(relayAddr, relay.port), attemptTimeout)
                return raw
            } catch (error: IOException) {
                synchronized(lock) {
                    if (rawSocket === raw) rawSocket = null
                }
                closeQuietly(raw)
                val aborted = synchronized(lock) { closed || connectTimedOut } || cancellation.isCancelled()
                val overallExpired = timeout > 0 && deadlineNanos - nanoClock() <= 0L
                val hasMore = index + 1 < candidates.size
                if (aborted || overallExpired || !hasMore) {
                    if (overallExpired && error !is SocketTimeoutException) {
                        throw SocketTimeoutException("Tunnel connect timed out").apply { initCause(error) }
                    }
                    throw error
                }
                lastError = error
            }
        }
        throw lastError ?: SocketException("Unable to reach relay")
    }

    private fun remainingBudgetMillis(timeout: Int, deadlineNanos: Long): Int {
        if (timeout == 0) return 0
        val remainingNanos = deadlineNanos - nanoClock()
        if (remainingNanos <= 0L) throw SocketTimeoutException("Tunnel connect timed out")
        return TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun resolveRelayAddresses(timeout: Int, deadlineNanos: Long): List<InetAddress> {
        val dnsTimeoutMillis = if (timeout > 0) {
            minOf(BoundedPublicDns.DEFAULT_DNS_TIMEOUT_MILLIS, remainingBudgetMillis(timeout, deadlineNanos).toLong())
        } else {
            BoundedPublicDns.DEFAULT_DNS_TIMEOUT_MILLIS
        }
        val addresses = BoundedPublicDns.resolveWithDeadline(
            host = relay.host,
            timeoutMillis = dnsTimeoutMillis,
            cancellation = cancellation,
            resolver = relayDns::lookup,
        )
        val vetted = addresses
            .filter(PublicIpAddressPolicy::isPublicRoutable)
            .distinct()
            .take(MAX_RELAY_ADDRESS_ATTEMPTS)
        if (vetted.isEmpty()) throw UnknownHostException("Non-public relay address")
        return vetted
    }

    private fun validateEndpoint(endpoint: SocketAddress?): InetSocketAddress {
        val inet = endpoint as? InetSocketAddress ?: throw SocketException("A resolved InetSocketAddress is required")
        if (inet.isUnresolved) throw SocketException("An unresolved upstream address is not allowed")
        // Inet6Address.equals compares only the bytes, not the interface/zone identifier.
        val address = inet.address
        if (inet.port != HTTPS_PORT || !PublicIpAddressPolicy.isUnscoped(address) ||
            address !in approvedUpstreamAddresses
        ) {
            throw SocketException("Upstream address is outside the validated WS024 route")
        }
        return inet
    }

    private fun configureAndVerifyOuterTls(outer: SSLSocket) {
        val supported = outer.supportedProtocols.toSet()
        if (TLS_1_2 !in supported) throw SSLPeerUnverifiedException("Relay TLS 1.2 is unavailable")
        outer.enabledProtocols = buildList {
            if (TLS_1_3 in supported) add(TLS_1_3)
            add(TLS_1_2)
        }.toTypedArray()
        configureHttp11Alpn(outer)
        outer.startHandshake()
        verifyHttp11Alpn(outer)
        val session = outer.session
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(relay.host, session)) {
            throw SSLPeerUnverifiedException("Relay hostname verification failed")
        }
        val matchesPinnedSpki = try {
            session.peerCertificates
                .filterIsInstance<X509Certificate>()
                .any { certificate -> pinFor(certificate) in relay.spkiPins }
        } catch (_: Exception) {
            false
        }
        if (!matchesPinnedSpki) throw SSLPeerUnverifiedException("Relay pin verification failed")
    }

    private fun configureHttp11Alpn(outer: SSLSocket) {
        val parameters = outer.sslParameters
        try {
            val setter = try {
                SSLParameters::class.java.getMethod(
                    "setApplicationProtocols",
                    Array<String>::class.java,
                )
            } catch (_: NoSuchMethodException) {
                parameters.javaClass.getMethod(
                    "setApplicationProtocols",
                    Array<String>::class.java,
                )
            }
            setter.invoke(parameters, arrayOf<String>(HTTP_1_1_ALPN))
            outer.sslParameters = parameters
        } catch (_: ReflectiveOperationException) {
            throw SSLPeerUnverifiedException("Relay ALPN is unavailable")
        } catch (_: RuntimeException) {
            throw SSLPeerUnverifiedException("Relay ALPN is unavailable")
        }
    }

    @Suppress("ThrowsCount")
    private fun verifyHttp11Alpn(outer: SSLSocket) {
        val negotiated = try {
            val getter = try {
                SSLSocket::class.java.getMethod("getApplicationProtocol")
            } catch (_: NoSuchMethodException) {
                outer.javaClass.getMethod("getApplicationProtocol")
            }
            getter.invoke(outer) as? String
        } catch (_: ReflectiveOperationException) {
            throw SSLPeerUnverifiedException("Relay ALPN is unavailable")
        } catch (_: RuntimeException) {
            throw SSLPeerUnverifiedException("Relay ALPN is unavailable")
        }
        if (negotiated != HTTP_1_1_ALPN) {
            throw SSLPeerUnverifiedException("Relay ALPN mismatch")
        }
    }

    private fun establishConnect(outer: SSLSocket) {
        val credential = credentialProvider.acquire() ?: throw IOException("Tunnel credential is unavailable")
        var requestBytes: ByteArray? = null
        try {
            requestBytes = credential.withValue { authorization ->
                SecureTunnelProtocol.encodeConnect(SecureTunnelConnectRequest(authorization = authorization))
            }
            outer.outputStream.write(requestBytes)
            outer.outputStream.flush()
            if (SecureTunnelProtocol.readResponse(outer.inputStream) !is SecureTunnelConnectResult.Established) {
                throw IOException("Tunnel CONNECT was rejected")
            }
        } finally {
            requestBytes?.fill(0)
            credential.close()
        }
    }

    override fun getInputStream(): InputStream = establishedSocket().inputStream

    override fun getOutputStream(): OutputStream = establishedSocket().outputStream

    override fun setSoTimeout(timeout: Int) {
        if (timeout < 0) throw IllegalArgumentException("timeout < 0")
        synchronized(lock) {
            pendingSoTimeout = timeout
            outerSocket?.soTimeout = timeout
        }
    }

    override fun getSoTimeout(): Int = synchronized(lock) { outerSocket?.soTimeout ?: pendingSoTimeout }

    override fun shutdownInput() {
        synchronized(lock) {
            establishedSocketLocked().shutdownInput()
            inputShutdown = true
        }
    }

    override fun shutdownOutput() {
        synchronized(lock) {
            establishedSocketLocked().shutdownOutput()
            outputShutdown = true
        }
    }

    override fun isConnected(): Boolean = synchronized(lock) { connected }

    override fun isClosed(): Boolean = synchronized(lock) { closed }

    override fun isInputShutdown(): Boolean = synchronized(lock) { inputShutdown }

    override fun isOutputShutdown(): Boolean = synchronized(lock) { outputShutdown }

    override fun getInetAddress(): InetAddress? = synchronized(lock) { logicalAddress }

    override fun getRemoteSocketAddress(): SocketAddress? = synchronized(lock) {
        logicalAddress?.let { InetSocketAddress(it, logicalPort) }
    }

    override fun getPort(): Int = synchronized(lock) { logicalPort }

    override fun getLocalAddress(): InetAddress = synchronized(lock) {
        outerSocket?.localAddress ?: super.getLocalAddress()
    }

    override fun getLocalSocketAddress(): SocketAddress? = synchronized(lock) { outerSocket?.localSocketAddress }

    override fun getLocalPort(): Int = synchronized(lock) { outerSocket?.localPort ?: 0 }

    override fun setTcpNoDelay(on: Boolean) {
        synchronized(lock) {
            pendingTcpNoDelay = on
            outerSocket?.tcpNoDelay = on
        }
    }

    override fun getTcpNoDelay(): Boolean = synchronized(lock) { outerSocket?.tcpNoDelay ?: pendingTcpNoDelay }

    override fun setKeepAlive(on: Boolean) {
        synchronized(lock) {
            pendingKeepAlive = on
            outerSocket?.keepAlive = on
        }
    }

    override fun getKeepAlive(): Boolean = synchronized(lock) { outerSocket?.keepAlive ?: pendingKeepAlive }

    override fun close() {
        val outerToClose: SSLSocket?
        val rawToClose: Socket?
        val registration: Closeable?
        synchronized(lock) {
            if (closed) return
            closed = true
            connecting = false
            outerToClose = outerSocket
            outerSocket = null
            rawToClose = rawSocket
            rawSocket = null
            registration = cancellationRegistration
            cancellationRegistration = null
        }
        try {
            closeQuietly(outerToClose)
        } finally {
            try {
                closeQuietly(rawToClose)
            } finally {
                registration?.close()
            }
        }
    }

    private fun establishedSocket(): SSLSocket = synchronized(lock) { establishedSocketLocked() }

    private fun establishedSocketLocked(): SSLSocket {
        if (!connected || closed) throw SocketException("Socket is not connected")
        return outerSocket ?: throw SocketException("Socket is closed")
    }

    private fun pinFor(certificate: X509Certificate): String = SPKI_PREFIX + Base64.getEncoder().encodeToString(
        MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded),
    )

    private fun closeQuietly(socket: Socket?) {
        try {
            socket?.close()
        } catch (_: IOException) {
            // A rejected route never needs a second error channel.
        }
    }

    private companion object {
        private val abortThreadCounter = AtomicInteger(1)
        val CONNECT_DEADLINE_EXECUTOR = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "ws024-tunnel-deadline").apply { isDaemon = true }
        }.apply {
            removeOnCancelPolicy = true
        }
        val CONNECT_ABORT_EXECUTOR = ThreadPoolExecutor(
            2,
            8,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(256),
            { task ->
                Thread(task, "ws024-tunnel-abort-${abortThreadCounter.getAndIncrement()}").apply { isDaemon = true }
            },
        ).apply { allowCoreThreadTimeOut(true) }
        const val MAX_RELAY_ADDRESS_ATTEMPTS = 4
        const val HTTPS_PORT = 443
        const val TLS_1_2 = "TLSv1.2"
        const val TLS_1_3 = "TLSv1.3"
        const val HTTP_1_1_ALPN = "http/1.1"
        const val SPKI_PREFIX = "sha256/"
    }
}
