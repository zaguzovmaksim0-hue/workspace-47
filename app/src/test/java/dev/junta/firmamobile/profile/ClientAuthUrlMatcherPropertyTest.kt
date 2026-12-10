package dev.junta.firmamobile.profile

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientAuthUrlMatcherPropertyTest {
    @Test
    fun strictHttpsUriAndPinnedHostRejectMalformedAuthorities() {
        val valid = listOf(
            "https://sede.example.es/auth",
            "https://sede.example.es:443/auth?a=1",
            "https://sede.example.es:8443/auth/login",
            "HTTPS://SEDE.EXAMPLE.ES/auth",
        )
        for (raw in valid) {
            val uri = strictClientAuthHttpsUri(raw)
            assertNotNull("Expected valid URI: $raw", uri)
            assertEquals("sede.example.es", uri?.pinnedHttpsHost()?.host)
        }

        val invalid = listOf(
            "http://sede.example.es/auth",
            "https://user:pass@sede.example.es/auth",
            "https://sede.example.es:/auth",
            "https://sede.example.es:0/auth",
            "https://sede.example.es:65536/auth",
            "https://localhost/auth",
            "https://127.0.0.1/auth",
            "https://sede.example.es/auth\n",
            "https://sede.example.es/${"a".repeat(CLIENT_AUTH_MAX_URL_CHARS)}",
        )
        for (raw in invalid) {
            assertNull("Expected rejection: $raw", strictClientAuthHttpsUri(raw))
        }
        assertNull(URI("https://user@sede.example.es/auth").pinnedHttpsHost())
        assertNull(URI("https://sede.example.es:/auth").pinnedHttpsHost())
        assertNull(URI("http://sede.example.es/auth").pinnedHttpsHost())
    }

    @Test
    fun seededRequestMatchingAndMismatchReasonBijection() {
        val random = Random(13036)
        val policy = basePolicy(
            fixedQueryParameters = mapOf("op" to "cert", "lang" to "es"),
            requiredEphemeralQueryParameters = setOf("nonce", "state"),
            requestPort = 443,
        )
        repeat(160) { index ->
            val nonce = randomToken(random, random.nextInt(1, 48))
            val state = randomToken(random, random.nextInt(1, 48))
            val portPart = if (index % 2 == 0) "" else ":443"
            val validUri = URI("https://auth.example.es$portPart/cert?op=cert&lang=es&nonce=$nonce&state=$state")
            assertTrue(policy.matchesRequestUrl(validUri))
            assertNull(policy.requestMismatchReason(validUri))

            val mutated = when (index % 8) {
                0 -> URI("https://auth.example.es/other?op=cert&lang=es&nonce=$nonce&state=$state") to "path"
                1 -> URI("https://auth.example.es/cert?op=cert&lang=es&nonce=$nonce&state=$state#frag") to "path"
                2 -> URI("https://evil.example.es/cert?op=cert&lang=es&nonce=$nonce&state=$state") to "origin"
                3 -> URI("https://auth.example.es:8443/cert?op=cert&lang=es&nonce=$nonce&state=$state") to "origin"
                4 -> URI("https://auth.example.es/cert") to "query-missing"
                5 -> URI("https://auth.example.es/cert?op=cert&op=cert&lang=es&nonce=$nonce&state=$state") to
                    "query-invalid"
                6 -> URI("https://auth.example.es/cert?op=cert&nonce=$nonce&state=$state&extra=1") to
                    "query-keys-extra1-missing1"
                else -> URI("https://auth.example.es/cert?op=wrong&lang=es&nonce=$nonce&state=$state") to "fixed-op"
            }
            assertFalse(policy.matchesRequestUrl(mutated.first))
            assertEquals(mutated.second, policy.requestMismatchReason(mutated.first))
        }

        val noQueryPolicy = basePolicy()
        assertTrue(noQueryPolicy.matchesRequestUrl(URI("https://auth.example.es/cert")))
        assertEquals("query-unexpected", noQueryPolicy.requestMismatchReason(URI("https://auth.example.es/cert?a=1")))
    }

    @Test
    fun specialFixedParametersAndLeonIdTokenBoundaries() {
        val rawReturn = "https://sede.example.es/retorno?ok=1"
        val onceEncoded = URLEncoder.encode(rawReturn, StandardCharsets.UTF_8.name())
        val twiceEncoded = URLEncoder.encode(onceEncoded, StandardCharsets.UTF_8.name())
        val comeBackStd = Base64.getEncoder().encodeToString(rawReturn.encodeToByteArray())
        val comeBackUrlUnpadded = Base64.getUrlEncoder().withoutPadding().encodeToString(rawReturn.encodeToByteArray())

        val policy = basePolicy(
            fixedQueryParameters = mapOf("redirige" to onceEncoded, "comeBackURL" to comeBackStd),
            requiredEphemeralQueryParameters = setOf("idtoken"),
        )
        val validId = "20261210-" + "a".repeat(24)
        val matchedSingle = URI(
            "https://auth.example.es/cert?redirige=$onceEncoded&comeBackURL=$comeBackUrlUnpadded&idtoken=$validId",
        )
        val matchedDouble = URI(
            "https://auth.example.es/cert?redirige=$twiceEncoded&comeBackURL=$comeBackStd&idtoken=$validId",
        )
        assertTrue(policy.matchesRequestUrl(matchedSingle))
        assertTrue(policy.matchesRequestUrl(matchedDouble))

        val badTokens = listOf(
            "short-token",
            "20261210-too_short",
            "2026121-${"a".repeat(24)}",
            "20261210-${"a".repeat(65)}",
            "20261210-bad+char+${"a".repeat(14)}",
        )
        for (bad in badTokens) {
            val uri = URI(
                "https://auth.example.es/cert?redirige=$onceEncoded&comeBackURL=$comeBackStd&idtoken=$bad",
            )
            assertFalse(policy.matchesRequestUrl(uri))
            assertEquals("ephemeral", policy.requestMismatchReason(uri))
        }

        val tooLongEphemeral = "a".repeat(CLIENT_AUTH_MAX_EPHEMERAL_CHARS + 1)
        val genericPolicy = basePolicy(requiredEphemeralQueryParameters = setOf("tok"))
        assertEquals(
            "ephemeral",
            genericPolicy.requestMismatchReason(URI("https://auth.example.es/cert?tok=$tooLongEphemeral")),
        )
        assertEquals(
            "ephemeral",
            genericPolicy.requestMismatchReason(URI("https://auth.example.es/cert?tok=")),
        )
    }

    @Test
    fun sourceUrlMatchingHandlesImplicitPortAndBase64Constraints() {
        val simplePolicy = basePolicy(sourceUrls = setOf(URI("https://portal.example.es:443/start?m=1")))
        assertTrue(simplePolicy.matchesSourceUrl(URI("https://portal.example.es/start?m=1")))
        assertTrue(simplePolicy.matchesSourceUrl(URI("https://portal.example.es:443/start?m=1")))
        assertFalse(simplePolicy.matchesSourceUrl(URI("https://portal.example.es/start?m=1#top")))
        assertFalse(simplePolicy.matchesSourceUrl(URI("https://portal.example.es/start?m=2")))

        val targetConstraint = ClientAuthUrlConstraint(
            origin = ExactOrigin.parse("https://callback.example.es"),
            path = "/done",
            fixedQueryParameters = mapOf("mode" to "cert"),
            requiredEphemeralQueryParameters = setOf("sid"),
        )
        val b64Policy = basePolicy(
            sourceUrls = setOf(URI("https://portal.example.es/entry")),
            sourceFixedQueryParameters = mapOf("step" to "1"),
            sourceRequiredEphemeralQueryParameters = setOf("next"),
            sourceBase64UrlConstraints = mapOf("next" to targetConstraint),
        )
        val validInner = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("https://callback.example.es/done?mode=cert&sid=abc123".encodeToByteArray())
        val wrongHostInner = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("https://other.example.es/done?mode=cert&sid=abc123".encodeToByteArray())
        val invalidUtf8Inner = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))

        assertTrue(b64Policy.matchesSourceUrl(URI("https://PORTAL.EXAMPLE.ES:443/entry?step=1&next=$validInner")))
        assertFalse(b64Policy.matchesSourceUrl(URI("https://portal.example.es/entry?step=1&next=$wrongHostInner")))
        assertFalse(b64Policy.matchesSourceUrl(URI("https://portal.example.es/entry?step=1&next=$invalidUtf8Inner")))
        assertFalse(b64Policy.matchesSourceUrl(URI("https://portal.example.es/entry?step=1&next=not!b64")))
    }

    @Test
    fun continuationAndSessionBoundReturnUrlMatchingInvariants() {
        val contConstraint = ClientAuthUrlConstraint(
            origin = ExactOrigin.parse("https://auth.example.es"),
            path = "/cert/step2",
            fixedQueryParameters = mapOf("op" to "cert"),
            requiredEphemeralQueryParameters = setOf("nonce", "phase"),
        )
        val boundReturn = ClientAuthUrlConstraint(
            origin = ExactOrigin.parse("https://portal.example.es"),
            path = "/return",
            requiredEphemeralQueryParameters = setOf("nonce"),
        )
        val unboundReturn = ClientAuthUrlConstraint(
            origin = ExactOrigin.parse("https://portal.example.es"),
            path = "/home",
        )
        val policy = basePolicy(
            fixedQueryParameters = mapOf("op" to "cert"),
            requiredEphemeralQueryParameters = setOf("nonce"),
            requestContinuationUrlConstraints = setOf(contConstraint),
            returnUrlConstraints = setOf(boundReturn, unboundReturn),
        )
        val req = URI("https://auth.example.es/cert?op=cert&nonce=n1")
        val badReq = URI("https://auth.example.es/wrong?op=cert&nonce=n1")

        assertTrue(
            policy.matchesRequestContinuationUrl(
                URI("https://auth.example.es/cert/step2?op=cert&nonce=n1&phase=2"),
                req,
            ),
        )
        assertFalse(
            policy.matchesRequestContinuationUrl(
                URI("https://auth.example.es/cert/step2?op=cert&nonce=n2&phase=2"),
                req,
            ),
        )
        assertFalse(
            policy.matchesRequestContinuationUrl(
                URI("https://auth.example.es/cert/step2?op=cert&nonce=n1&phase=2"),
                badReq,
            ),
        )

        val boundUri = URI("https://portal.example.es/return?nonce=n1")
        val mismatchedBoundUri = URI("https://portal.example.es/return?nonce=n2")
        val unboundUri = URI("https://portal.example.es/home")
        assertFalse(policy.matchesReturnUrl(boundUri))
        assertTrue(policy.matchesReturnUrl(unboundUri))
        assertTrue(policy.matchesReturnUrl(boundUri, req))
        assertFalse(policy.matchesReturnUrl(mismatchedBoundUri, req))
        assertTrue(policy.matchesReturnUrl(unboundUri, req))
        assertFalse(policy.matchesReturnUrl(boundUri, badReq))
    }

    @Test
    fun inPlaceGetTransitionAndLinkedEphemeralParameters() {
        val getPolicy = basePolicy(
            transitionMode = ClientAuthTransitionMode.IN_PLACE_FROM_SOURCE,
            requestMethod = HttpMethod.GET,
            sourceUrls = setOf(URI("https://portal.example.es/login")),
            sourceRequiredEphemeralQueryParameters = setOf("tx", "srcId"),
            requiredEphemeralQueryParameters = setOf("tx", "dstId"),
            linkedEphemeralQueryParameters = setOf("tx"),
            linkedEphemeralQueryParameterMappings = mapOf("srcId" to "dstId"),
        )
        val src = URI("https://portal.example.es/login?tx=t9&srcId=s7")
        val dst = URI("https://auth.example.es/cert?tx=t9&dstId=s7")
        val dstBadLink = URI("https://auth.example.es/cert?tx=t9&dstId=other")

        assertTrue(getPolicy.matchesInPlaceGetTransition(src, dst))
        assertTrue(getPolicy.hasLinkedEphemeralParameters(src, dst))
        assertFalse(getPolicy.hasLinkedEphemeralParameters(src, dstBadLink))
        assertFalse(getPolicy.copy(requestMethod = HttpMethod.POST).matchesInPlaceGetTransition(src, dst))
        assertFalse(
            getPolicy.copy(transitionMode = ClientAuthTransitionMode.REDIRECT_AFTER_SOURCE)
                .matchesInPlaceGetTransition(src, dst),
        )
        assertTrue(
            basePolicy().hasLinkedEphemeralParameters(URI("https://a.example.es/x"), URI("https://b.example.es/y")),
        )
    }

    private fun basePolicy(
        transitionMode: ClientAuthTransitionMode = ClientAuthTransitionMode.DIRECT_FROM_SOURCE,
        sourceUrls: Set<URI> = setOf(URI("https://portal.example.es/start")),
        fixedQueryParameters: Map<String, String> = emptyMap(),
        requiredEphemeralQueryParameters: Set<String> = emptySet(),
        requestPort: Int = 443,
        requestMethod: HttpMethod = HttpMethod.GET,
        sourceFixedQueryParameters: Map<String, String> = emptyMap(),
        sourceRequiredEphemeralQueryParameters: Set<String> = emptySet(),
        linkedEphemeralQueryParameters: Set<String> = emptySet(),
        linkedEphemeralQueryParameterMappings: Map<String, String> = emptyMap(),
        sourceBase64UrlConstraints: Map<String, ClientAuthUrlConstraint> = emptyMap(),
        requestContinuationUrlConstraints: Set<ClientAuthUrlConstraint> = emptySet(),
        returnUrlConstraints: Set<ClientAuthUrlConstraint> = emptySet(),
    ): ClientAuthPolicy = ClientAuthPolicy(
        transitionMode = transitionMode,
        requestOrigins = setOf(ExactOrigin.parse("https://auth.example.es")),
        sourceUrls = sourceUrls,
        requestPath = "/cert",
        fixedQueryParameters = fixedQueryParameters,
        requiredEphemeralQueryParameters = requiredEphemeralQueryParameters,
        allowEmptyIssuerList = false,
        grantTtlSeconds = 60,
        requestPort = requestPort,
        requestMethod = requestMethod,
        sourceFixedQueryParameters = sourceFixedQueryParameters,
        sourceRequiredEphemeralQueryParameters = sourceRequiredEphemeralQueryParameters,
        linkedEphemeralQueryParameters = linkedEphemeralQueryParameters,
        linkedEphemeralQueryParameterMappings = linkedEphemeralQueryParameterMappings,
        sourceBase64UrlConstraints = sourceBase64UrlConstraints,
        requestContinuationUrlConstraints = requestContinuationUrlConstraints,
        returnUrlConstraints = returnUrlConstraints,
    )

    private fun randomToken(random: Random, length: Int): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
        return buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }
}
