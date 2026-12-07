package dev.junta.firmamobile.profile

import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only synthetic local values: no network requests, credentials or Android framework needed. */
class ProfileRoutingInvariantPropertyTest {
    private val source = "https://portal.example/entry"
    private val policy = ClientAuthPolicy(
        transitionMode = ClientAuthTransitionMode.DIRECT_FROM_SOURCE,
        requestOrigins = setOf(ExactOrigin.parse("https://portal.example")),
        sourceUrls = setOf(URI(source)),
        requestPath = "/entry",
        fixedQueryParameters = emptyMap(),
        requiredEphemeralQueryParameters = emptySet(),
        allowEmptyIssuerList = false,
        grantTtlSeconds = 15,
    )

    @Test
    fun explicitDefaultPortDoesNotChangeAnExactStaticSourceOrItsEscapedQuery() {
        val fixed = policy.copy(sourceUrls = setOf(URI("$source?return=%2Freceipt")))
        assertTrue(fixed.matchesSourceUrl(URI("https://PORTAL.EXAMPLE:443/entry?return=%2freceipt")))
        assertFalse(fixed.matchesSourceUrl(URI("$source?return=/receipt")))
        assertFalse(fixed.matchesSourceUrl(URI("$source?return=%2FReceipt")))
    }

    @Test
    fun seededEquivalentAuthoritiesAgreeAcrossStaticDynamicAndRequestPaths() {
        val rng = Random(ROUTING_SEED)
        val dynamic = policy.copy(sourceFixedQueryParameters = mapOf("kind" to "citizen"))
        repeat(SAMPLES) {
            val host = "portal.example".map { if (rng.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            val port = if (rng.nextBoolean()) ":443" else ""
            val target = "https://$host$port/entry"
            assertTrue(target, policy.matchesSourceUrl(URI(target)))
            assertTrue(target, policy.matchesRequestUrl(URI(target)))
            assertTrue(target, dynamic.matchesSourceUrl(URI("$target?kind=citizen")))
        }
    }

    @Test
    fun onlyExactHttpsRoutesParticipateEvenWhenCalledDirectly() {
        listOf(
            "http://portal.example/entry",
            "https://name@portal.example/entry",
            "https://portal.example@other.example/entry",
            "https://other-portal.example/entry",
            "https://portal.example./entry",
            "https://portal.example:/entry",
        ).forEach { raw ->
            assertFalse(raw, policy.matchesSourceUrl(URI(raw)))
            assertFalse(raw, policy.matchesRequestUrl(URI(raw)))
        }
        // Never collapse or decode unreviewed path components into a privileged route.
        listOf("/old/../entry", "/./entry", "/%2e/entry", "/Entry").forEach { path ->
            val route = URI("https://portal.example$path")
            assertFalse(path, policy.matchesSourceUrl(route))
            assertFalse(path, policy.matchesRequestUrl(route))
        }
        assertNull(strictClientAuthHttpsUri("https://portal.example:/entry"))
        assertNotNull(strictClientAuthHttpsUri("https://portal.example:443/entry"))
    }

    @Test
    fun builtInRegistriesAgreeOnIdentityAndNeverPromoteAnEmptyPort() {
        val catalog = BuiltInSiteProfiles.catalog
        val registry = BuiltInSiteProfiles.qaRegistry
        catalog.profiles.forEach { assertEquals(it, registry.profileMetadata(it.profileId)) }
        val profile = catalog.profiles.first { registry.profile(it.profileId) != null && it.startUrl.port == -1 }
        val start = profile.startUrl
        assertNotNull(registry.resolveForProfile(profile.profileId, start))
        val bad = URI(start.toASCIIString().replaceFirst("://${start.host}/", "://${start.host}:/"))
        assertNull(registry.resolveForProfile(profile.profileId, bad))
        val duplicate = catalog.copy(profiles = listOf(profile, profile))
        assertThrows(IllegalArgumentException::class.java) { SiteProfileRegistry(duplicate, BuildTrustPolicy.QA) }
        assertThrows(IllegalArgumentException::class.java) { ShimFeatureResolver(duplicate) }
    }

    @Test
    fun validJsonEscapesAreAsciiHexOnly() {
        val catalog = """{"\u0073chemaVersion":1,"catalogVersion":1,"profiles":[]}"""
        assertEquals(1, SiteProfileCatalogParser.parse(catalog).schemaVersion)
        val rng = Random(ROUTING_SEED)
        repeat(SAMPLES) {
            val ascii = "0073"
            val at = rng.nextInt(ascii.length)
            val digit = ascii[at].digitToInt()
            val block = if (rng.nextBoolean()) '０' else '٠'
            val invalid = ascii.replaceRange(at, at + 1, (block + digit).toString())
            assertThrows(IllegalArgumentException::class.java) {
                SiteProfileCatalogParser.parse(catalog.replace("0073", invalid))
            }
        }
    }

    private companion object {
        const val ROUTING_SEED = 20261207
        const val SAMPLES = 64
    }
}
