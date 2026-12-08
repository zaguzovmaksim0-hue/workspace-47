package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.PopupAdapterBinding
import dev.junta.firmamobile.browser.uniquePopupAdapterOrigins
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.TrustMode
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.profile.SiteProfileRegistry

/** No opener identity participates in resolution; ambiguous and public origins remain unbound. */
internal fun verifiedPopupProfile(
    rawUrl: String,
    registry: SiteProfileRegistry = BuiltInSiteProfiles.runtimeRegistry,
    profileIds: List<ProfileId> = BuiltInSiteProfiles.catalog.profiles.map { it.profileId },
): ProfileId? {
    val uri = PublicBrowserAddress.parse(rawUrl) ?: return null
    val direct = registry.resolve(uri)?.takeIf { resolved ->
        resolved.trustMode == TrustMode.TRUSTED_SIGNING ||
            resolved.trustMode == TrustMode.TRUSTED_CLIENT_AUTH ||
            (resolved.trustMode == TrustMode.TRUSTED_BROWSE &&
                resolved.origin in resolved.profile.initiatorOrigins &&
                profileRequiresWebMessageBridge(resolved.profile))
    }?.profile?.profileId
    // A precise, unique reviewed TLS source/return URL is independent evidence
    // even on an origin also used for unprivileged redirects by other profiles.
    val tlsProfiles = profileIds.filter { registry.isClientAuthBrowseUrl(it, uri) }
    return (listOfNotNull(direct) + tlsProfiles).distinct().singleOrNull()
}

internal fun popupAdapterBindings(): List<Pair<ProfileId, PopupAdapterBinding>> {
    val registry = BuiltInSiteProfiles.runtimeRegistry
    val profiles = BuiltInSiteProfiles.catalog.profiles.map { it.profileId }
        .filter { profileRequiresWebMessageBridge(registry.profile(it)) }
    val rules = uniquePopupAdapterOrigins(profiles.associateWith(JuntaOriginPolicy::webMessageOriginRules))
    return rules.entries.mapIndexed { index, (profile, origins) ->
        profile to PopupAdapterBinding("JuntaFirmaMobilePopup$index", origins)
    }
}
