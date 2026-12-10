package dev.junta.firmamobile.network

import dev.junta.firmamobile.afirma.servlet.AfirmaEndpointPolicy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import kotlin.reflect.KClass
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.tls.HeldCertificate
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayNetworkHardeningTest {
    @Test
    fun tunnelAppliesConnectBudgetSoTimeoutDuringHandshakeAndConnectThenRestoresPendingTimeout() {
        val relayCertificate = HeldCertificate.Builder()
            .commonName("relay.example")
            .addSubjectAlternativeName("relay.example")
            .build()
        val pin = "sha256/" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(relayCertificate.certificate.publicKey.encoded),
        )
        val observedTimeouts = mutableListOf<Int>()
        val raw = object : Socket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
        }
        val tls = object : SSLSocket() {
            private var currentSoTimeout = 0
            private val input = object : ByteArrayInputStream(
                "HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray(),
            ) {
                override fun read(): Int {
                    observedTimeouts += currentSoTimeout
                    return super.read()
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    observedTimeouts += currentSoTimeout
                    return super.read(b, off, len)
                }
            }
            private val output = ByteArrayOutputStream()
            private var enabled = arrayOf("TLSv1.3", "TLSv1.2")

            override fun setSoTimeout(timeout: Int) {
                currentSoTimeout = timeout
            }
            override fun getSoTimeout(): Int = currentSoTimeout
            override fun getInputStream(): InputStream = input
            override fun getOutputStream(): ByteArrayOutputStream = output
            override fun getSupportedCipherSuites(): Array<String> = emptyArray()
            override fun getEnabledCipherSuites(): Array<String> = emptyArray()
            override fun setEnabledCipherSuites(suites: Array<String>) = Unit
            override fun getSupportedProtocols(): Array<String> = arrayOf("TLSv1.3", "TLSv1.2")
            override fun getEnabledProtocols(): Array<String> = enabled.copyOf()
            override fun setEnabledProtocols(protocols: Array<String>) { enabled = protocols }
            override fun getSession(): SSLSession = fakeSession(relayCertificate.certificate)
            override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
            override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
            override fun startHandshake() { observedTimeouts += currentSoTimeout }
            override fun setUseClientMode(mode: Boolean) = Unit
            override fun getUseClientMode(): Boolean = true
            override fun setNeedClientAuth(need: Boolean) = Unit
            override fun getNeedClientAuth(): Boolean = false
            override fun setWantClientAuth(want: Boolean) = Unit
            override fun getWantClientAuth(): Boolean = false
            override fun setEnableSessionCreation(flag: Boolean) = Unit
            override fun getEnableSessionCreation(): Boolean = true
            override fun getApplicationProtocol(): String = "http/1.1"
            override fun close() = Unit
        }
        val previousVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        HttpsURLConnection.setDefaultHostnameVerifier { host, _ -> host == "relay.example" }
        try {
            val socket = SecureTunnelSocketFactory(
                relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                expectedUpstreamHost = "ws024.juntadeandalucia.es",
                approvedUpstreamAddresses = setOf(InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))),
                cancellation = ProfileHttpCancellation(),
                outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                    override fun createRawSocket(): Socket = raw
                    override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket = tls
                },
                relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
            ).createSocket()
            socket.soTimeout = 42_000
            val target = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))
            socket.connect(InetSocketAddress(target, 443), 5_000)

            assertTrue(observedTimeouts.size >= 2)
            assertTrue(observedTimeouts.all { it in 1..5_000 })
            assertEquals(42_000, socket.soTimeout)
            socket.close()
        } finally {
            HttpsURLConnection.setDefaultHostnameVerifier(previousVerifier)
        }
    }

    @Test
    fun tunnelRejectsNonPublicRelayIpAndMismatchedAlpn() {
        val relayCertificate = HeldCertificate.Builder()
            .commonName("relay.example")
            .addSubjectAlternativeName("relay.example")
            .build()
        val pin = "sha256/" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(relayCertificate.certificate.publicKey.encoded),
        )
        val approved = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))

        val privateRelaySocket = SecureTunnelSocketFactory(
            relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
            credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
            expectedUpstreamHost = "ws024.juntadeandalucia.es",
            approvedUpstreamAddresses = setOf(approved),
            cancellation = ProfileHttpCancellation(),
            outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                override fun createRawSocket(): Socket = error("must not dial non-public relay")
                override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket = error("unused")
            },
            relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) },
        ).createSocket()
        assertThrows(UnknownHostException::class.java) {
            privateRelaySocket.connect(InetSocketAddress(approved, 443), 1_000)
        }

        val badAlpnTls = object : SSLSocket() {
            private var enabled = arrayOf("TLSv1.3", "TLSv1.2")
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getOutputStream(): ByteArrayOutputStream = ByteArrayOutputStream()
            override fun getSupportedCipherSuites(): Array<String> = emptyArray()
            override fun getEnabledCipherSuites(): Array<String> = emptyArray()
            override fun setEnabledCipherSuites(suites: Array<String>) = Unit
            override fun getSupportedProtocols(): Array<String> = arrayOf("TLSv1.3", "TLSv1.2")
            override fun getEnabledProtocols(): Array<String> = enabled.copyOf()
            override fun setEnabledProtocols(protocols: Array<String>) { enabled = protocols }
            override fun getSession(): SSLSession = fakeSession(relayCertificate.certificate)
            override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
            override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
            override fun startHandshake() = Unit
            override fun setUseClientMode(mode: Boolean) = Unit
            override fun getUseClientMode(): Boolean = true
            override fun setNeedClientAuth(need: Boolean) = Unit
            override fun getNeedClientAuth(): Boolean = false
            override fun setWantClientAuth(want: Boolean) = Unit
            override fun getWantClientAuth(): Boolean = false
            override fun setEnableSessionCreation(flag: Boolean) = Unit
            override fun getEnableSessionCreation(): Boolean = true
            override fun getApplicationProtocol(): String = "h2"
            override fun close() = Unit
        }
        val badAlpnSocket = SecureTunnelSocketFactory(
            relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
            credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
            expectedUpstreamHost = "ws024.juntadeandalucia.es",
            approvedUpstreamAddresses = setOf(approved),
            cancellation = ProfileHttpCancellation(),
            outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                override fun createRawSocket(): Socket = object : Socket() {
                    override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
                }
                override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket = badAlpnTls
            },
            relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
        ).createSocket()
        assertThrows(SSLPeerUnverifiedException::class.java) {
            badAlpnSocket.connect(InetSocketAddress(approved, 443), 1_000)
        }
    }

    @Test
    fun tunnelEnforcesAbsoluteConnectDeadlineAndClosesSocket() {
        val relayCertificate = HeldCertificate.Builder()
            .commonName("relay.example")
            .addSubjectAlternativeName("relay.example")
            .build()
        val pin = "sha256/" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(relayCertificate.certificate.publicKey.encoded),
        )
        val approved = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))
        val closedLatch = CountDownLatch(1)
        val blockingTls = object : SSLSocket() {
            private var enabled = arrayOf("TLSv1.3", "TLSv1.2")
            private val input = object : InputStream() {
                override fun read(): Int {
                    assertTrue(closedLatch.await(5, TimeUnit.SECONDS))
                    throw SocketException("closed by deadline")
                }
            }

            override fun getInputStream(): InputStream = input
            override fun getOutputStream(): ByteArrayOutputStream = ByteArrayOutputStream()
            override fun getSupportedCipherSuites(): Array<String> = emptyArray()
            override fun getEnabledCipherSuites(): Array<String> = emptyArray()
            override fun setEnabledCipherSuites(suites: Array<String>) = Unit
            override fun getSupportedProtocols(): Array<String> = arrayOf("TLSv1.3", "TLSv1.2")
            override fun getEnabledProtocols(): Array<String> = enabled.copyOf()
            override fun setEnabledProtocols(protocols: Array<String>) { enabled = protocols }
            override fun getSession(): SSLSession = fakeSession(relayCertificate.certificate)
            override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
            override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
            override fun startHandshake() = Unit
            override fun setUseClientMode(mode: Boolean) = Unit
            override fun getUseClientMode(): Boolean = true
            override fun setNeedClientAuth(need: Boolean) = Unit
            override fun getNeedClientAuth(): Boolean = false
            override fun setWantClientAuth(want: Boolean) = Unit
            override fun getWantClientAuth(): Boolean = false
            override fun setEnableSessionCreation(flag: Boolean) = Unit
            override fun getEnableSessionCreation(): Boolean = true
            override fun getApplicationProtocol(): String = "http/1.1"
            override fun close() { closedLatch.countDown() }
        }
        val previousVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        HttpsURLConnection.setDefaultHostnameVerifier { host, _ -> host == "relay.example" }
        try {
            val socket = SecureTunnelSocketFactory(
                relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                expectedUpstreamHost = "ws024.juntadeandalucia.es",
                approvedUpstreamAddresses = setOf(approved),
                cancellation = ProfileHttpCancellation(),
                outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                    override fun createRawSocket(): Socket = object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
                    }
                    override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket = blockingTls
                },
                relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
            ).createSocket()
            assertThrows(SocketTimeoutException::class.java) {
                socket.connect(InetSocketAddress(approved, 443), 100)
            }
            assertEquals(0L, closedLatch.count)
        } finally {
            HttpsURLConnection.setDefaultHostnameVerifier(previousVerifier)
        }
    }

    @Test
    fun boundedPublicDnsTimesOutStalledLookupAndRejectsPrivateAddresses() {
        val blocker = CountDownLatch(1)
        try {
            assertThrows(UnknownHostException::class.java) {
                BoundedPublicDns.resolveWithDeadline("stalled.example", timeoutMillis = 50L) {
                    blocker.await(5, TimeUnit.SECONDS)
                    listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
                }
            }
        } finally {
            blocker.countDown()
        }

        val dns = BoundedPublicDns.publicDns("Non-public address", timeoutMillis = 200L) {
            listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1)))
        }
        assertThrows(UnknownHostException::class.java) { dns.lookup("private.example") }
    }

    @Test
    fun afirmaEndpointPolicyRejectsHexIpv4ArpaAndInternalSuffixes() {
        assertFalse(AfirmaEndpointPolicy.accepts(URI("https://0x7f.0.0.1/afirma")))
        assertFalse(AfirmaEndpointPolicy.accepts(URI("https://127.0.0.0x1/afirma")))
        assertFalse(AfirmaEndpointPolicy.accepts(URI("https://service.internal/afirma")))
        assertFalse(AfirmaEndpointPolicy.accepts(URI("https://router.home.arpa/afirma")))
        assertFalse(AfirmaEndpointPolicy.accepts(URI("https://1.0.0.127.in-addr.arpa/afirma")))
        assertTrue(AfirmaEndpointPolicy.accepts(URI("https://afirma.juntadeandalucia.es/afirma")))
    }

    @Test
    fun tunnelDeadlineExpiryDoesNotCloseConnectedSocketAndRejectsExpiredClock() {
        val relayCertificate = HeldCertificate.Builder()
            .commonName("relay.example")
            .addSubjectAlternativeName("relay.example")
            .build()
        val pin = "sha256/" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(relayCertificate.certificate.publicKey.encoded),
        )
        val approved = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))
        val previousVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        HttpsURLConnection.setDefaultHostnameVerifier { host, _ -> host == "relay.example" }
        try {
            val rawClosed = AtomicBoolean(false)
            val tlsClosed = AtomicBoolean(false)
            val connectedSocket = SecureTunnelSocketFactory(
                relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                expectedUpstreamHost = "ws024.juntadeandalucia.es",
                approvedUpstreamAddresses = setOf(approved),
                cancellation = ProfileHttpCancellation(),
                outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                    override fun createRawSocket(): Socket = object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
                        override fun close() { rawClosed.set(true) }
                    }
                    override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
                        fakeEstablishedTls(relayCertificate.certificate, onClose = { tlsClosed.set(true) })
                },
                relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
            ).createSocket() as TunnelBackedSocket
            connectedSocket.connect(InetSocketAddress(approved, 443), 5_000)
            // Late timer firing after atomic publish of connected=true must be a no-op.
            connectedSocket.onConnectDeadlineExpired()
            assertTrue(connectedSocket.isConnected)
            assertFalse(connectedSocket.isClosed)
            assertFalse(rawClosed.get())
            assertFalse(tlsClosed.get())
            connectedSocket.close()

            val fakeNow = AtomicLong(1_000_000L)
            val clockCalls = AtomicInteger(0)
            val expiredClockSocket = SecureTunnelSocketFactory(
                relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                expectedUpstreamHost = "ws024.juntadeandalucia.es",
                approvedUpstreamAddresses = setOf(approved),
                cancellation = ProfileHttpCancellation(),
                outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                    override fun createRawSocket(): Socket = object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
                    }
                    override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
                        fakeEstablishedTls(
                            certificate = relayCertificate.certificate,
                            onReadStart = { fakeNow.addAndGet(TimeUnit.SECONDS.toNanos(10)) },
                        )
                },
                relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
                nanoClock = {
                    clockCalls.incrementAndGet()
                    fakeNow.get()
                },
            ).createSocket()
            assertThrows(SocketTimeoutException::class.java) {
                expiredClockSocket.connect(InetSocketAddress(approved, 443), 1_000)
            }
            assertTrue(expiredClockSocket.isClosed)
            assertFalse(expiredClockSocket.isConnected)
        } finally {
            HttpsURLConnection.setDefaultHostnameVerifier(previousVerifier)
        }
    }

    @Test
    fun tunnelDeadlineClosesRawPromptlyWithoutBlockingOtherDeadlines() {
        val relayCertificate = HeldCertificate.Builder()
            .commonName("relay.example")
            .addSubjectAlternativeName("relay.example")
            .build()
        val pin = "sha256/" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(relayCertificate.certificate.publicKey.encoded),
        )
        val approved = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))
        val rawClosedFirst = CountDownLatch(1)
        val unblockSlowTlsClose = CountDownLatch(1)
        val secondRawClosed = CountDownLatch(1)
        val previousVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        HttpsURLConnection.setDefaultHostnameVerifier { host, _ -> host == "relay.example" }
        try {
            val firstSocket = SecureTunnelSocketFactory(
                relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                expectedUpstreamHost = "ws024.juntadeandalucia.es",
                approvedUpstreamAddresses = setOf(approved),
                cancellation = ProfileHttpCancellation(),
                outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                    override fun createRawSocket(): Socket = object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
                        override fun close() { rawClosedFirst.countDown() }
                    }
                    override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
                        fakeBlockingTls(
                            certificate = relayCertificate.certificate,
                            readLatch = rawClosedFirst,
                            onClose = { unblockSlowTlsClose.await(5, TimeUnit.SECONDS) },
                        )
                },
                relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
            ).createSocket()

            val secondSocket = SecureTunnelSocketFactory(
                relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                expectedUpstreamHost = "ws024.juntadeandalucia.es",
                approvedUpstreamAddresses = setOf(approved),
                cancellation = ProfileHttpCancellation(),
                outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                    override fun createRawSocket(): Socket = object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
                        override fun close() { secondRawClosed.countDown() }
                    }
                    override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
                        fakeBlockingTls(relayCertificate.certificate, readLatch = secondRawClosed)
                },
                relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
            ).createSocket()

            val t1 = Thread {
                runCatching { firstSocket.connect(InetSocketAddress(approved, 443), 60) }
            }
            val t2 = Thread {
                runCatching { secondSocket.connect(InetSocketAddress(approved, 443), 120) }
            }
            t1.start()
            t2.start()
            assertTrue(rawClosedFirst.await(2, TimeUnit.SECONDS))
            assertTrue(secondRawClosed.await(2, TimeUnit.SECONDS))
            unblockSlowTlsClose.countDown()
            t1.join(2_000)
            t2.join(2_000)
        } finally {
            unblockSlowTlsClose.countDown()
            HttpsURLConnection.setDefaultHostnameVerifier(previousVerifier)
        }
    }

    @Test
    fun tunnelFallsBackToSecondVettedRelayAddressOnConnectErrorAndAttemptTimeout() {
        val relayCertificate = HeldCertificate.Builder()
            .commonName("relay.example")
            .addSubjectAlternativeName("relay.example")
            .build()
        val pin = "sha256/" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(relayCertificate.certificate.publicKey.encoded),
        )
        val approved = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 40))
        val firstRelayIp = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
        val secondRelayIp = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 35))
        val attemptedIps = mutableListOf<ByteArray>()
        val attemptedTimeouts = mutableListOf<Int>()
        val previousVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        HttpsURLConnection.setDefaultHostnameVerifier { host, _ -> host == "relay.example" }
        try {
            for (firstError in listOf<IOException>(
                ConnectException("first relay IP unreachable"),
                SocketTimeoutException("first relay IP timed out"),
            )) {
                attemptedIps.clear()
                attemptedTimeouts.clear()
                val socket = SecureTunnelSocketFactory(
                    relay = SecureTunnelRelay("relay.example", 443, setOf(pin)),
                    credentialProvider = TunnelCredentialProvider { QATunnelCredential("tok".toCharArray()) },
                    expectedUpstreamHost = "ws024.juntadeandalucia.es",
                    approvedUpstreamAddresses = setOf(approved),
                    cancellation = ProfileHttpCancellation(),
                    outerSocketFactory = object : SecureTunnelOuterSocketFactory {
                        override fun createRawSocket(): Socket = object : Socket() {
                            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                                val addr = (endpoint as InetSocketAddress).address
                                attemptedIps += addr.address
                                attemptedTimeouts += timeout
                                if (attemptedIps.size == 1) throw firstError
                            }
                        }
                        override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
                            fakeEstablishedTls(relayCertificate.certificate)
                    },
                    relayDns = Dns { listOf(firstRelayIp, secondRelayIp) },
                ).createSocket()
                socket.connect(InetSocketAddress(approved, 443), 4_000)
                assertTrue(socket.isConnected)
                assertEquals(2, attemptedIps.size)
                assertTrue(attemptedIps[0].contentEquals(firstRelayIp.address))
                assertTrue(attemptedIps[1].contentEquals(secondRelayIp.address))
                assertTrue(attemptedTimeouts[0] in 1..2_000)
                assertTrue(attemptedTimeouts[1] in 1..4_000)
                socket.close()
            }
        } finally {
            HttpsURLConnection.setDefaultHostnameVerifier(previousVerifier)
        }
    }

    @Test
    fun boundedHttpLaneEnforcesRealDispatcherSaturationAndQueuedRevocation() {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val releaseServer = CountDownLatch(1)
            val serverThread = Thread {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    Thread {
                        client.use { conn ->
                            runCatching {
                                val out = conn.getOutputStream()
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Length: 16\r\n\r\nhello").toByteArray(),
                                )
                                out.flush()
                                releaseServer.await(5, TimeUnit.SECONDS)
                            }
                        }
                    }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }
            serverThread.start()
            try {
                val lane = BoundedHttpLane(maxRunning = 1, maxPerHost = 1, maxAdmitted = 2)
                val client = OkHttpClient.Builder()
                    .dispatcher(lane.dispatcher)
                    .retryOnConnectionFailure(false)
                    .build()
                val url = "http://127.0.0.1:${server.localPort}/slow"

                // 1. Call 1 holds the sole running slot deterministically with a long non-expiring deadline.
                val bodyStarted = CountDownLatch(1)
                val call1Done = CountDownLatch(1)
                val call1 = client.newCall(Request.Builder().url(url).build())
                val handle1 = lane.enqueueWithDeadline(
                    call1,
                    30_000L,
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) { call1Done.countDown() }
                        override fun onResponse(call: Call, response: Response) {
                            bodyStarted.countDown()
                            response.use { runCatching { it.body.bytes() } }
                            call1Done.countDown()
                        }
                    },
                )
                assertTrue(bodyStarted.await(3, TimeUnit.SECONDS))

                // 2. Call 2 queues behind Call 1; Call 3 exceeds maxAdmitted=2 and fails immediately.
                val call2Revoked = CountDownLatch(1)
                val call2FailureCount = AtomicInteger(0)
                val call2 = client.newCall(Request.Builder().url(url).build())
                val handle2 = lane.enqueueWithDeadline(
                    call2,
                    30_000L,
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            call2FailureCount.incrementAndGet()
                            call2Revoked.countDown()
                        }
                        override fun onResponse(call: Call, response: Response) = response.close()
                    },
                )
                val call3Error = AtomicReference<IOException>()
                val call3 = client.newCall(Request.Builder().url(url).build())
                lane.enqueueWithDeadline(
                    call3,
                    30_000L,
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) { call3Error.set(e) }
                        override fun onResponse(call: Call, response: Response) = response.close()
                    },
                )
                assertTrue(call3Error.get() is IOException)
                assertEquals(0, lane.availablePermitsForTest())

                // 3. External revocation (cancelCall) while queued delivers failure exactly once.
                handle2.cancelCall()
                assertTrue(call2Revoked.await(3, TimeUnit.SECONDS))
                assertEquals(1, call2FailureCount.get())

                // 4. Cancel Call 1 and verify real OkHttp retirement restores both admission permits.
                handle1.cancelCall()
                assertTrue(call1Done.await(3, TimeUnit.SECONDS))
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (lane.availablePermitsForTest() < 2 && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
                assertEquals(2, lane.availablePermitsForTest())
            } finally {
                releaseServer.countDown()
            }
        }
    }

    @Test
    fun boundedHttpLaneEnforcesRealBodyReadDeadline() {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val releaseServer = CountDownLatch(1)
            val serverThread = Thread {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    Thread {
                        client.use { conn ->
                            runCatching {
                                val out = conn.getOutputStream()
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Length: 16\r\n\r\nhello").toByteArray(),
                                )
                                out.flush()
                                releaseServer.await(5, TimeUnit.SECONDS)
                            }
                        }
                    }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }
            serverThread.start()
            try {
                // 1. Deterministic body-read deadline using controllable trigger once onResponse enters body read.
                val scheduledTask = AtomicReference<Runnable?>()
                val scheduledCancelled = AtomicBoolean(false)
                val lane = BoundedHttpLane(
                    maxRunning = 1,
                    maxPerHost = 1,
                    maxAdmitted = 1,
                    deadlineScheduler = { _, task ->
                        scheduledTask.set(task)
                        val cancel: () -> Unit = { scheduledCancelled.set(true) }
                        cancel
                    },
                )
                val client = OkHttpClient.Builder()
                    .dispatcher(lane.dispatcher)
                    .retryOnConnectionFailure(false)
                    .build()
                val url = "http://127.0.0.1:${server.localPort}/slow-body"
                val bodyStarted = CountDownLatch(1)
                val bodyAborted = CountDownLatch(1)
                val call = client.newCall(Request.Builder().url(url).build())
                lane.enqueueWithDeadline(
                    call,
                    5_000L,
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) { bodyAborted.countDown() }
                        override fun onResponse(call: Call, response: Response) {
                            bodyStarted.countDown()
                            response.use {
                                runCatching { it.body.bytes() }.onFailure { bodyAborted.countDown() }
                            }
                        }
                    },
                )
                assertTrue(bodyStarted.await(3, TimeUnit.SECONDS))
                assertFalse(scheduledCancelled.get())
                checkNotNull(scheduledTask.get()).run()
                assertTrue(bodyAborted.await(3, TimeUnit.SECONDS))
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (lane.availablePermitsForTest() < 1 && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
                assertTrue(scheduledCancelled.get())
                assertEquals(1, lane.availablePermitsForTest())
            } finally {
                releaseServer.countDown()
            }
        }

        // 2. Real scheduled deadline firing without any header-arrival race against a silent peer.
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { silentServer ->
            val releaseSilent = CountDownLatch(1)
            Thread {
                runCatching { silentServer.accept() }.getOrNull()?.use {
                    releaseSilent.await(5, TimeUnit.SECONDS)
                }
            }.apply { isDaemon = true }.start()
            try {
                val realLane = BoundedHttpLane(maxRunning = 1, maxPerHost = 1, maxAdmitted = 1)
                val realClient = OkHttpClient.Builder()
                    .dispatcher(realLane.dispatcher)
                    .retryOnConnectionFailure(false)
                    .build()
                val timedOut = CountDownLatch(1)
                val errorRef = AtomicReference<IOException?>()
                val call = realClient.newCall(
                    Request.Builder().url("http://127.0.0.1:${silentServer.localPort}/silent").build(),
                )
                realLane.enqueueWithDeadline(
                    call,
                    60L,
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            errorRef.set(e)
                            timedOut.countDown()
                        }
                        override fun onResponse(call: Call, response: Response) = response.close()
                    },
                )
                assertTrue(timedOut.await(3, TimeUnit.SECONDS))
                assertTrue(errorRef.get() is SocketTimeoutException)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (realLane.availablePermitsForTest() < 1 && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
                assertEquals(1, realLane.availablePermitsForTest())
            } finally {
                releaseSilent.countDown()
            }
        }

        // 3. Synchronous cancel-induced onFailure must not mask SocketTimeoutException from deadline.
        val fakeDeadlineTask = AtomicReference<Runnable?>()
        val fakeLane = BoundedHttpLane(
            maxRunning = 1,
            maxPerHost = 1,
            maxAdmitted = 1,
            deadlineScheduler = { _, task ->
                fakeDeadlineTask.set(task)
                val cancel: () -> Unit = {}
                cancel
            },
        )
        val fakeEnqueued = AtomicBoolean(false)
        val fakeFailures = AtomicInteger(0)
        val fakeError = AtomicReference<IOException?>()
        val fakeCall = fakeRecordingCall(
            Request.Builder().url("https://example.invalid/sync-cancel").build(),
            fakeEnqueued,
        )
        fakeLane.enqueueWithDeadline(
            fakeCall,
            5_000L,
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    fakeFailures.incrementAndGet()
                    fakeError.set(e)
                }
                override fun onResponse(call: Call, response: Response) = response.close()
            },
        )
        assertTrue(fakeEnqueued.get())
        checkNotNull(fakeDeadlineTask.get()).run()
        assertTrue(fakeCall.isCanceled())
        assertEquals(1, fakeFailures.get())
        assertTrue(fakeError.get() is SocketTimeoutException)
        assertEquals(1, fakeLane.availablePermitsForTest())
    }

    @Test
    fun boundedHttpLanePreparePreventsStartOnPreCancellationAndConcurrentCancel() {
        val lane = BoundedHttpLane(maxRunning = 1, maxPerHost = 1, maxAdmitted = 1)
        val req = Request.Builder().url("https://example.invalid/test").build()

        // 1. Pre-start abandon prevents enqueue, permit acquisition, and callback delivery.
        val preAbandonEnqueued = AtomicBoolean(false)
        val preAbandonCallbacks = AtomicInteger(0)
        val preAbandonCall = fakeRecordingCall(req, preAbandonEnqueued)
        val preAbandon = lane.prepare(
            call = preAbandonCall,
            deadlineMillis = 5_000L,
            callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) { preAbandonCallbacks.incrementAndGet() }
                override fun onResponse(call: Call, response: Response) { preAbandonCallbacks.incrementAndGet() }
            },
        )
        preAbandon.abandon()
        preAbandon.start()
        assertFalse(preAbandonEnqueued.get())
        assertTrue(preAbandonCall.isCanceled())
        assertEquals(0, preAbandonCallbacks.get())
        assertEquals(1, lane.availablePermitsForTest())

        // 2. Pre-start cancelCall delivers failure once and prevents enqueue.
        val preCancelEnqueued = AtomicBoolean(false)
        val preCancelCallbacks = AtomicInteger(0)
        val preCancelCall = fakeRecordingCall(req, preCancelEnqueued)
        val preCancel = lane.prepare(
            call = preCancelCall,
            deadlineMillis = 5_000L,
            callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) { preCancelCallbacks.incrementAndGet() }
                override fun onResponse(call: Call, response: Response) { preCancelCallbacks.incrementAndGet() }
            },
        )
        preCancel.cancelCall()
        preCancel.start()
        assertFalse(preCancelEnqueued.get())
        assertTrue(preCancelCall.isCanceled())
        assertEquals(1, preCancelCallbacks.get())
        assertEquals(1, lane.availablePermitsForTest())

        // 3. Concurrent cancelCall racing against start delivers failure exactly once and never leaks permits.
        repeat(8) {
            val enqueued = AtomicBoolean(false)
            val failures = AtomicInteger(0)
            val fakeCall = fakeRecordingCall(req, enqueued)
            val prepared = lane.prepare(
                call = fakeCall,
                deadlineMillis = 5_000L,
                callback = object : Callback {
                    override fun onFailure(call: Call, e: IOException) { failures.incrementAndGet() }
                    override fun onResponse(call: Call, response: Response) = response.close()
                },
            )
            val ready = CountDownLatch(2)
            val go = CountDownLatch(1)
            val t1 = Thread {
                ready.countDown()
                go.await(3, TimeUnit.SECONDS)
                prepared.start()
            }
            val t2 = Thread {
                ready.countDown()
                go.await(3, TimeUnit.SECONDS)
                prepared.cancelCall()
            }
            t1.start()
            t2.start()
            assertTrue(ready.await(3, TimeUnit.SECONDS))
            go.countDown()
            t1.join(3_000L)
            t2.join(3_000L)
            assertTrue(fakeCall.isCanceled())
            assertEquals(1, failures.get())
            assertEquals(1, lane.availablePermitsForTest())
        }
    }

    private fun fakeRecordingCall(req: Request, enqueued: AtomicBoolean): Call = object : Call {
        private val canceled = AtomicBoolean(false)
        private val executed = AtomicBoolean(false)
        private val cbRef = AtomicReference<Callback?>()
        override fun request(): Request = req
        override fun execute(): Response = throw UnsupportedOperationException()
        override fun enqueue(responseCallback: Callback) {
            enqueued.set(true)
            executed.set(true)
            if (canceled.get()) {
                responseCallback.onFailure(this, IOException("Canceled"))
            } else {
                cbRef.set(responseCallback)
                if (canceled.get() && cbRef.compareAndSet(responseCallback, null)) {
                    responseCallback.onFailure(this, IOException("Canceled"))
                }
            }
        }
        override fun cancel() {
            canceled.set(true)
            cbRef.getAndSet(null)?.onFailure(this, IOException("Canceled"))
        }
        override fun isExecuted(): Boolean = executed.get()
        override fun isCanceled(): Boolean = canceled.get()
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = fakeRecordingCall(req, AtomicBoolean(false))
        override fun addEventListener(eventListener: EventListener) = Unit
        override fun <T : Any> tag(type: KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
    }

    private fun fakeEstablishedTls(
        certificate: X509Certificate,
        onClose: () -> Unit = {},
        onReadStart: () -> Unit = {},
    ): SSLSocket = object : SSLSocket() {
        private var enabled = arrayOf("TLSv1.3", "TLSv1.2")
        private val input = object : ByteArrayInputStream(
            "HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray(),
        ) {
            private var triggered = false
            override fun read(): Int {
                if (!triggered) { triggered = true; onReadStart() }
                return super.read()
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!triggered) { triggered = true; onReadStart() }
                return super.read(b, off, len)
            }
        }
        private val output = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = input
        override fun getOutputStream(): ByteArrayOutputStream = output
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun getEnabledCipherSuites(): Array<String> = emptyArray()
        override fun setEnabledCipherSuites(suites: Array<String>) = Unit
        override fun getSupportedProtocols(): Array<String> = arrayOf("TLSv1.3", "TLSv1.2")
        override fun getEnabledProtocols(): Array<String> = enabled.copyOf()
        override fun setEnabledProtocols(protocols: Array<String>) { enabled = protocols }
        override fun getSession(): SSLSession = fakeSession(certificate)
        override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
        override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
        override fun startHandshake() = Unit
        override fun setUseClientMode(mode: Boolean) = Unit
        override fun getUseClientMode(): Boolean = true
        override fun setNeedClientAuth(need: Boolean) = Unit
        override fun getNeedClientAuth(): Boolean = false
        override fun setWantClientAuth(want: Boolean) = Unit
        override fun getWantClientAuth(): Boolean = false
        override fun setEnableSessionCreation(flag: Boolean) = Unit
        override fun getEnableSessionCreation(): Boolean = true
        override fun getApplicationProtocol(): String = "http/1.1"
        override fun close() { onClose() }
    }

    private fun fakeBlockingTls(
        certificate: X509Certificate,
        readLatch: CountDownLatch,
        onClose: () -> Unit = {},
    ): SSLSocket = object : SSLSocket() {
        private var enabled = arrayOf("TLSv1.3", "TLSv1.2")
        private val input = object : InputStream() {
            override fun read(): Int {
                readLatch.await(5, TimeUnit.SECONDS)
                throw SocketException("closed by deadline")
            }
        }
        override fun getInputStream(): InputStream = input
        override fun getOutputStream(): ByteArrayOutputStream = ByteArrayOutputStream()
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun getEnabledCipherSuites(): Array<String> = emptyArray()
        override fun setEnabledCipherSuites(suites: Array<String>) = Unit
        override fun getSupportedProtocols(): Array<String> = arrayOf("TLSv1.3", "TLSv1.2")
        override fun getEnabledProtocols(): Array<String> = enabled.copyOf()
        override fun setEnabledProtocols(protocols: Array<String>) { enabled = protocols }
        override fun getSession(): SSLSession = fakeSession(certificate)
        override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
        override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener) = Unit
        override fun startHandshake() = Unit
        override fun setUseClientMode(mode: Boolean) = Unit
        override fun getUseClientMode(): Boolean = true
        override fun setNeedClientAuth(need: Boolean) = Unit
        override fun getNeedClientAuth(): Boolean = false
        override fun setWantClientAuth(want: Boolean) = Unit
        override fun getWantClientAuth(): Boolean = false
        override fun setEnableSessionCreation(flag: Boolean) = Unit
        override fun getEnableSessionCreation(): Boolean = true
        override fun getApplicationProtocol(): String = "http/1.1"
        override fun close() { onClose() }
    }

    private fun fakeSession(certificate: X509Certificate): SSLSession = java.lang.reflect.Proxy.newProxyInstance(
        SSLSession::class.java.classLoader,
        arrayOf(SSLSession::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getPeerCertificates" -> arrayOf(certificate)
            "toString" -> "FakeSslSession"
            "hashCode" -> System.identityHashCode(method)
            "equals" -> false
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        }
    } as SSLSession
}
