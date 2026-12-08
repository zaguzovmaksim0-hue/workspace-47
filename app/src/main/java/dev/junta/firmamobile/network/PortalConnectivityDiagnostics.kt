package dev.junta.firmamobile.network

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.Semaphore
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Only an ordinary DNS hostname and its explicit HTTPS port leave URL parsing. */
internal class ConnectivityDiagnosticTarget private constructor(val host: String, val port: Int) {
    companion object {
        private const val HTTPS_PORT = 443
        private const val MAX_PORT = 65535
        private const val MAX_HOST_LENGTH = 253
        private val numericSuffix = Regex("(?:[0-9]+|0x[0-9a-f]+)")

        fun parse(rawUrl: String): ConnectivityDiagnosticTarget? = parseUri(rawUrl)?.let(::validate)

        private fun parseUri(rawUrl: String): URI? = try {
            URI(rawUrl)
        } catch (_: URISyntaxException) {
            null
        }

        private fun validate(uri: URI): ConnectivityDiagnosticTarget? {
            val host = uri.host?.lowercase() ?: return null
            val port = if (uri.port == -1) HTTPS_PORT else uri.port
            val valid = uri.scheme.equals("https", ignoreCase = true) &&
                uri.rawUserInfo == null && !uri.isOpaque &&
                uri.rawAuthority.equals(uri.host + if (uri.port == -1) "" else ":${uri.port}", ignoreCase = true) &&
                port in 1..MAX_PORT && host.length <= MAX_HOST_LENGTH && '.' in host &&
                host.substringAfterLast('.') !in setOf("", "localhost", "local", "internal", "arpa") &&
                !numericSuffix.matches(host.substringAfterLast('.'))
            return if (valid) ConnectivityDiagnosticTarget(host, port) else null
        }
    }
}

internal sealed interface ConnectivityDiagnosticResult {
    data object InvalidTarget : ConnectivityDiagnosticResult
    data class DnsFailed(val elapsedMs: Long) : ConnectivityDiagnosticResult
    data class TcpTimedOut(val elapsedMs: Long) : ConnectivityDiagnosticResult
    data class TcpRefusedOrUnreachable(val elapsedMs: Long) : ConnectivityDiagnosticResult
    data class TlsFailed(val elapsedMs: Long) : ConnectivityDiagnosticResult
    data class Reachable(val dnsMs: Long, val tcpMs: Long, val tlsMs: Long) : ConnectivityDiagnosticResult
    data object Cancelled : ConnectivityDiagnosticResult
}

internal enum class ConnectivityPhase { DNS, TCP, TLS }

internal data class ConnectivityPhaseReport(
    val phase: ConnectivityPhase,
    val passed: Boolean,
    val elapsedMs: Long,
)

internal fun interface DnsLookup {
    suspend fun resolve(host: String): List<InetAddress>
}

internal fun interface SocketConnector {
    suspend fun connect(socket: Socket, address: InetAddress, port: Int, timeoutMs: Int)
}

internal fun interface TlsHandshakeProbe {
    suspend fun handshake(socket: Socket, target: ConnectivityDiagnosticTarget, timeoutMs: Int)
}

