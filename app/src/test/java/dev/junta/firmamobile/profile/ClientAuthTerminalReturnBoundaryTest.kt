package dev.junta.firmamobile.profile

import java.net.IDN
import java.net.URI
import java.text.Normalizer
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic boundary fixtures only; this creates no catalog profile or certificate grant. */
class ClientAuthTerminalReturnBoundaryTest {
    private val returnConstraint = ClientAuthUrlConstraint(
        origin = ExactOrigin.parse("https://portal.example"),
        path = "/signin",
        requiredEphemeralQueryParameters = setOf("code", "state"),
    )
    private val sourceDescriptor = ClientAuthUrlConstraint(
        origin = ExactOrigin.parse("https://portal.example"),
        path = "/signin",
    )
    private val policy = ClientAuthPolicy(
        transitionMode = ClientAuthTransitionMode.IN_PLACE_FROM_SOURCE,
        requestOrigins = setOf(ExactOrigin.parse("https://auth.example")),
        sourceUrls = setOf(URI("https://portal.example/start")),
        requestPath = "/certificate",
        fixedQueryParameters = mapOf("client" to "fixture"),
        requiredEphemeralQueryParameters = setOf("state"),
        allowEmptyIssuerList = false,
        grantTtlSeconds = 15,
        sourceFixedQueryParameters = mapOf("client" to "fixture"),
        sourceRequiredEphemeralQueryParameters = setOf("returnTo"),
        sourceBase64UrlConstraints = mapOf("returnTo" to sourceDescriptor),
        returnUrlConstraints = setOf(returnConstraint),
    )
    private val certificateRequest = URI("https://auth.example/certificate?client=fixture&state=fixture-state")
    private val queryReturn = "https://portal.example/signin?code=fixture-code&state=fixture-state"

    @Test fun aQueryReturnConstraintDoesNotAuthorizeFragmentsOrDifferentScopeOrState() {
        assertTrue(policy.matchesReturnUrl(URI(queryReturn), certificateRequest))
        // A session-bound return cannot independently become a general profile browse URL.
        assertFalse(policy.matchesReturnUrl(URI(queryReturn)))
        val rejected = listOf(
            queryReturn.replace("?", "#"),
            "$queryReturn#extra=value",
            queryReturn.replace("portal.example", "other.example"),
            queryReturn.replace("portal.example", "portal.example:8443"),
            queryReturn.replace("/signin", "/other"),
            "$queryReturn&extra=value",
            "$queryReturn&code=duplicate",
            queryReturn.replace("fixture-state", "different-state"),
        )
        rejected.forEach { url ->
            assertFalse(url, policy.matchesReturnUrl(URI(url), certificateRequest))
        }
    }

    @Test fun certificateAndSourceRequestsContinueToRejectFragments() {
        val source = sourceUrl("https://portal.example/signin")
        assertTrue(policy.matchesSourceUrl(source))
        assertTrue(policy.matchesRequestUrl(certificateRequest))
        assertFalse(policy.matchesSourceUrl(URI("$source#state=fixture-state")))
        assertFalse(policy.matchesRequestUrl(URI("$certificateRequest#state=fixture-state")))
    }

    @Test fun sourceCarriedReturnDescriptorDoesNotAcquireFragmentAuthority() {
        assertTrue(policy.matchesSourceUrl(sourceUrl("https://portal.example/signin")))
        assertFalse(policy.matchesSourceUrl(sourceUrl("https://portal.example/signin#code=fixture-code")))
    }

    @Test fun querylessReviewedRequestsCanReturnButUnrelatedRequestsCannot() {
        val request = URI("https://auth.example/certificate")
        val landing = URI("https://portal.example/signin")
        val staticPolicy = policy.copy(
            fixedQueryParameters = emptyMap(), requiredEphemeralQueryParameters = emptySet(),
            returnUrlConstraints = setOf(sourceDescriptor),
        )
        assertTrue(staticPolicy.matchesReturnUrl(landing, request))
        assertFalse(staticPolicy.matchesReturnUrl(landing, URI("https://other.example/certificate")))
        assertFalse(policy.matchesReturnUrl(URI(queryReturn), URI("$certificateRequest&extra=value")))
    }

    @Test fun terminalStateIsLinkedOnlyToAValidatedOriginalRequest() {
        val random = Random(941731)
        repeat(48) {
            val token = "state-" + random.nextLong().toULong()
            val valid = certificateRequest.toString().replace("fixture-state", token)
            val result = URI(queryReturn.replace("fixture-state", token))
            assertTrue(policy.matchesReturnUrl(result, URI(valid)))
            val wrong = listOf(
                valid.replace("auth.example", "other.example"),
                valid.replace("auth.example", "auth.example:8443"),
                valid.replace("/certificate", "/other"),
                valid.replace("client=fixture", "client=other"),
            )
            wrong.shuffled(random).forEach { assertFalse(policy.matchesReturnUrl(result, URI(it))) }
        }
    }

    @Test fun unicodeHostMatchesItsPinnedAsciiOriginWithoutChangingPathOrQuery() {
        val url = requireNotNull(strictClientAuthHttpsUri("https://sede.españa.example:443/certificado?concepto=a%2Fb"))
        assertEquals("sede.xn--espaa-rta.example", url.host)
        assertEquals(443, url.port)
        assertEquals("/certificado", url.rawPath)
        assertEquals("concepto=a%2Fb", url.rawQuery)
    }

    @Test fun equivalentIdnSpellingStillRequiresTheExactReviewedPathPortAndHost() {
        val random = Random(940443)
        val labels = listOf("españa", "coruña", "català", "valència")
        repeat(48) {
            val name = "sede." + labels.random(random) + ".example"
            val ascii = IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES)
            val reviewed = policy.copy(requestOrigins = setOf(ExactOrigin.parse("https://$ascii")))
            val host = if (random.nextBoolean()) Normalizer.normalize(name, Normalizer.Form.NFD) else name
            val port = if (random.nextBoolean()) ":443" else ""
            val suffix = "/certificate?client=fixture&state=test-${random.nextInt(10000)}"
            val address = "https://$host$port$suffix"
            val accepted = requireNotNull(strictClientAuthHttpsUri(address))
            assertTrue(reviewed.matchesRequestUrl(accepted))
            val alternatives = listOf("https://$host:8443$suffix", address.replace("/certificate", "/other"))
            alternatives.forEach { assertFalse(reviewed.matchesRequestUrl(requireNotNull(strictClientAuthHttpsUri(it)))) }
            assertFalse(policy.matchesRequestUrl(accepted))
        }
    }

    private fun sourceUrl(descriptor: String): URI {
        val encoded = Base64.getUrlEncoder().encodeToString(descriptor.toByteArray(Charsets.UTF_8))
        return URI("https://portal.example/start?client=fixture&returnTo=$encoded")
    }
}
