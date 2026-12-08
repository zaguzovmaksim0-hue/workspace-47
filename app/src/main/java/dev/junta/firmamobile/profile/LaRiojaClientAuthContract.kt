package dev.junta.firmamobile.profile

import java.net.URI

/** Independent pins for the reviewed La Rioja CAS contract; catalog data cannot widen them. */
internal object LaRiojaClientAuthContract {
    fun expectedPolicy(): ClientAuthPolicy = ClientAuthPolicy(
        transitionMode = ClientAuthTransitionMode.REDIRECT_AFTER_SOURCE,
        requestOrigins = setOf(ExactOrigin.parse(ORIGIN)),
        sourceUrls = setOf(URI(SOURCE_URL)),
        requestPath = "/clientcertSSL/login",
        fixedQueryParameters = emptyMap(),
        requiredEphemeralQueryParameters = emptySet(),
        allowEmptyIssuerList = true,
        grantTtlSeconds = GRANT_TTL_SECONDS,
        requestPort = HTTPS_PORT,
        sourceFixedQueryParameters = mapOf("inst" to "G", "apli" to "OFIVIR", "nodo" to "CIUDANO"),
        sourceRequiredEphemeralQueryParameters = setOf("param", "TARGET"),
        linkedEphemeralQueryParameters = emptySet(),
    )

    fun allowsSameOriginRedirect(profile: SiteProfile): Boolean =
        profile.profileId.value == PROFILE_ID &&
            profile.initiatorOrigins == setOf(ExactOrigin.parse(ORIGIN)) &&
            profile.clientAuthPolicy == expectedPolicy()

    private const val PROFILE_ID = "la-rioja-oficina-electronica"
    private const val ORIGIN = "https://ias1.larioja.org"
    private const val SOURCE_URL = "https://ias1.larioja.org/casLR/login"
    private const val HTTPS_PORT = 443
    private const val GRANT_TTL_SECONDS = 15
}