internal class PortalConnectivityDiagnostics(
    private val dns: DnsLookup,
    private val tcp: SocketConnector,
    private val tls: TlsHandshakeProbe,
    private val clockMs: () -> Long = { System.nanoTime() / NANOS_PER_MS },
) {
    suspend fun probe(
        target: ConnectivityDiagnosticTarget?,
        onPhase: (ConnectivityPhaseReport) -> Unit = {},
    ): ConnectivityDiagnosticResult = if (target == null) ConnectivityDiagnosticResult.InvalidTarget
        else probeTarget(target, onPhase)

    private suspend fun probeTarget(
        target: ConnectivityDiagnosticTarget,
        onPhase: (ConnectivityPhaseReport) -> Unit,
    ): ConnectivityDiagnosticResult {
        val resolved = phase(DNS_TIMEOUT_MS) {
            dns.resolve(target.host).firstOrNull(PublicIpAddressPolicy::isPublicRoutable)
        }
        onPhase(resolved.report(ConnectivityPhase.DNS))
        val address = resolved.value ?: return ConnectivityDiagnosticResult.DnsFailed(resolved.elapsedMs)
        val socket = Socket(Proxy.NO_PROXY)
        return try {
            probeConnected(socket, target, address, resolved.elapsedMs, onPhase)
        } finally {
            closeQuietly(socket)
        }
    }

    private suspend fun probeConnected(
        socket: Socket,
        target: ConnectivityDiagnosticTarget,
        address: InetAddress,
        dnsMs: Long,
        onPhase: (ConnectivityPhaseReport) -> Unit,
    ): ConnectivityDiagnosticResult {
        val connected = phase(TCP_TIMEOUT_MS) {
            tcp.connect(socket, address, target.port, TCP_TIMEOUT_MS)
        }
        onPhase(connected.report(ConnectivityPhase.TCP))
        if (connected.value == null) {
            return if (connected.timedOut) ConnectivityDiagnosticResult.TcpTimedOut(connected.elapsedMs)
            else ConnectivityDiagnosticResult.TcpRefusedOrUnreachable(connected.elapsedMs)
        }
        val secured = phase(TLS_TIMEOUT_MS) { tls.handshake(socket, target, TLS_TIMEOUT_MS) }
        onPhase(secured.report(ConnectivityPhase.TLS))
        return if (secured.value == null) ConnectivityDiagnosticResult.TlsFailed(secured.elapsedMs)
        else ConnectivityDiagnosticResult.Reachable(dnsMs, connected.elapsedMs, secured.elapsedMs)
    }

    private suspend fun <T : Any> phase(timeoutMs: Int, action: suspend () -> T?): Step<T> {
        val start = clockMs()
        val outcome = try {
            withTimeoutOrNull(timeoutMs.toLong()) { Step(action(), 0) }
        } catch (_: SocketTimeoutException) {
            null
        } catch (_: IOException) {
            Step<T>(null, 0)
        } catch (_: SecurityException) {
            Step<T>(null, 0)
        }
        // A null wrapper is a timeout, not an empty DNS answer. Parent cancellation propagates.
        return Step(outcome?.value, (clockMs() - start).coerceAtLeast(0), outcome == null)
    }

    private data class Step<T>(val value: T?, val elapsedMs: Long, val timedOut: Boolean = false) {
        fun report(phase: ConnectivityPhase) = ConnectivityPhaseReport(phase, value != null, elapsedMs)
    }

    companion object {
        const val DNS_TIMEOUT_MS = 4000
        const val TCP_TIMEOUT_MS = 5000
        const val TLS_TIMEOUT_MS = 5000
        private const val NANOS_PER_MS = 1_000_000
    }
}

/** Direct, read-only probe. No WebView cookies, HTTP requests, credentials or trust overrides. */
internal object DefaultPortalConnectivityProbe {
    // Platform DNS may ignore interruption. Bound abandoned native resolver calls globally.
    private val dnsSlots = Semaphore(2)

    val engine = PortalConnectivityDiagnostics(
        dns = DnsLookup { host ->
            blockingProbe {
                if (!dnsSlots.tryAcquire()) throw IOException("Resolver busy")
                try {
                    InetAddress.getAllByName(host).toList()
                } finally {
                    dnsSlots.release()
                }
            }
        },
        tcp = SocketConnector { socket, address, port, timeoutMs ->
            blockingProbe(socket) { socket.connect(InetSocketAddress(address, port), timeoutMs) }
        },
        tls = TlsHandshakeProbe { socket, target, timeoutMs ->
            blockingProbe(socket) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                (factory.createSocket(socket, target.host, target.port, true) as SSLSocket).use { secure ->
                    secure.soTimeout = timeoutMs
                    secure.sslParameters = secure.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    secure.startHandshake()
                }
            }
        },
    )
}

/** A timeout/cancellation releases the awaiting coroutine even if native DNS is still blocked. */
private suspend fun <T> blockingProbe(socket: Socket? = null, work: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { socket?.let(::closeQuietly) }
        Dispatchers.IO.dispatch(continuation.context, Runnable {
            if (continuation.isActive) continuation.resumeWith(runCatching(work))
        })
    }

private fun closeQuietly(socket: Socket) {
    runCatching { socket.close() }
}
