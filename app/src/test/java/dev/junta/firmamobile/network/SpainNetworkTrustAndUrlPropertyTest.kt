package dev.junta.firmamobile.network

import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpainNetworkTrustAndUrlPropertyTest {
    @Test
    fun onlyRegisteredInternationalNamesAndExactPathsAreAdmitted() {
        val random = Random(SEED)
        val suffixes = listOf("gob.es", "es", "cat", "gal", "eus", "org")
        repeat(SAMPLES) { index ->
            val rawHost = "sede$index.muña.${suffixes.random(random)}"
            val asciiHost = IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES)
            val path = "/oficina${random.nextInt(SAMPLES)}/firma"
            val canonical = URI("https://$asciiHost$path")
            val policy = SafeNetworkUrlPolicy(setOf(canonical))
            val admitted = policy.validateEndpoint("https://$rawHost$path") as NetworkUrlValidation.Allowed
            assertEquals(canonical, admitted.url.uri)
            assertTrue(policy.validateRequest(canonical) is NetworkUrlValidation.Allowed)
            assertTrue(policy.validateEndpoint("https://otro.$asciiHost$path") is NetworkUrlValidation.Blocked)
            assertTrue(policy.validateEndpoint("https://$rawHost$path/") is NetworkUrlValidation.Blocked)
        }
    }

    @Test
    fun ambiguousNumericLocalOrNoncanonicalEndpointsCannotBeConfigured() {
        listOf(
            "https://0x7f.0x0.0x0.0x1/firma", "https://sede.localhost/firma",
            "https://xn--a.es/firma", "https://sede.es/a/%0A", "https://sede.es/a/%2e%2e/firma",
            "https://sede.es/a%2Fb/firma", "https://sede.es/" + "a".repeat(2040),
        ).forEach { raw ->
            assertThrows(raw, IllegalArgumentException::class.java) {
                SafeNetworkUrlPolicy(setOf(URI(raw)))
            }
        }
        val simple = SafeNetworkUrlPolicy(setOf(URI("https://ss.es/firma")))
        assertTrue(simple.validateEndpoint("https://ß.es/firma") is NetworkUrlValidation.Blocked)
        assertTrue(simple.validateEndpoint("http://ss.es/firma") is NetworkUrlValidation.Blocked)
    }

    @Test
    fun generatedLocalAddressesRemainNonpublicInEveryRepresentation() {
        val random = Random(SEED)
        repeat(SAMPLES) {
            val carrier = byteArrayOf(100, random.nextInt(64, 128).toByte(), random.nextInt().toByte(), it.toByte())
            val mapped = ByteArray(16).apply {
                this[10] = (-1).toByte()
                this[11] = (-1).toByte()
                carrier.copyInto(this, 12)
            }
            val unique = random.nextBytes(16).apply { this[0] = (0xfc or random.nextInt(2)).toByte() }
            val linkLocal = random.nextBytes(16).apply {
                this[0] = 0xfe.toByte()
                this[1] = (0x80 or random.nextInt(64)).toByte()
            }
            assertFalse(PublicIpAddressPolicy.isPublicRoutable(InetAddress.getByAddress(carrier)))
            listOf(mapped, unique, linkLocal).forEach { address ->
                assertFalse(PublicIpAddressPolicy.isPublicRoutable(Inet6Address.getByAddress(null, address, 0)))
            }
        }
    }

    @Test
    fun registeredCookieCannotWidenHostOrSetAnUnrelatedPath() {
        val target = URI("https://sede.portal.es/solicitud/firma")
        val expected = "ses=abc; HttpOnly; Secure; Path=/solicitud; SameSite=Lax"
        assertEquals(expected, ProfileResponseCookies.forEndpoint(target, "$expected; Domain=.SEDE.PORTAL.ES"))
        assertNull(ProfileResponseCookies.forEndpoint(target, "$expected; Domain=.portal.es"))
        assertNull(ProfileResponseCookies.forEndpoint(target, "ses=abc; Path=/sol"))
        assertNull(ProfileResponseCookies.forEndpoint(target, "ses=abc; Path=/consulta"))
        assertNull(ProfileResponseCookies.forEndpoint(target, "ses=abc; Path=/; Path=/"))
        assertNull(ProfileResponseCookies.forEndpoint(target, "__Host-ses=abc; Secure; Path=/; Domain=sede.portal.es"))
        val hostOnly = "__Host-ses=; Path=/; Secure"
        assertEquals(hostOnly, ProfileResponseCookies.forEndpoint(target, hostOnly))
    }

    @Test
    fun browserCookieHeadersRemainBoundedSingleHttpFieldsInBothDirections() {
        val endpoint = URI("https://sede.portal.es/firma")
        val requestLimit = 32_768
        val responseLimit = 8_192
        val random = Random(SEED)
        val breaks = (0..31).map(Int::toChar) + listOf('\u007f', '\u0085', '\u2028', '\u2029')
        repeat(SAMPLES) {
            val text = "ses=abc${breaks.random(random)}otra"
            assertFalse(ProfileResponseCookies.isRequestHeader(text))
            assertNull(ProfileResponseCookies.forEndpoint(endpoint, text))
        }
        val longest = "ses=" + "a".repeat(responseLimit - "ses=".length)
        assertEquals(longest, ProfileResponseCookies.forEndpoint(endpoint, longest))
        assertNull(ProfileResponseCookies.forEndpoint(endpoint, longest + "a"))
        assertTrue(ProfileResponseCookies.isRequestHeader("a".repeat(requestLimit)))
        assertFalse(ProfileResponseCookies.isRequestHeader("a".repeat(requestLimit + 1)))
    }

    @Test
    fun generatedCrossHostCookiesNeverProduceAWriteHeader() {
        val random = Random(SEED)
        repeat(SAMPLES) { index ->
            val parent = "portal${random.nextInt(SAMPLES)}.es"
            val host = "sede$index.$parent"
            val target = URI("https://$host/registro/firma")
            val cookie = "ses=v$index; Path=/registro; Secure"
            assertEquals(cookie, ProfileResponseCookies.forEndpoint(target, cookie))
            val attribute = listOf("dOmAIn", "Domain", "domain").random(random)
            assertNull(ProfileResponseCookies.forEndpoint(target, "$cookie; $attribute=$parent"))
            assertNull(ProfileResponseCookies.forEndpoint(target, "$cookie; $attribute=otro.$parent"))
            assertNull(ProfileResponseCookies.forEndpoint(target, "$cookie; $attribute=$host; Domain=$host"))
        }
    }

    @Test
    fun fnmtBundleHasPinnedValidityBoundariesAndIsOnlyAnIntermediate() {
        val cert = BundledIntermediates.certificates.single()
        assertEquals(Instant.parse("2013-06-24T10:52:59Z"), cert.notBefore.toInstant())
        assertEquals(Instant.parse("2028-06-24T10:52:59Z"), cert.notAfter.toInstant())
        assertTrue(cert.basicConstraints >= 0)
        assertFalse(cert.subjectX500Principal == cert.issuerX500Principal)
    }


    @Test
    fun crossSignedIssuerCyclesAreFiniteAndCandidatesCannotChangeDuringAHandshake() {
        val certs = listOf(CA_A, CA_B).map { encoded ->
            val bytes = Base64.getDecoder().decode(encoded)
            CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream()) as X509Certificate
        }
        val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        val random = Random(SEED)
        repeat(SAMPLES) {
            val (leaf, issuer) = certs.shuffled(random)
            val supplied = List(random.nextInt(1, 8)) { issuer }.toMutableList().apply { add(leaf) }
            val search = CertificateChainCompletion(supplied, clock)
            supplied.clear()
            var validations = 0
            assertNull(search.find(arrayOf(leaf)) { candidate ->
                assertEquals(listOf(leaf, issuer), candidate.toList())
                validations++
                throw CertificateException("synthetic: no trust anchor")
            })
            assertEquals(1, validations)
        }
    }

    private companion object {
        // Two public synthetic EC intermediates issued by each other. No private keys or network are used.
        const val CA_A =
            "MIIBfjCCASSgAwIBAgIBATAKBggqhkjOPQQDAjAWMRQwEgYDVQQDDAtTeW50aGV0aWMgQjAeFw0y" +
            "NjEyMDcyMTI0MTNaFw0zNjEyMDQyMTI0MTNaMBYxFDASBgNVBAMMC1N5bnRoZXRpYyBBMFkwEwYH" +
            "KoZIzj0CAQYIKoZIzj0DAQcDQgAETw+FwdThYJ7MMVAujuSdqmfO28LHAP5nF1vmdpFpIzK1/sSY" +
            "q23cAT4oUMqq7Yp5m42T1D81WfV9H3zgQhtLeaNjMGEwDwYDVR0TAQH/BAUwAwEB/zAOBgNVHQ8B" +
            "Af8EBAMCAgQwHQYDVR0OBBYEFGjUK324iygip4IbnMt38jpoSWOEMB8GA1UdIwQYMBaAFIwGHeoO" +
            "3Tv7gErwfSOwU2DSNtwoMAoGCCqGSM49BAMCA0gAMEUCIQDv+pPynV+5lJgr0jUhBAzEyT0JKtQW" +
            "wSpP7V9BXIw1MQIgCTbQc07RcPEVzyGG0hhtWHVgGXzxxNv6hlENchEqAnE="
        const val CA_B =
            "MIIBfTCCASSgAwIBAgIBAjAKBggqhkjOPQQDAjAWMRQwEgYDVQQDDAtTeW50aGV0aWMgQTAeFw0y" +
            "NjEyMDcyMTI0MTNaFw0zNjEyMDQyMTI0MTNaMBYxFDASBgNVBAMMC1N5bnRoZXRpYyBCMFkwEwYH" +
            "KoZIzj0CAQYIKoZIzj0DAQcDQgAEqR1KiPXOA7fxbLocUwKIY6ylG9e5NPQKGjohy7s+s96Vy9GT" +
            "Y0l4CEtW2WpT8qTZUCfBh1h2fFjMF3stFU4KqaNjMGEwDwYDVR0TAQH/BAUwAwEB/zAOBgNVHQ8B" +
            "Af8EBAMCAgQwHQYDVR0OBBYEFIwGHeoO3Tv7gErwfSOwU2DSNtwoMB8GA1UdIwQYMBaAFGjUK324" +
            "iygip4IbnMt38jpoSWOEMAoGCCqGSM49BAMCA0cAMEQCIEYtjuiMRbL9Had3WySATLGmV/WjE22R" +
            "O9+L0fjOVIvzAiAF06g/5KFoaOmojNrfVzuEGSxA89SNB6NpiZNuuwTgtA=="

        const val SEED = 470_326
        const val SAMPLES = 128
    }
}
