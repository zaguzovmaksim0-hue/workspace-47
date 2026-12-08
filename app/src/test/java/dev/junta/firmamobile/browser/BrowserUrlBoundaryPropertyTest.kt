package dev.junta.firmamobile.browser

import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.TrustMode
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserUrlBoundaryPropertyTest {
    private val registry = BuiltInSiteProfiles.qaRegistry
    private val known = ProfileId("junta-andalucia")

    @Test
    fun malformedAuthoritiesStayBlockedRegardlessOfProfile() {
        val random = Random(0x47_C0DE)
        val invalid = listOf(
            "https://user@public.example/", "https://public.example@other.example/",
            "https://public.example:/", "https://public.example:0443/", "https://public.example:0/",
            "https://public.example:65536/", "https://public.example%2fother.example/",
            "https://public.example%5cother.example/", "https://-bad.example/",
            "https://public.example/\\x", "https://public.example/\t", "http://public.example/",
        )
        repeat(24) {
            for (raw in invalid.shuffled(random)) {
                val selected = listOf(null, known).random(random)
                val active = listOf(null, known).random(random)
                val result = BrowserUrlPolicy(registry, selected).resolve(raw, active)
                assertEquals(raw, TrustMode.BLOCKED, result.trustMode)
                assertNull(result.site)
                assertNull(result.uri)
            }
        }
    }

    @Test
    fun validUnicodeHostNormalizesToCanonicalAsciiBrowseOnly() {
        val raw = "https://públic.example/form"
        for (selected in listOf(null, known)) {
            val result = BrowserUrlPolicy(registry, selected).resolve(raw, known)
            assertEquals(TrustMode.BROWSE_ONLY, result.trustMode)
            assertNull(result.site)
            assertEquals("https://xn--pblic-kva.example/form", result.uri?.toASCIIString())
        }
    }

    @Test
    fun publicNavigationPreservesRawComponentsWithoutGrantingTrust() {
        val random = Random(0x47_C0DF)
        val public = BrowserUrlPolicy(registry, null)
        val selected = BrowserUrlPolicy(registry, known)
        repeat(96) {
            val scheme = listOf("https", "HTTPS", "HtTpS").random(random)
            val host = listOf("public.example", "xn--bcher-kva.example", "PUBLIC.example").random(random)
            val port = listOf("", ":443", ":8443", ":65535").random(random)
            val path = listOf("/a/../b", "/a%2fb", "/a%5Cb", "/form?step=1&step=2", "/%2e%2e/form").random(random)
            val raw = "$scheme://$host$port$path"
            for (policy in listOf(public, selected)) {
                val result = policy.resolve(raw, known)
                assertEquals(raw, TrustMode.BROWSE_ONLY, result.trustMode)
                assertEquals(raw, result.uri?.toASCIIString())
                assertNull(result.site)
            }
        }
    }

    @Test
    fun nonDefaultPortsNeverInheritSigningTrustEvenOnRegisteredHost() {
        val random = Random(0x47_C0E0)
        val policy = BrowserUrlPolicy(registry, known)
        val start = registry.profile(known)!!.startUrl
        repeat(48) {
            val port = random.nextInt(1, 65536).let { if (it == 443) 444 else it }
            val raw = "https://" + start.host + ":$port" + start.rawPath
            val result = policy.resolve(raw, known)
            assertEquals(TrustMode.BROWSE_ONLY, result.trustMode)
            assertEquals(port, result.uri?.port)
            assertNull(result.site)
        }
    }
}
