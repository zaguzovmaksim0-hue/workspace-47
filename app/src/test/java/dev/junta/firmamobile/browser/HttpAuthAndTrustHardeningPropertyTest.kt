package dev.junta.firmamobile.browser

import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileRegistry
import dev.junta.firmamobile.profile.TrustMode
import java.util.Random
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpAuthAndTrustHardeningPropertyTest {
    @Test
    fun dismissalCannotUndoExplicitInvalidationEvenWhenEpochDidNotChange() {
        val auth = AuthFixture()
        val token = auth.offer()
        auth.onDismiss = auth.controller::invalidate
        assertFalse(auth.controller.confirm(token, "u", "p"))
        assertEquals(0, auth.proceeds)
        assertEquals(1, auth.cancels)
        assertFalse(auth.controller.hasPending)
    }

    @Test
    fun aDuplicateReplyIsNotAChallengeForAnotherProtectionSpace() {
        val auth = AuthFixture()
        val token = auth.offer()
        assertFalse(auth.controller.offer(auth.owner, 0, "https://sede.example", "sede.example", "Otro", auth.reply))
        assertFalse(auth.controller.confirm(token, "u", "p"))
        assertEquals(1, auth.cancels)
    }

    @Test
    fun seededChallengeScopeAndEpochCannotBeRebound() {
        val random = Random(470042L)
        repeat(192) { n ->
            val host = "sede$n.example"
            val auth = AuthFixture()
            val realm = "Trámites $n"
            val token = auth.offer(host, realm)
            when (random.nextInt(5)) {
                0 -> { auth.epoch++; assertFalse(auth.controller.confirm(token, "u", "p")) }
                1 -> assertFalse(auth.controller.offer(auth.owner, 0, "https://$host:8443", host, realm, auth.reply))
                2 -> assertFalse(auth.controller.offer(
                    auth.owner, 0, "https://otro.example", "otro.example", realm, auth.reply,
                ))
                3 -> assertFalse(auth.controller.offer(auth.owner, 0, "https://$host", host, "$realm B", auth.reply))
                else -> {
                    assertTrue(auth.controller.offer(
                        auth.owner, 0, "https://$host:443/x", host.uppercase(), realm, auth.reply,
                    ))
                    assertTrue(auth.controller.confirm(token, "u", "p"))
                }
            }
            assertFalse(auth.controller.confirm(token, "u", "p"))
            assertEquals(1, auth.proceeds + auth.cancels)
        }
    }

    @Test
    fun realmIsOnePlainDisplayLineButPreservesAccentsAndSpaces() {
        for (marker in listOf('\u061c', '\u200e', '\u200f', '\u2028', '\u2029', '\u2067')) {
            assertNull(HttpAuthScope.from("https://sede.example", "sede.example", "Sede${marker}Área"))
        }
        val scope = checkNotNull(HttpAuthScope.from(
            "https://sede.example:443/a", "sede.example", "Trámites e identificación",
        ))
        assertEquals("Trámites e identificación", scope.realm)
        assertEquals(443, scope.port)
    }

    @Test
    fun aFailedOrSupersededTrustTransitionCannotRestoreOldAuthority() {
        val id = ProfileId("junta-andalucia")
        val registry = SiteProfileRegistry(BuiltInSiteProfiles.catalog, BuildTrustPolicy.QA)
        val start = BuiltInSiteProfiles.catalog.profiles.single { it.profileId == id }.startUrl.toASCIIString()
        var observer: () -> Unit = {}
        val controller = BrowserTrustController(BrowserUrlPolicy(registry, id), SensitiveFlowInvalidator { observer() })
        assertEquals(id, controller.navigate(start).activeProfileId)
        observer = {
            val duringCleanup = controller.current()
            assertEquals(TrustMode.BLOCKED, duringCleanup.resolution.trustMode)
            assertNull(duringCleanup.activeProfileId)
            assertEquals(2L, duringCleanup.epoch)
            error("synthetic invalidator")
        }
        val failed = controller.reload()
        assertNull(failed.activeProfileId)
        assertNull(failed.resolution.uri)
        assertEquals(TrustMode.BLOCKED, failed.resolution.trustMode)
        assertEquals(2L, failed.epoch)
        observer = { observer = {}; controller.navigate("https://otro.example/") }
        val latest = controller.navigate(start)
        assertEquals(4L, latest.epoch)
        assertNull(latest.activeProfileId)
        assertEquals("otro.example", latest.resolution.uri?.host)
    }

    @Test
    fun seededConsentInvalidationsCannotBeLostOrRevived() {
        val random = Random(470043L)
        val owner = Any()
        repeat(96) {
            var foreground = true
            var checkOwner: () -> Unit = {}
            lateinit var lease: ExternalAppConsentLease<Any>
            lease = ExternalAppConsentLease({ _, _ -> checkOwner(); true }, { foreground }, { 1L })
            if (random.nextBoolean()) {
                checkOwner = lease::invalidate
                assertNull(lease.reserve(owner, 0))
            } else {
                val token = checkNotNull(lease.reserve(owner, 0))
                foreground = false
                assertFalse(lease.isValid(token))
                foreground = true
                assertFalse(lease.consume(token))
            }
            assertFalse(lease.hasPending)
        }
    }

    @Test
    fun anOldReturnCannotConsumeANewLaunchWhenTheClockCallbackReenters() {
        val owner = Any()
        var action: () -> Unit = {}
        val lease = BrowserExternalReturnLease<Any> { action(); 3L }
        lease.begin(owner, 0)
        assertTrue(lease.markDeparture(owner, 0))
        action = { action = {}; lease.begin(owner, 1) }
        assertFalse(lease.consume(owner, 0))
        assertTrue(lease.markDeparture(owner, 1))
        assertTrue(lease.consume(owner, 1))
        assertFalse(lease.consume(owner, 1))
    }

    @Test
    fun externalBrowserUsesTheExactPublicAuthorityShownInTheConsent() {
        assertTrue(ExternalHandoff.allowsBrowserDestination("https://sede.example:443/registro?paso=2", "SEDE.example"))
        for (raw in listOf("https://sede.example:/", "https://intranet/", "https://portal.local/")) {
            assertFalse(ExternalHandoff.allowsBrowserDestination(raw, java.net.URI(raw).host))
        }
        assertFalse(ExternalHandoff.allowsBrowserDestination("https://sede.example/", "otro.example"))
    }

    private class AuthFixture {
        val owner = Any()
        var epoch = 0L
        var token: UUID? = null
        var onDismiss: () -> Unit = {}
        var proceeds = 0
        var cancels = 0
        val reply = object : HttpAuthReply {
            override fun proceed(username: String, password: String) { proceeds++ }
            override fun cancel() { cancels++ }
        }
        val controller = BrowserHttpAuthController<Any>(
            { candidate, generation -> candidate === owner && generation == epoch }, { true },
            { prompt -> token = prompt?.token; if (prompt == null) onDismiss() }, { 1L },
        )

        fun offer(host: String = "sede.example", realm: String = "Sede"): UUID {
            assertTrue(controller.offer(owner, epoch, "https://$host/", host, realm, reply))
            assertNotNull(token)
            return checkNotNull(token)
        }
    }
}
