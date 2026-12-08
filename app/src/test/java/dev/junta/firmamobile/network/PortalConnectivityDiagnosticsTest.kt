package dev.junta.firmamobile.network

import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PortalConnectivityDiagnosticsTest {
    private val target = ConnectivityDiagnosticTarget.parse("https://www.example.com/path?ticket=secret")!!
    private val address = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))

    @Test
    fun invalidTargetsNeverReachDns() = runTest {
        val fixture = Fixture { testScheduler.currentTime }
        val invalid = listOf(
            "http://www.example.com", "https://user:ticket@www.example.com", "https://127.0.0.1",
            "https://[::1]", "https://www.example.com:0", "https://www.example.com:65536",
            "https://www.example.com:", "https://foo.local", "https://localhost", "https://",
            "https://www.example.com%2f.evil.org", "https://www.example.com./",
        )
        for (url in invalid) {
            assertNull(ConnectivityDiagnosticTarget.parse(url))
            assertSame(ConnectivityDiagnosticResult.InvalidTarget, fixture.engine.probe(null))
        }
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun dnsFailureAndPrivateResolutionStopBeforeTcp() = runTest {
        val fixture = Fixture { testScheduler.currentTime }
        fixture.dnsWork = { throw UnknownHostException("secret") }
        assertTrue(fixture.engine.probe(target) is ConnectivityDiagnosticResult.DnsFailed)
        assertEquals(listOf(ConnectivityPhase.DNS), fixture.calls)
        fixture.calls.clear()
        fixture.dnsWork = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        assertTrue(fixture.engine.probe(target) is ConnectivityDiagnosticResult.DnsFailed)
        assertEquals(listOf(ConnectivityPhase.DNS), fixture.calls)
    }

    @Test
    fun tcpTimeoutAndRefusalAreDistinctAndNeverStartTls() = runTest {
        val fixture = Fixture { testScheduler.currentTime }
        fixture.tcpWork = { throw SocketTimeoutException() }
        assertTrue(fixture.engine.probe(target) is ConnectivityDiagnosticResult.TcpTimedOut)
        assertEquals(listOf(ConnectivityPhase.DNS, ConnectivityPhase.TCP), fixture.calls)
        assertTrue(fixture.socket!!.isClosed)
        fixture.calls.clear()
        fixture.tcpWork = { throw ConnectException() }
        assertTrue(fixture.engine.probe(target) is ConnectivityDiagnosticResult.TcpRefusedOrUnreachable)
        assertEquals(listOf(ConnectivityPhase.DNS, ConnectivityPhase.TCP), fixture.calls)
        assertTrue(fixture.socket!!.isClosed)
    }

    @Test
    fun tlsFailureAndReachableHaveOrderedReportsAndCloseSocket() = runTest {
        val fixture = Fixture { testScheduler.currentTime }
        fixture.tlsWork = { throw SSLHandshakeException("certificate") }
        val reports = mutableListOf<ConnectivityPhaseReport>()
        assertTrue(fixture.engine.probe(target, reports::add) is ConnectivityDiagnosticResult.TlsFailed)
        assertEquals(listOf(true, true, false), reports.map { it.passed })
        assertTrue(fixture.socket!!.isClosed)
        reports.clear()
        fixture.dnsWork = { delay(11); listOf(address) }
        fixture.tcpWork = { delay(22) }
        fixture.tlsWork = { delay(33) }
        assertEquals(ConnectivityDiagnosticResult.Reachable(11, 22, 33), fixture.engine.probe(target, reports::add))
        assertEquals(ConnectivityPhase.entries, reports.map { it.phase })
        assertTrue(reports.all { it.passed })
        assertTrue(fixture.socket!!.isClosed)
    }

    @Test
    fun eachPhaseHasItsOwnTimeoutAndParentCancellationPropagates() = runTest {
        for (phase in ConnectivityPhase.entries) {
            val fixture = Fixture { testScheduler.currentTime }
            fixture.block(phase)
            val start = testScheduler.currentTime
            val result = fixture.engine.probe(target)
            val limit = when (phase) {
                ConnectivityPhase.DNS -> PortalConnectivityDiagnostics.DNS_TIMEOUT_MS
                ConnectivityPhase.TCP -> PortalConnectivityDiagnostics.TCP_TIMEOUT_MS
                ConnectivityPhase.TLS -> PortalConnectivityDiagnostics.TLS_TIMEOUT_MS
            }
            assertEquals(limit.toLong(), testScheduler.currentTime - start)
            assertEquals(ConnectivityPhase.entries.take(phase.ordinal + 1), fixture.calls)
            when (phase) {
                ConnectivityPhase.DNS -> assertTrue(result is ConnectivityDiagnosticResult.DnsFailed)
                ConnectivityPhase.TCP -> assertTrue(result is ConnectivityDiagnosticResult.TcpTimedOut)
                ConnectivityPhase.TLS -> assertTrue(result is ConnectivityDiagnosticResult.TlsFailed)
            }
            assertFalse(fixture.socket?.isClosed == false)
            fixture.calls.clear()
            val job = launch { fixture.engine.probe(target); fail("Cancellation was swallowed") }
            runCurrent()
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertFalse(fixture.socket?.isClosed == false)
        }
        val fixture = Fixture { testScheduler.currentTime }
        fixture.block(ConnectivityPhase.DNS)
        try {
            withTimeout(50) { fixture.engine.probe(target) }
            fail("Parent deadline was swallowed")
        } catch (_: TimeoutCancellationException) {
            assertEquals(listOf(ConnectivityPhase.DNS), fixture.calls)
        }
        fixture.calls.clear()
        fixture.dnsWork = { throw CancellationException("parent") }
        try {
            fixture.engine.probe(target)
            fail("Cancellation was swallowed")
        } catch (_: CancellationException) {
            assertEquals(listOf(ConnectivityPhase.DNS), fixture.calls)
        }
    }

    @Test
    fun seededOrderingDeadlineAndSanitizationInvariants() = runTest {
        val random = Random(20261208)
        repeat(256) {
            val host = "portal-${random.nextInt(10000)}.example.com"
            val ticket = "ticket-${random.nextInt()}"
            val port = random.nextInt(1, 65536)
            val parsed = ConnectivityDiagnosticTarget.parse("HTTPS://${host.uppercase()}:$port/a/$ticket?q=$ticket#fragment")!!
            assertEquals(host, parsed.host)
            assertEquals(port, parsed.port)
            assertFalse(parsed.host.contains(ticket))
            assertNull(ConnectivityDiagnosticTarget.parse("https://$ticket@$host/"))
            val fixture = Fixture { testScheduler.currentTime }
            fixture.expected = parsed
            val failing = random.nextInt(4)
            val limits = listOf(4000L, 5000L, 5000L)
            val delays = limits.map { limit ->
                when (random.nextInt(4)) {
                    0 -> limit + 1
                    1 -> limit - 1
                    else -> random.nextLong(0, 100)
                }
            }
            fixture.dnsWork = { delay(delays[0]); if (failing == 0) throw IOException(); listOf(address) }
            fixture.tcpWork = { delay(delays[1]); if (failing == 1) throw ConnectException() }
            fixture.tlsWork = { delay(delays[2]); if (failing == 2) throw SSLHandshakeException("test") }
            val reports = mutableListOf<ConnectivityPhaseReport>()
            val start = testScheduler.currentTime
            val result = fixture.engine.probe(parsed, reports::add)
            val firstFailure = limits.indices.firstOrNull { i -> i == failing || delays[i] > limits[i] }
            val expected = ConnectivityPhase.entries.take(firstFailure?.plus(1) ?: 3)
            assertEquals(expected, fixture.calls)
            assertEquals(expected, reports.map { it.phase })
            assertTrue(reports.all { it.elapsedMs >= 0 })
            assertEquals(expected.indices.map { minOf(delays[it], limits[it]) }, reports.map { it.elapsedMs })
            assertEquals(expected.indices.map { it != firstFailure }, reports.map { it.passed })
            assertTrue(testScheduler.currentTime - start <= 14000)
            assertEquals(firstFailure == null, result is ConnectivityDiagnosticResult.Reachable)
            assertFalse(fixture.socket?.isClosed == false)
        }
    }

    private inner class Fixture(clock: () -> Long) {
        var expected = target
        val calls = mutableListOf<ConnectivityPhase>()
        var dnsWork: suspend () -> List<InetAddress> = { listOf(address) }
        var tcpWork: suspend () -> Unit = {}
        var tlsWork: suspend () -> Unit = {}
        var socket: Socket? = null
        val engine = PortalConnectivityDiagnostics(
            dns = DnsLookup { host ->
                calls += ConnectivityPhase.DNS
                assertEquals(expected.host, host)
                dnsWork()
            },
            tcp = SocketConnector { connection, ip, port, timeout ->
                calls += ConnectivityPhase.TCP
                assertEquals(address, ip)
                assertEquals(expected.port, port)
                assertEquals(PortalConnectivityDiagnostics.TCP_TIMEOUT_MS, timeout)
                socket = connection
                tcpWork()
            },
            tls = TlsHandshakeProbe { connection, destination, timeout ->
                calls += ConnectivityPhase.TLS
                assertSame(socket, connection)
                assertSame(expected, destination)
                assertEquals(PortalConnectivityDiagnostics.TLS_TIMEOUT_MS, timeout)
                tlsWork()
            },
            clockMs = clock,
        )

        fun block(phase: ConnectivityPhase) {
            when (phase) {
                ConnectivityPhase.DNS -> dnsWork = { awaitCancellation() }
                ConnectivityPhase.TCP -> tcpWork = { awaitCancellation() }
                ConnectivityPhase.TLS -> tlsWork = { awaitCancellation() }
            }
        }
    }
}
