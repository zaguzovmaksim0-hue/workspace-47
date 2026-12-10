package dev.junta.firmamobile.profile

import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientAuthUrlMatcherTest {

    @Test
    fun strictClientAuthHttpsUriAndPinnedHttpsHostEnforceAuthorityBounds() {
        val exact = ExactOrigin.parse("https://sede.example.es")
        assertEquals(exact, strictClientAuthHttpsUri("https://sede.example.es/auth?k=v")?.pinnedHttpsHost())
        assertEquals(exact, strictClientAuthHttpsUri("https://sede.example.es:8443/auth")?.pinnedHttpsHost())

        val prefix = "https://sede.example.es/"
        val maxLenUrl = prefix + "a".repeat(CLIENT_AUTH_MAX_URL_CHARS - prefix.length)
        assertNotNull(strictClientAuthHttpsUri(maxLenUrl))
        assertNull(strictClientAuthHttpsUri(maxLenUrl + "a"))

        val rejected = listOf(
            "http://sede.example.es/auth",
            "https://user@sede.example.es/auth",
            "https://user:pass@sede.example.es/auth",
            "https://sede.example.es:/auth",
            "https://sede.example.es:0/auth",
            "https://sede.example.es:65536/auth",
            "https://localhost/auth",
            "https://192.0.2.1/auth",
            "https://sede.example.es/auth\n",
            "https://sede.example.es/auth\u0000",
            "not a valid uri",
        )
        for (raw in rejected) {
            assertNull("Expected rejection for $raw", strictClientAuthHttpsUri(raw))
        }
    }

    @Test
    fun matchesSourceUrlHandlesImplicitPortAndBase64Constraints() {
        val simplePolicy = basePolicy()
        assertTrue(simplePolicy.matchesSourceUrl(URI("https://portal.example.es/start")))
        assertTrue(simplePolicy.matchesSourceUrl(URI("https://portal.example.es:443/start")))
        assertFalse(simplePolicy.matchesSourceUrl(URI("https://portal.example.es/start#frag")))
        assertFalse(simplePolicy.matchesSourceUrl(URI("https://portal.example.es/start?a=1")))
        assertFalse(simplePolicy.matchesSourceUrl(URI("https://portal.example.es:8443/start")))

        val returnOrigin = ExactOrigin.parse("https://portal.example.es")
        val constrainedPolicy = basePolicy().copy(
            sourceFixedQueryParameters = mapOf("mode" to "cert"),
            sourceRequiredEphemeralQueryParameters = setOf("callback"),
            sourceBase64UrlConstraints = mapOf(
                "callback" to ClientAuthUrlConstraint(returnOrigin, "/done", mapOf("step" to "2")),
            ),
        )
        val b64 = Base64.getUrlEncoder().withoutPadding()
        val okCb = b64.encodeToString("https://portal.example.es/done?step=2".toByteArray(StandardCharsets.UTF_8))
        val badPath = b64.encodeToString("https://portal.example.es/other?step=2".toByteArray(StandardCharsets.UTF_8))
        val badUtf8 = b64.encodeToString(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))

        assertTrue(constrainedPolicy.matchesSourceUrl(URI("https://portal.example.es/start?mode=cert&callback=$okCb")))
        assertFalse(
            constrainedPolicy.matchesSourceUrl(URI("https://portal.example.es/start?mode=cert&callback=$badPath")),
        )
        assertFalse(
            constrainedPolicy.matchesSourceUrl(URI("https://portal.example.es/start?mode=cert&callback=$badUtf8")),
        )
        assertFalse(
            constrainedPolicy.matchesSourceUrl(URI("https://portal.example.es/start?mode=cert&callback=bad*b64")),
        )
    }

    @Test
    fun matchesRequestUrlAndRequestMismatchReasonCoverAllRejectionBranches() {
        val policy = basePolicy().copy(
            fixedQueryParameters = mapOf("action" to "login"),
            requiredEphemeralQueryParameters = setOf("idtoken"),
        )
        val tok = "20261210-AbCdEfGhIjKlMnOpQrStUv"
        val validUri = URI("https://auth.example.es/cert?action=login&idtoken=$tok")
        assertTrue(policy.matchesRequestUrl(validUri))
        assertNull(policy.requestMismatchReason(validUri))

        val cases = listOf(
            "path" to "https://auth.example.es/wrong?action=login&idtoken=$tok",
            "path" to "https://auth.example.es/cert?action=login&idtoken=$tok#frag",
            "origin" to "https://other.example.es/cert?action=login&idtoken=$tok",
            "origin" to "https://auth.example.es:8443/cert?action=login&idtoken=$tok",
            "query-missing" to "https://auth.example.es/cert",
            "query-invalid" to "https://auth.example.es/cert?action=login&action=login&idtoken=$tok",
            "query-invalid" to "https://auth.example.es/cert?brokenparam",
            "query-keys-extra1-missing1" to "https://auth.example.es/cert?action=login&extra=1",
            "fixed-action" to "https://auth.example.es/cert?action=other&idtoken=$tok",
            "ephemeral" to "https://auth.example.es/cert?action=login&idtoken=short",
        )
        for ((expectedReason, rawUrl) in cases) {
            val uri = URI(rawUrl)
            assertFalse(policy.matchesRequestUrl(uri))
            assertEquals(expectedReason, policy.requestMismatchReason(uri))
        }

        val noQueryPolicy = basePolicy()
        assertTrue(noQueryPolicy.matchesRequestUrl(URI("https://auth.example.es/cert")))
        assertEquals("query-unexpected", noQueryPolicy.requestMismatchReason(URI("https://auth.example.es/cert?a=1")))
    }

    @Test
    fun fixedParameterEquivalenceSupportsRedirigeAndComeBackUrlBase64() {
        val rawTarget = "https://portal.example.es/return"
        val encodedTarget = Base64.getEncoder().encodeToString(rawTarget.toByteArray(StandardCharsets.UTF_8))
        val urlSafeUnpadded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(rawTarget.toByteArray(StandardCharsets.UTF_8))

        val policy = basePolicy().copy(
            fixedQueryParameters = mapOf(
                "redirige" to "https%3A%2F%2Fportal.example.es%2Fret",
                "comeBackURL" to encodedTarget,
            ),
        )
        val singleEncoded = "https%3A%2F%2Fportal.example.es%2Fret"
        val doubleEncoded = "https%253A%252F%252Fportal.example.es%252Fret"
        assertTrue(policy.matchesRequestUrl(
            URI("https://auth.example.es/cert?redirige=$singleEncoded&comeBackURL=$urlSafeUnpadded"),
        ))
        assertTrue(policy.matchesRequestUrl(
            URI("https://auth.example.es/cert?redirige=$doubleEncoded&comeBackURL=$encodedTarget"),
        ))
        assertEquals("fixed-redirige", policy.requestMismatchReason(
            URI("https://auth.example.es/cert?redirige=https%3A%2F%2Fevil.example.es&comeBackURL=$urlSafeUnpadded"),
        ))
        assertEquals("fixed-comeBackURL", policy.requestMismatchReason(
            URI("https://auth.example.es/cert?redirige=$singleEncoded&comeBackURL=bad*b64"),
        ))
    }

    @Test
    fun continuationReturnInPlaceAndLinkedParametersEnforceSessionBinding() {
        val authOrigin = ExactOrigin.parse("https://auth.example.es")
        val portalOrigin = ExactOrigin.parse("https://portal.example.es")
        val policy = basePolicy().copy(
            transitionMode = ClientAuthTransitionMode.IN_PLACE_FROM_SOURCE,
            fixedQueryParameters = mapOf("op" to "sign"),
            requiredEphemeralQueryParameters = setOf("sid"),
            linkedEphemeralQueryParameters = setOf("sid"),
            linkedEphemeralQueryParameterMappings = mapOf("srcTok" to "sid"),
            requestContinuationUrlConstraints = setOf(
                ClientAuthUrlConstraint(authOrigin, "/cert/step2", mapOf("op" to "sign"), setOf("sid", "nonce")),
            ),
            returnUrlConstraints = setOf(
                ClientAuthUrlConstraint(portalOrigin, "/bound", requiredEphemeralQueryParameters = setOf("sid")),
                ClientAuthUrlConstraint(portalOrigin, "/unbound", fixedQueryParameters = mapOf("ok" to "1")),
            ),
        )
        val source = URI("https://portal.example.es/start")
        val req = URI("https://auth.example.es/cert?op=sign&sid=abc123")
        assertTrue(policy.matchesInPlaceGetTransition(source, req))
        assertFalse(policy.copy(requestMethod = HttpMethod.POST).matchesInPlaceGetTransition(source, req))

        assertTrue(policy.matchesRequestContinuationUrl(
            URI("https://auth.example.es/cert/step2?op=sign&sid=abc123&nonce=xyz"), req,
        ))
        assertFalse(policy.matchesRequestContinuationUrl(
            URI("https://auth.example.es/cert/step2?op=sign&sid=other&nonce=xyz"), req,
        ))

        val boundOk = URI("https://portal.example.es/bound?sid=abc123")
        val boundWrong = URI("https://portal.example.es/bound?sid=other")
        val unboundOk = URI("https://portal.example.es/unbound?ok=1")
        assertFalse(policy.matchesReturnUrl(boundOk))
        assertTrue(policy.matchesReturnUrl(unboundOk))
        assertTrue(policy.matchesReturnUrl(boundOk, req))
        assertFalse(policy.matchesReturnUrl(boundWrong, req))
        assertTrue(policy.matchesReturnUrl(unboundOk, req))

        val linkedSrc = URI("https://portal.example.es/s?sid=abc123&srcTok=abc123")
        val badSrc = URI("https://portal.example.es/s?sid=abc123&srcTok=diff")
        assertTrue(policy.hasLinkedEphemeralParameters(linkedSrc, req))
        assertFalse(policy.hasLinkedEphemeralParameters(badSrc, req))
    }

    @Test
    fun seededPropertyRandomRequestUrlsPreserveMatcherAndReasonInvariants() {
        val rng = Random(13037)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"
        val policy = basePolicy().copy(
            fixedQueryParameters = mapOf("op" to "auth"),
            requiredEphemeralQueryParameters = setOf("sid", "idtoken"),
            linkedEphemeralQueryParameters = setOf("sid"),
        )
        repeat(150) {
            val sid = randomToken(rng, alphabet, rng.nextInt(1, 40))
            val datePrefix = rng.nextInt(10_000_000, 99_999_999).toString()
            val idtoken = "$datePrefix-${randomToken(rng, alphabet, rng.nextInt(20, 48))}"
            val host = if (rng.nextBoolean()) "auth.example.es" else "AUTH.Example.ES"
            val port = if (rng.nextBoolean()) "" else ":443"
            val validUri = URI("https://$host$port/cert?op=auth&sid=$sid&idtoken=$idtoken")

            assertTrue(policy.matchesRequestUrl(validUri))
            assertNull(policy.requestMismatchReason(validUri))
            assertTrue(policy.hasLinkedEphemeralParameters(validUri, validUri))

            val mutated = when (rng.nextInt(4)) {
                0 -> URI("https://$host$port/cert/extra?op=auth&sid=$sid&idtoken=$idtoken")
                1 -> URI("https://$host$port/cert?op=auth&sid=$sid&idtoken=$idtoken#f")
                2 -> URI("https://evil.example.es/cert?op=auth&sid=$sid&idtoken=$idtoken")
                else -> URI("https://$host$port/cert?op=auth&sid=$sid&idtoken=$idtoken&extra=1")
            }
            assertFalse(policy.matchesRequestUrl(mutated))
            assertNotNull(policy.requestMismatchReason(mutated))

            val alteredSid = if (sid[0] == 'A') "B" + sid.substring(1) else "A" + sid.substring(1)
            val otherSidUri = URI("https://$host$port/cert?op=auth&sid=$alteredSid&idtoken=$idtoken")
            assertFalse(policy.hasLinkedEphemeralParameters(validUri, otherSidUri))
        }
    }

    private fun randomToken(rng: Random, alphabet: String, length: Int): String =
        buildString(length) { repeat(length) { append(alphabet[rng.nextInt(alphabet.length)]) } }

    private fun basePolicy(): ClientAuthPolicy = ClientAuthPolicy(
        transitionMode = ClientAuthTransitionMode.REDIRECT_AFTER_SOURCE,
        requestOrigins = setOf(ExactOrigin.parse("https://auth.example.es")),
        sourceUrls = setOf(URI("https://portal.example.es/start")),
        requestPath = "/cert",
        fixedQueryParameters = emptyMap(),
        requiredEphemeralQueryParameters = emptySet(),
        allowEmptyIssuerList = false,
        grantTtlSeconds = 30,
    )
}
