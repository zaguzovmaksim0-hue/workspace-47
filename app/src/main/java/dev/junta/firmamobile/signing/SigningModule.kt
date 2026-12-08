package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.BatchBridgeSigningRoutes
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.network.HttpsProfileHttpTransport
import dev.junta.firmamobile.network.ProfileHttpTransport
import dev.junta.firmamobile.network.SecureTunnelRuntime
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.network.TunnelRouteObserver
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.net.URI
import java.security.Provider
import kotlinx.coroutines.CoroutineScope

internal class SigningModule(
    private val certificateSession: CertificateSession,
    private val scope: CoroutineScope,
) {
    /** Production transports: direct HTTPS for Junta and [tunnelRuntime]'s route to the exact ofvirtual
     * endpoint, reported to [routeObserver]. */
    fun ordinary(
        tunnelRuntime: SecureTunnelRuntime,
        routeObserver: TunnelRouteObserver,
        currentOrigin: () -> TrustedOrigin?,
        currentNavigationEpoch: () -> Long,
        currentPageUrl: () -> String?,
    ): SigningCoordinator = ordinary(
        tunnelRuntime = tunnelRuntime,
        routeObserver = routeObserver,
        currentOrigin = currentOrigin,
        currentNavigationEpoch = currentNavigationEpoch,
        currentPageUrl = currentPageUrl,
        warmedProvider = null,
    )

    @Suppress("LongParameterList") // Optional provider handoff preserves the existing transport and callback API.
    fun ordinary(
        tunnelRuntime: SecureTunnelRuntime,
        routeObserver: TunnelRouteObserver,
        currentOrigin: () -> TrustedOrigin?,
        currentNavigationEpoch: () -> Long,
        currentPageUrl: () -> String?,
        warmedProvider: Provider? = null,
    ): SigningCoordinator {
        // Runtime adapters use the isolated singleton; never substitute a global provider.
        if (warmedProvider != null) check(warmedProvider === BundledBouncyCastle.provider)
        return ordinary(
            directJuntaTransport = HttpsProfileHttpTransport(),
            ofvirtualTransport = tunnelRuntime.transportFor(
                profileId = ProfileId("junta-ofvirtual"),
                endpoint = URI(JuntaOfvirtualTriPhaseAdapter.ENDPOINT),
                observer = routeObserver,
            ),
            currentOrigin = currentOrigin,
            currentNavigationEpoch = currentNavigationEpoch,
            currentPageUrl = currentPageUrl,
        )
    }

    fun ordinary(
        directJuntaTransport: HttpsProfileHttpTransport,
        ofvirtualTransport: ProfileHttpTransport,
        currentOrigin: () -> TrustedOrigin?,
        currentNavigationEpoch: () -> Long,
        currentPageUrl: () -> String?,
    ): SigningCoordinator {
        val adapters = RuntimeSigningAdapters.ordinary(
            directJuntaTransport = directJuntaTransport,
            ofvirtualTransport = ofvirtualTransport,
        )
        return SigningCoordinator(
            certificateSession = certificateSession,
            adapter = checkNotNull(adapters.resolve(JuntaTriPhaseAdapter.ID)),
            localSignatureEngine = JcaLocalSignatureEngine(),
            currentOrigin = currentOrigin,
            currentNavigationEpoch = currentNavigationEpoch,
            currentPageUrl = currentPageUrl,
            expiryScheduler = CoroutineSigningExpiryScheduler(scope),
            adapterResolver = adapters::resolve,
        )
    }

    @Suppress("LongParameterList") // Lugo stage sink is QA diagnostics, not another coordinator input.
    fun batch(
        currentOrigin: () -> TrustedOrigin?,
        currentNavigationEpoch: () -> Long,
        profileDisplayName: String,
        compatibilityStatus: CompatibilityStatus,
        profileRegistry: SiteProfileRegistry,
        onLugoStage: (String) -> Unit = {},
    ): BatchSigningCoordinator {
        val adapters = RuntimeSigningAdapters.batch(onLugoStage = onLugoStage)
        return BatchSigningCoordinator(
            certificateSession = certificateSession,
            adapter = checkNotNull(adapters.resolve(MelillaBatchProtocolAdapter.ID)),
            adapterResolver = adapters::resolve,
            localSignatureEngine = JcaLocalSignatureEngine(),
            currentOrigin = currentOrigin,
            currentNavigationEpoch = currentNavigationEpoch,
            expiryScheduler = CoroutineSigningExpiryScheduler(scope),
            profileDisplayName = profileDisplayName,
            compatibilityStatus = compatibilityStatus,
            profileRegistry = profileRegistry,
        )
    }

    /** Fresh per signing host, like the coordinators; [profileRegistry] binds every batch bridge profile. */
    fun batchBridgeRoutes(profileRegistry: SiteProfileRegistry) = BatchBridgeSigningRoutes(profileRegistry)
}
