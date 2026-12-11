package dev.junta.firmamobile.network

import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Wave30NetworkResilienceTest {
    @Test
    fun orderIpv4FirstPlacesIpv4BeforeIpv6PreservingRelativeOrder() {
        val v6a = InetAddress.getByName("2606:4700:4700::1111")
        val v4a = InetAddress.getByName("193.242.192.10")
        val v6b = InetAddress.getByName("2606:4700:4700::1001")
        val v4b = InetAddress.getByName("193.242.192.11")

        val ordered = BoundedPublicDns.orderIpv4First(listOf(v6a, v4a, v6b, v4b))
        assertEquals(listOf(v4a, v4b, v6a, v6b), ordered)
        assertTrue(ordered.first() is Inet4Address)
    }

    @Test
    fun publicDnsOrdersIpv4FirstAndStillBlocksPrivateAddresses() {
        val v6 = InetAddress.getByName("2606:4700:4700::1111")
        val v4 = InetAddress.getByName("193.242.192.10")
        val dns = BoundedPublicDns.publicDns(
            failureMessage = "blocked",
            resolver = { listOf(v6, v4) },
        )
        assertEquals(listOf(v4, v6), dns.lookup("sede.example.es"))

        val privateIp = InetAddress.getByName("10.0.0.1")
        val ssrfDns = BoundedPublicDns.publicDns(
            failureMessage = "blocked",
            resolver = { listOf(v4, privateIp) },
        )
        try {
            ssrfDns.lookup("internal.example.es")
            fail("Expected UnknownHostException for private IP")
        } catch (expected: UnknownHostException) {
            assertEquals("blocked", expected.message)
        }
    }

    @Test
    fun networkChangeMonitorEvictsPoolOnAvailabilityLossAndVpnToggle() {
        val evictions = AtomicInteger(0)
        val monitor = NetworkChangeMonitor(context = null, evictPool = { evictions.incrementAndGet() })

        monitor.recordNetworkChange(hasInternet = true, isVpn = false, forceEvict = true)
        assertEquals(1, evictions.get())
        assertEquals(1L, monitor.snapshot.value.networkGeneration)
        assertTrue(monitor.snapshot.value.hasInternet)
        assertFalse(monitor.snapshot.value.isVpnActive)

        // Same VPN state without forceEvict should not churn the pool.
        monitor.recordNetworkChange(hasInternet = true, isVpn = false, forceEvict = false)
        assertEquals(1, evictions.get())
        assertEquals(1L, monitor.snapshot.value.networkGeneration)

        // Turning VPN on must evict stale sockets and increment networkGeneration.
        monitor.recordNetworkChange(hasInternet = true, isVpn = true, forceEvict = false)
        assertEquals(2, evictions.get())
        assertEquals(2L, monitor.snapshot.value.networkGeneration)
        assertTrue(monitor.snapshot.value.isVpnActive)

        // Network loss must evict and clear connectivity flags.
        monitor.recordNetworkChange(hasInternet = false, isVpn = false, forceEvict = true)
        assertEquals(3, evictions.get())
        assertEquals(3L, monitor.snapshot.value.networkGeneration)
        assertFalse(monitor.snapshot.value.hasInternet)
        assertFalse(monitor.snapshot.value.isVpnActive)
    }
}
