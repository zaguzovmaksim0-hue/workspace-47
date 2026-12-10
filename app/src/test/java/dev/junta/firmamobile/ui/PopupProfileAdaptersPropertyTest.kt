package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.Capability
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileCatalog
import dev.junta.firmamobile.profile.SiteProfileRegistry
import dev.junta.firmamobile.profile.TrustMode
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupProfileAdaptersPropertyTest {
    @Test
    fun popupAdapterBindingsAreDeterministicDisjointAndProperlyNamed() {
        val first = popupAdapterBindings()
        val second = popupAdapterBindings()
        assertEquals(first, second)
        assertTrue(first.isNotEmpty())

        val registry = BuiltInSiteProfiles.runtimeRegistry
        val seenProfiles = mutableSetOf<ProfileId>()
        val seenOrigins = mutableSetOf<String>()
        first.forEachIndexed { index, (profileId, binding) ->
            assertTrue("duplicate profile $profileId", seenProfiles.add(profileId))
            val profile = registry.profile(profileId)
            assertNotNull("binding profile must be active: $profileId", profile)
            assertTrue(profileRequiresWebMessageBridge(profile))
            assertEquals("JuntaFirmaMobilePopup$index", binding.bridgeName)
            assertTrue(binding.origins.isNotEmpty())
            val allowedOrigins = JuntaOriginPolicy.webMessageOriginRules(profileId)
            assertTrue(allowedOrigins.containsAll(binding.origins))
            for (origin in binding.origins) {
                assertTrue("origin must be unique across bindings: $origin", seenOrigins.add(origin))
            }
        }
    }

    @Test
    fun verifiedPopupProfileRejectsMalformedNonHttpsAndUnreviewedUrls() {
        val random = Random(13033)
        val fixedInvalid = listOf(
            "",
            "   ",
            "http://sede.administracion.gob.es/",
            "javascript:alert(1)",
            "file:///etc/hosts",
            "https://localhost/tramite",
            "https://portal.local/tramite",
            "https://sede.administracion.gob.es:8443/tramite",
            "https://user:pass@sede.administracion.gob.es/",
            "https://example.invalid/path with space",
        )
        for (raw in fixedInvalid) {
            assertNull("expected null for '$raw'", verifiedPopupProfile(raw))
        }

        val labels = "abcdefghijklmnopqrstuvwxyz0123456789"
        repeat(100) {
            val host = buildString {
                repeat(random.nextInt(4, 12)) { append(labels[random.nextInt(labels.length)]) }
                append(".example.invalid")
            }
            val url = "https://$host/p/${random.nextInt(10_000)}"
            assertNull(verifiedPopupProfile(url))
        }
    }

    @Test
    fun verifiedPopupProfileIsOrderIndependentAndSoundAcrossBuiltInUrls() {
        val random = Random(13033)
        val registry = BuiltInSiteProfiles.runtimeRegistry
        val allIds = BuiltInSiteProfiles.catalog.profiles.map { it.profileId }
        val activeProfiles = allIds.mapNotNull { registry.profile(it) }
        val candidateUrls = activeProfiles.flatMap { profile ->
            val tlsSources = profile.clientAuthPolicy?.sourceUrls?.map { it.toASCIIString() }.orEmpty()
            val initiators = profile.initiatorOrigins.map { "${it.serialized}/" }
            listOf(profile.startUrl.toASCIIString()) + tlsSources + initiators
        }.distinct().shuffled(random).take(80)

        for (rawUrl in candidateUrls) {
            val baseline = verifiedPopupProfile(rawUrl, registry, allIds)
            val shuffledIds = allIds.shuffled(random)
            assertEquals(baseline, verifiedPopupProfile(rawUrl, registry, shuffledIds))
            assertEquals(baseline, verifiedPopupProfile(rawUrl, registry, shuffledIds + shuffledIds))

            if (baseline != null) {
                val uri = PublicBrowserAddress.parse(rawUrl)
                assertNotNull(uri)
                val resolvedDirect = registry.resolve(uri!!)
                val directOk = resolvedDirect?.profile?.profileId == baseline && (
                    resolvedDirect.trustMode == TrustMode.TRUSTED_SIGNING ||
                        resolvedDirect.trustMode == TrustMode.TRUSTED_CLIENT_AUTH ||
                        (resolvedDirect.trustMode == TrustMode.TRUSTED_BROWSE &&
                            resolvedDirect.origin in resolvedDirect.profile.initiatorOrigins &&
                            profileRequiresWebMessageBridge(resolvedDirect.profile))
                    )
                val tlsOk = registry.isClientAuthBrowseUrl(baseline, uri)
                assertTrue("resolved $baseline must have direct or tls justification for $rawUrl", directOk || tlsOk)
            }
        }
    }

    @Test
    fun isolatedRegistryResolvesDirectSigningAndNormalizesHostCaseAndPort() {
        val random = Random(13033)
        val signingProfile = BuiltInSiteProfiles.catalog.profiles.first { profile ->
            Capability.SIGN in profile.capabilities &&
                profile.compatibilityStatus != CompatibilityStatus.BROWSE_ONLY &&
                profile.initiatorOrigins.isNotEmpty() &&
                BuiltInSiteProfiles.qaRegistry.profile(profile.profileId) != null
        }
        val isolated = SiteProfileRegistry(
            SiteProfileCatalog(schemaVersion = 1, catalogVersion = 1, profiles = listOf(signingProfile)),
            BuildTrustPolicy.QA,
        )
        val origin = signingProfile.initiatorOrigins.first()
        val baseUri = URI(origin.serialized)
        val canonicalUrl = "${origin.serialized}/popup-check"
        assertEquals(
            signingProfile.profileId,
            verifiedPopupProfile(canonicalUrl, isolated, listOf(signingProfile.profileId)),
        )

        repeat(40) { index ->
            val mixedHost = buildString(baseUri.host.length) {
                for (ch in baseUri.host) {
                    append(if (ch.isLetter() && random.nextBoolean()) ch.uppercaseChar() else ch)
                }
            }
            val portPart = if (random.nextBoolean()) ":443" else ""
            val url = "https://$mixedHost$portPart/popup-$index"
            assertEquals(
                signingProfile.profileId,
                verifiedPopupProfile(url, isolated, listOf(signingProfile.profileId)),
            )
            val badPortUrl = "https://$mixedHost:8443/popup-$index"
            assertNull(verifiedPopupProfile(badPortUrl, isolated, listOf(signingProfile.profileId)))
        }
    }

    @Test
    fun ambiguousTlsSourceAcrossTwoProfilesRemainsUnbound() {
        val tlsProfile = BuiltInSiteProfiles.catalog.profiles.first { profile ->
            val policy = profile.clientAuthPolicy
            val sourceOrigin = policy?.sourceUrls?.firstOrNull()?.host?.let {
                ExactOrigin.parse("https://$it")
            }
            policy != null &&
                sourceOrigin != null &&
                sourceOrigin !in policy.requestOrigins &&
                policy.sourceFixedQueryParameters.isEmpty() &&
                policy.sourceRequiredEphemeralQueryParameters.isEmpty() &&
                policy.sourceBase64UrlConstraints.isEmpty() &&
                !profileRequiresWebMessageBridge(profile) &&
                BuiltInSiteProfiles.qaRegistry.profile(profile.profileId) != null
        }
        val sourceUri = tlsProfile.clientAuthPolicy!!.sourceUrls.first()
        val sourceOrigin = ExactOrigin.parse("https://${sourceUri.host}")
        val sourceUrl = sourceUri.toASCIIString()
        val tlsOnlyProfile = tlsProfile.copy(
            initiatorOrigins = emptySet(),
            redirectOrigins = setOf(sourceOrigin),
            trustedBrowseOrigins = emptySet(),
        )
        val clone = tlsOnlyProfile.copy(profileId = ProfileId("synthetic-tls-clone"))

        val singleRegistry = SiteProfileRegistry(
            SiteProfileCatalog(schemaVersion = 1, catalogVersion = 1, profiles = listOf(tlsOnlyProfile)),
            BuildTrustPolicy.QA,
        )
        assertNull(verifiedPopupProfile(sourceUrl, singleRegistry, emptyList()))
        assertEquals(
            tlsOnlyProfile.profileId,
            verifiedPopupProfile(sourceUrl, singleRegistry, listOf(tlsOnlyProfile.profileId)),
        )

        val conflictRegistry = SiteProfileRegistry(
            SiteProfileCatalog(schemaVersion = 1, catalogVersion = 1, profiles = listOf(tlsOnlyProfile, clone)),
            BuildTrustPolicy.QA,
        )
        assertNull(
            verifiedPopupProfile(
                sourceUrl,
                conflictRegistry,
                listOf(tlsOnlyProfile.profileId, clone.profileId),
            ),
        )
    }
}
