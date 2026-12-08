package dev.junta.firmamobile.profile

import java.net.URI

/** Only reviewed owners may share a direct TLS origin with a source page. */
internal object SameOriginDirectClientAuthContract {
    fun allowsSameOriginDirect(profile: SiteProfile): Boolean {
        val policy = profile.clientAuthPolicy
        val host = REVIEWED_HOSTS[profile.profileId.value]
        if (policy == null || host == null) return false
        val pinned = ExactOrigin.parse("https://$host")
        val sourcesMatch = policy.sourceUrls.isNotEmpty() && policy.sourceUrls.all { it.isHttpsSource(host) }
        val queryBound = policy.fixedQueryParameters.isNotEmpty() ||
            policy.requiredEphemeralQueryParameters.isNotEmpty() || profile.profileId.value == PATTEX_PROFILE_ID
        return policy.transitionMode == ClientAuthTransitionMode.DIRECT_FROM_SOURCE &&
            policy.requestPort == HTTPS_PORT && policy.requestOrigins == setOf(pinned) &&
            (pinned in profile.initiatorOrigins || pinned in profile.redirectOrigins) && sourcesMatch && queryBound
    }

    private fun URI.isHttpsSource(hostPin: String): Boolean =
        scheme.equals("https", ignoreCase = true) && host.equals(hostPin, ignoreCase = true) &&
            (port == -1 || port == HTTPS_PORT) && rawUserInfo == null && rawFragment == null

    private const val PATTEX_PROFILE_ID = "extremadura-pattex-client-auth"
    private const val HTTPS_PORT = 443
    private val REVIEWED_HOSTS = mapOf(
        "ministerio-sanidad-certificado" to "sede.mscbs.gob.es",
        "navarra-sede-registro-general" to "ateka.navarra.es",
        "menorca-carpeta-ciutadana" to "www.carpetaciutadana.org",
        PATTEX_PROFILE_ID to "pattex.juntaex.es",
        "diputacion-soria-sede-client-auth" to "portaltramitador.dipsoria.es",
        "diputacion-burgos-portal" to "registro.diputaciondeburgos.es",
        "diputacion-huesca-portal" to "ovc24.dphuesca.es",
        "melilla-sede" to "sede.melilla.es",
    )
}
