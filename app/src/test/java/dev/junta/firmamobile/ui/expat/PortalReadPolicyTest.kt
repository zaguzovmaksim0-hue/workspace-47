package dev.junta.firmamobile.ui.expat

import dev.junta.firmamobile.profile.CertificateFilterRules
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.ProfileActivation
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.ResolvedSiteProfile
import dev.junta.firmamobile.profile.SiteProfile
import dev.junta.firmamobile.profile.TrustMode
import java.net.URI
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalReadPolicyTest {
    private val origin = ExactOrigin.parse("https://portal.test.invalid")
    private val other = ExactOrigin.parse("https://other.test.invalid")
    private val profile = SiteProfile(
        profileId = ProfileId("fixture"), profileVersion = 1, displayName = "Fixture",
        compatibilityStatus = CompatibilityStatus.VERIFIED_E2E, activation = ProfileActivation.ENABLED,
        startUrl = URI(origin.serialized), initiatorOrigins = setOf(origin),
        redirectOrigins = setOf(other), trustedBrowseOrigins = emptySet(),
        endpoints = emptyMap(), operationPolicies = emptyMap(), capabilities = emptySet(),
        clientAuthPolicy = null, certificateRules = CertificateFilterRules(emptySet(), true),
        evidence = emptyList(),
    )
    private val allowed = ResolvedSiteProfile(profile, origin, TrustMode.TRUSTED_BROWSE)
    private data class Owner(val id: Int)
    private val owner = Owner(1)

    @Test
    fun noOwnerUncommittedOrDisallowedOriginHasNoLease() {
        assertNull(lease(view = null))
        assertNull(lease(epoch = -1))
        assertNull(lease(committed = false))
        assertNull(lease(active = null))
        assertNull(lease(active = ProfileId("another-service")))
        assertNull(lease(resolution = null))
        assertNull(lease(resolution = allowed.copy(origin = other)))
        assertNull(lease(resolution = allowed.copy(profile = profile.copy(activation = ProfileActivation.DISABLED))))
        assertNull(lease(resolution = allowed.copy(profile = profile.copy(
            compatibilityStatus = CompatibilityStatus.UNSUPPORTED,
        ))))
        listOf(TrustMode.EXTERNAL_ONLY, TrustMode.TRUSTED_CLIENT_AUTH, TrustMode.BLOCKED).forEach {
            assertNull(lease(resolution = allowed.copy(trustMode = it)))
        }
    }

    @Test
    fun ownershipUsesIdentityAndIsRecheckedAfterTheRendererReturns() {
        val first = requireNotNull(lease())
        assertTrue(first.matches(lease()))
        assertFalse(first.matches(lease(view = owner.copy())))
        assertFalse(first.matches(lease(epoch = 5)))
        assertFalse(first.matches(lease(committed = false)))
        assertFalse(first.matches(null))
        val different = allowed.copy(origin = other, profile = profile.copy(initiatorOrigins = setOf(origin, other)))
        assertFalse(first.matches(lease(resolution = different)))
        val otherRole = ProfileId("other-role")
        assertFalse(first.matches(lease(active = otherRole, resolution = allowed.copy(
            profile = profile.copy(profileId = otherRole),
        ))))
    }

    @Test
    fun acceptsOnlyACanonicalBoundedListOfKnownUniqueStaticIds() {
        assertEquals(listOf(1, 2, 250), decodePageIds("[1,2,250]", 250))
        assertEquals(emptyList<Int>(), decodePageIds("[]", 250))
        val full = (1..MAX_PAGE_TERMS).toList()
        assertEquals(full, decodePageIds(full.joinToString(",", "[", "]"), 250))
        listOf(
            null, "null", "undefined", "{}", "[\"1\"]", "[[1]]", "[0]", "[1,1]", "[251]", "[1,01]", "[+1]",
            "[-1]", "[1.0]", "[1e0]", "[1,null]", "[1, 2]", "[1]\n", "[1]|label", "Subsanar",
            "[\"demo@example.invalid\"]", "https://portal.test.invalid/", "{\"id\":1}", "a".repeat(100_000),
            (1..MAX_PAGE_TERMS + 1).joinToString(",", "[", "]"),
        ).forEach { assertNull(decodePageIds(it, 250)) }
        val random = Random(8617)
        repeat(2_000) {
            val numbers = (1..250).shuffled(random).take(random.nextInt(1, MAX_PAGE_TERMS + 1))
            val wire = numbers.joinToString(",", "[", "]")
            assertEquals(numbers, decodePageIds(wire, 250))
            val position = random.nextInt(wire.length + 1)
            assertNull(decodePageIds(wire.take(position) + "x" + wire.drop(position), 250))
        }
    }

    @Test
    fun staleCallbackNeverBecomesNativeStateOrStartsASecondRead() = runBlocking {
        val first = requireNotNull(lease())
        var live = lease()
        var calls = 0
        lateinit var reply: (String?) -> Unit
        suspend fun read() = readKnownIds(first, { live }, 250) { _, callback ->
            calls++
            reply = callback
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { read() }
        assertEquals(1, calls)
        live = lease(epoch = 6)
        reply("[1,2]")
        assertNull(pending.await())
        assertNull(read())
        assertEquals(1, calls)
        live = lease()
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { read() }
        cancelled.cancel()
        reply("[1]")
        assertTrue(cancelled.isCancelled)
        val active = async(start = CoroutineStart.UNDISPATCHED) { read() }
        reply("[6,3]")
        reply("[8]")
        assertEquals(listOf(6, 3), active.await())
        assertEquals(3, calls)
    }

    private fun lease(
        view: Owner? = owner,
        epoch: Long = 4,
        active: ProfileId? = profile.profileId,
        resolution: ResolvedSiteProfile? = allowed,
        committed: Boolean = true,
    ) = PortalReadLease.acquire(view, epoch, active, resolution) { _, _ -> committed }
}
