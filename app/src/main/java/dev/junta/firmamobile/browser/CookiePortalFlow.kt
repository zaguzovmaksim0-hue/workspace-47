package dev.junta.firmamobile.browser

import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.net.URI
import java.util.Locale

private const val HTTPS_PORT = 443

internal data class CookiePortalOrigin(val host: String, val port: Int) {
    companion object {
        fun from(uri: URI) = CookiePortalOrigin(
            uri.host.lowercase(Locale.ROOT), if (uri.port == -1) HTTPS_PORT else uri.port,
        )
    }
}

/**
 * Cookie compatibility is independent of signing trust. Keep the consent anchor
 * even while a portal temporarily leaves its signing profile for an IdP.
 */
internal class CookiePortalFlow private constructor(
    private val anchor: CookiePortalOrigin,
    private val profile: ProfileId?,
    private val registry: SiteProfileRegistry,
) {
    @Suppress("UNUSED_PARAMETER") // A redirect flag is not an origin authorization.
    fun permits(target: URI, current: CookiePortalOrigin?, redirect: Boolean): Boolean {
        val origin = CookiePortalOrigin.from(target)
        val matching = profile?.let { registry.resolveForProfile(it, target) }
        val direct = registry.resolve(target)
        // A registered new portal is never an implicit IdP, even on a redirect.
        val otherProfile = direct?.profile?.takeIf { it.profileId != profile }
        val explicitOtherStart = otherProfile?.startUrl == target
        val differentPortal = otherProfile != null && matching == null &&
            (profile != null || origin != anchor) && !isSharedIdentityProvider(origin)
        if (explicitOtherStart || differentPortal) return false
        return origin == anchor || origin == current || matching != null ||
            isSharedIdentityProvider(origin)
    }

    private fun isSharedIdentityProvider(origin: CookiePortalOrigin): Boolean =
        origin.port == HTTPS_PORT && origin.host in sharedIdentityProviders

    companion object {
        // Exact shared authentication hosts, not broad government-domain suffixes.
        private val sharedIdentityProviders = setOf(
            "pasarela.clave.gob.es", "pasarela-ident.clave.gob.es",
            "pasarela-ident-sistemas.clave.gob.es", "eidas.izenpe.com", "eidas2.izenpe.com",
            "valid.aoc.cat",
        )

        fun create(url: String?, hint: ProfileId?): CookiePortalFlow? {
            val uri = url?.let(PublicBrowserAddress::parseNavigation) ?: return null
            // Catalog identification is not an entitlement to signing or client TLS.
            val registry = BuiltInSiteProfiles.qaRegistry
            val profile = hint?.takeIf { registry.resolveForProfile(it, uri) != null }
                ?: registry.resolve(uri)?.profile?.profileId
            return CookiePortalFlow(CookiePortalOrigin.from(uri), profile, registry)
        }
    }
}

/** Called only after the normal dispatcher has admitted a main-frame navigation. */
internal fun cookieNavigationBlocked(
    view: android.webkit.WebView,
    request: NavigationRequest,
    ownerCurrent: Boolean,
): Boolean {
    if (!request.isModernMainFrame || view !is TrustedJuntaWebView) return false
    return !ownerCurrent || !view.thirdPartyCookies.admitTopLevelNavigation(
        request.targetUrl, redirect = request.isRedirect,
        restartable = request.modernGet && !request.isRedirect,
    )
}
