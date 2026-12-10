package dev.junta.firmamobile.network

import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileActivation
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.time.Instant
import java.util.Base64
import java.util.Date
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPoliciesAndSocketFactoryPropertyTest {
    @Test
    fun pinnedIntermediateIsAStableSigningCaForTheWhole2026And2027Window() {
        val bundle = BundledIntermediates.certificates
        val certificate = bundle.single()
        assertTrue(certificate.basicConstraints >= 0)
        assertTrue(certificate.keyUsage[5])
        val first = Instant.parse("2026-01-01T00:00:00Z").epochSecond
        val last = Instant.parse("2027-12-31T23:59:59Z").epochSecond
        val random = Random(SEED)
        val dates = listOf(first, last) + List(32) { random.nextLong(first, last) }
        dates.forEach { certificate.checkValidity(Date.from(Instant.ofEpochSecond(it))) }
        // A consumer cannot swap the process-wide pinned completion material.
        assertThrows(UnsupportedOperationException::class.java) {
            (bundle as MutableList)[0] = certificate
        }
        assertEquals(certificate, BundledIntermediates.certificates.single())
    }

    @Test
    fun generatedDnsAnswersPreserveNat64ReachabilityOnlyForOrdinaryPublicTargets() {
        val random = Random(SEED)
        val prefixes = listOf(
            "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8",
            "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16", "198.18.0.0/15",
            "192.0.2.0/24", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4",
        ).associateWith { false } + mapOf("217.12.21.0/24" to true)
        prefixes.forEach { (prefix, allowed) ->
            repeat(16) {
                val ipv4 = varied(prefix, random)
                assertEquals(prefix, allowed, PublicIpAddressPolicy.isPublicRoutable(InetAddress.getByAddress(ipv4)))
                val nat64 = InetAddress.getByName("64:ff9b::").address
                val mapped = ByteArray(16).apply { fill(-1, 10, 12) }
                ipv4.copyInto(nat64, 12)
                ipv4.copyInto(mapped, 12)
                assertEquals(prefix, allowed, PublicIpAddressPolicy.isPublicRoutable(ipv6(nat64)))
                assertFalse(prefix, PublicIpAddressPolicy.isPublicRoutable(ipv6(mapped)))
            }
        }
    }

    @Test
    fun generatedIpv6ScopesAndSpecialRangesAreIndependentOfTheLocalNetwork() {
        val random = Random(SEED)
        val prefixes = listOf("fc00::/7", "fe80::/10", "ff00::/8", "2001:db8::/32", "3fff::/20")
            .associateWith { false } + mapOf("2a00:1450::/32" to true)
        prefixes.forEach { (prefix, allowed) ->
            repeat(32) {
                val address = varied(prefix, random)
                assertEquals(prefix, allowed, PublicIpAddressPolicy.isPublicRoutable(ipv6(address)))
                assertFalse(prefix, PublicIpAddressPolicy.isPublicRoutable(ipv6(address, random.nextInt(1, 16))))
            }
        }
    }

    @Test
    fun onlyACompleteHttpsPortAndUnambiguousHostCanRepresentAnOrigin() {
        val random = Random(SEED)
        val domain = "sede.españa.es"
        val ascii = "sede.xn--espaa-rta.es"
        assertEquals(ascii, JuntaOriginPolicy.hostFromHttpsAuthority(domain))
        assertEquals(ascii, JuntaOriginPolicy.hostFromHttpsAuthority("sede.espa%C3%B1a.es:443"))
        assertNull(JuntaOriginPolicy.hostFromHttpsAuthority("sede.espa%G1a.es"))
        repeat(24) {
            val suffix = "0".repeat(random.nextInt(0, 4)) + HTTPS
            assertEquals(ascii, JuntaOriginPolicy.hostFromHttpsAuthority("${domain.uppercase()}:$suffix"))
            val otherPort = random.nextInt(1, HTTPS)
            assertNull(JuntaOriginPolicy.hostFromHttpsAuthority("$domain:$otherPort"))
        }
        listOf("sede.es:", "sede.es:puerto", "sede.es:443:", "user@sede.es", "se\u00adde.es").forEach {
            assertNull(it, JuntaOriginPolicy.hostFromHttpsAuthority(it))
        }
    }

    @Test
    fun verifiedRegistryNeverInheritsOrSharesMutableHostsFromBroaderScope() {
        val catalog = BuiltInSiteProfiles.catalog
        val only = catalog.profiles.first().copy(activation = ProfileActivation.QA_ONLY)
        val fixture = catalog.copy(profiles = listOf(only))
        val broadRegistry = SiteProfileRegistry(fixture, BuildTrustPolicy.QA)
        val strictRegistry = SiteProfileRegistry(fixture, BuildTrustPolicy.RELEASE)
        val broad = JuntaOriginPolicy.hostsFor(broadRegistry)
        val strict = JuntaOriginPolicy.hostsFor(strictRegistry)
        assertTrue(broad.isNotEmpty())
        assertTrue(strict.isEmpty())
        assertThrows(UnsupportedOperationException::class.java) {
            (broad as MutableSet).remove("not-a-registered-site.invalid")
        }
        assertEquals(broad, JuntaOriginPolicy.hostsFor(broadRegistry))
        assertEquals(strict, JuntaOriginPolicy.hostsFor(strictRegistry))
    }

    @Test
    fun aScopedEndpointCannotReuseAnUnscopedApprovalOrOpenATransport() {
        val random = Random(SEED)
        repeat(24) {
            val raw = varied("2a00:1450::/32", random)
            val approved = ipv6(raw)
            val factory = OfflineOuter()
            val scoped = ipv6(raw, random.nextInt(1, 32))
            assertThrows(IllegalArgumentException::class.java) { tunnel(scoped, factory) }
            tunnel(approved, factory).use { socket ->
                val ep = InetSocketAddress(scoped, HTTPS)
                assertThrows(SocketException::class.java) { socket.connect(ep, 1) }
                assertEquals(0, factory.created)
            }
        }
    }

    @Test
    fun aFailureAfterWrappingStillClosesTheRawSocketAndTlsLayer() {
        val factory = OfflineOuter()
        val approved = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val socket = tunnel(approved, factory)
        assertThrows(IOException::class.java) { socket.connect(InetSocketAddress(approved, HTTPS), 5_000) }
        assertEquals(1, factory.created)
        assertNotNull(factory.tls)
        assertTrue(factory.raw.isClosed)
        assertTrue(factory.tls!!.isClosed)
        assertTrue(socket.isClosed)
        socket.close()
    }

    @Test
    fun unclassifiedOrPostWritePhasesNeverAdvertiseFallbackEvenWithInconsistentFlags() {
        val preWrite = setOf(
            ProfileHttpFailurePhase.DNS_BEFORE_CONNECT,
            ProfileHttpFailurePhase.TCP_BEFORE_HTTP_BYTES,
            ProfileHttpFailurePhase.TLS_BEFORE_HTTP_BYTES,
        )
        for (phase in ProfileHttpFailurePhase.entries) {
            for (started in listOf(false, true)) {
                val detail = ProfileHttpFailureDetail(ProfileHttpFailure.NETWORK_ERROR, phase, started)
                assertEquals(phase.name, !started && phase in preWrite, detail.safeForRouteFallback)
            }
        }
    }

    private fun varied(prefix: String, random: Random): ByteArray {
        val value = InetAddress.getByName(prefix.substringBefore('/')).address
        for (bit in prefix.substringAfter('/').toInt() until value.size * Byte.SIZE_BITS) {
            if (random.nextBoolean()) {
                value[bit / Byte.SIZE_BITS] =
                    (value[bit / Byte.SIZE_BITS].toInt() xor (0x80 ushr (bit % Byte.SIZE_BITS))).toByte()
            }
        }
        return value
    }

    private fun ipv6(bytes: ByteArray, scope: Int = 0): Inet6Address = Inet6Address.getByAddress(null, bytes, scope)

    private fun tunnel(approved: InetAddress, outer: OfflineOuter): Socket {
        val pin = "sha256/" + Base64.getEncoder().encodeToString(ByteArray(32))
        return SecureTunnelSocketFactory(
            SecureTunnelRelay("127.0.0.1", HTTPS, setOf(pin)),
            TunnelCredentialProvider { error("Offline tests must not request credentials") },
            SecureTunnelProtocol.FIXED_AUTHORITY.substringBefore(':'),
            setOf(approved),
            ProfileHttpCancellation(),
            outer,
            relayDns = Dns { listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
        ).createSocket()
    }

    private class OfflineOuter : SecureTunnelOuterSocketFactory {
        var created = 0
        val raw = object : Socket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
        }
        var tls: SSLSocket? = null

        override fun createRawSocket(): Socket {
            created++
            return raw
        }

        // Intentionally NOT layered over raw: a TLS provider may fail to close its delegate.
        // This unconnected socket cannot reach the network. The code must own both layers.
        override fun createTlsSocket(rawSocket: Socket, relay: SecureTunnelRelay): SSLSocket =
            ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket() as SSLSocket).also { tls = it }
    }

    private companion object {
        const val SEED = 0x6E7426
        const val HTTPS = 443
    }
}
