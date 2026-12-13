package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.catalog.search.CatalogTopic

import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SignatureFormat
import java.net.URI
import java.time.LocalDate

@JvmInline
value class PortalId(val value: String) {
    init { require(ID_PATTERN.matches(value)) }
    private companion object { val ID_PATTERN = Regex("[a-z0-9][a-z0-9-]{0,95}") }
}

enum class PortalGovernmentLevel {
    STATE,
    AUTONOMOUS_COMMUNITY,
    LOCAL_ADMINISTRATION,
    UNIVERSITY,
    PUBLIC_INSTITUTION,
}

/** Stable catalog geography. Wire values intentionally follow ISO 3166-2 where available. */
enum class PortalRegionCode(val wireValue: String) {
    SPAIN("ES"),
    ANDALUSIA("ES-AN"),
    ARAGON("ES-AR"),
    ASTURIAS("ES-AS"),
    CANTABRIA("ES-CB"),
    CASTILE_AND_LEON("ES-CL"),
    CASTILE_LA_MANCHA("ES-CM"),
    CANARY_ISLANDS("ES-CN"),
    CATALONIA("ES-CT"),
    EXTREMADURA("ES-EX"),
    GALICIA("ES-GA"),
    BALEARIC_ISLANDS("ES-IB"),
    MURCIA("ES-MC"),
    MADRID("ES-MD"),
    NAVARRE("ES-NC"),
    BASQUE_COUNTRY("ES-PV"),
    LA_RIOJA("ES-RI"),
    VALENCIAN_COMMUNITY("ES-VC"),
    CEUTA("ES-CE"),
    MELILLA("ES-ML"),
    ;

    companion object {
        fun fromWireValue(value: String): PortalRegionCode? = entries.singleOrNull {
            it.wireValue == value
        }

        val selectableRegions: List<PortalRegionCode> = entries.filterNot { it == SPAIN }
    }
}

enum class PortalServiceCapability {
    CERTIFICATE_ACCESS,
    ELECTRONIC_SIGNATURE,
}

enum class PortalMechanism {
    CERTIFICATE_ACCESS,
    ELECTRONIC_SIGNATURE,
    AUTOFIRMA,
    AUTOSCRIPT,
    MINIAPPLET,
    AFIRMA,
    CLIENT_TLS_AUTH,
}

enum class PublicCatalogStatus {
    DISCOVERED,
    CATALOGED,
    IMPLEMENTED,
    SMOKE_VERIFIED,
    E2E_PENDING,
    E2E_VERIFIED,
    BLOCKED,
    DEPRECATED,
}

enum class PortalInventoryStatus {
    VERIFIED_E2E,
    IMPLEMENTED_NOT_E2E,
    VERIFIED_CONTRACT,
    REQUIRES_AUTHENTICATED_RESEARCH,
    BROWSE_ONLY,
    UNSUPPORTED_PROTOCOL,
    INACCESSIBLE,
    DEPRECATED,
}

enum class PortalDiscoveryState { DISCOVERED, REVIEWED, RECHECK_REQUIRED }

data class PublicPortalCatalog(
    val schemaVersion: Int,
    val catalogVersion: Int,
    val sourceRevision: String,
    val entries: List<PublicPortalEntry>,
)

data class PublicPortalEntry(
    val portalId: PortalId,
    val inventoryId: String?,
    val profileId: ProfileId?,
    val displayName: String,
    val organization: String,
    val governmentLevel: PortalGovernmentLevel,
    val regionCode: PortalRegionCode,
    val territory: String,
    val purpose: String,
    val entryUrl: URI,
    val launchUrl: URI?,
    val observedMechanisms: Set<PortalMechanism>,
    val observedSignatureFormats: Set<SignatureFormat>,
    val protocolFamily: String,
    val catalogStatus: PublicCatalogStatus,
    val inventoryStatus: PortalInventoryStatus,
    val discoveryState: PortalDiscoveryState,
    val evidenceIds: Set<String>,
    val reviewedOn: LocalDate?,
    val limitations: String,
) {
    /** This bundled destination is shared by the card and both navigation paths. */
    val destinationUrl: URI get() = launchUrl ?: entryUrl
    val hasDelegatedHost: Boolean get() = !entryUrl.host.equals(destinationUrl.host, ignoreCase = true)
}

/** Public catalog support state, deliberately separate from the profile evidence lifecycle. */
enum class PortalSupportStatus {
    VERIFIED_E2E,
    IMPLEMENTED_NOT_E2E,
    VERIFIED_CONTRACT,
    BROWSE_ONLY,
    UNSUPPORTED_PROTOCOL,
    DISCOVERED,
    CATALOGED,
    INACCESSIBLE,
    DEPRECATED,
}

enum class PortalCatalogFilter {
    ALL,
    STATE,
    AUTONOMOUS_COMMUNITIES,
    LOCAL_ADMINISTRATION,
    UNIVERSITIES,
    FAVORITES,
    RECENT,
    CERTIFICATE_ACCESS,
    ELECTRONIC_SIGNATURE,
}

enum class PortalCatalogRegionScope {
    ALL,
    SELECTED_AND_NATIONAL,
}

data class PortalCatalogItem(
    val portalId: PortalId,
    val profileId: ProfileId?,
    val displayName: String,
    val organization: String,
    val territory: String,
    val governmentLevel: PortalGovernmentLevel,
    val purpose: String,
    val observedMechanisms: Set<PortalMechanism>,
    val observedSignatureFormats: Set<SignatureFormat>,
    val capabilities: Set<PortalServiceCapability>,
    val signatureFormats: Set<SignatureFormat>,
    val catalogStatus: PublicCatalogStatus,
    val inventoryStatus: PortalInventoryStatus,
    val limitations: String,
    val supportStatus: PortalSupportStatus,
    val entryUrl: URI,
    val isEnabled: Boolean,
    val regionCode: PortalRegionCode = PortalRegionCode.SPAIN,
    val opensWithoutProfile: Boolean = false,
    val lastVerifiedOn: LocalDate? = null,
    /** Presentation only: navigation re-resolves this card by its bundled ID and entry URL. */
    val destinationUrl: URI = entryUrl,
) {
    /** Opening a public page is independent of active profile capabilities. */
    val canOpen: Boolean get() = isEnabled || opensWithoutProfile
}

/** Canonical, registry-validated launch input. */
data class PortalLaunchTarget(
    val profileId: ProfileId,
    val entryUrl: URI,
)

sealed interface PortalOpenTarget {
    val entryUrl: URI
    val profileId: ProfileId?

    data class InApp(val launch: PortalLaunchTarget) : PortalOpenTarget {
        override val entryUrl: URI get() = launch.entryUrl
        override val profileId: ProfileId get() = launch.profileId
    }

    /** Normal browser session without a catalog binding; native consent still applies. */
    data class PublicWeb(override val entryUrl: URI) : PortalOpenTarget {
        override val profileId: ProfileId? get() = null
    }
}

data class PortalCatalogQuery(
    val searchText: String = "",
    val filter: PortalCatalogFilter = PortalCatalogFilter.ALL,
    val favoritePortalIds: Set<PortalId> = emptySet(),
    val recentPortalIds: List<PortalId> = emptyList(),
    val selectedRegion: PortalRegionCode? = null,
    val regionScope: PortalCatalogRegionScope = PortalCatalogRegionScope.ALL,
    val topic: CatalogTopic? = null,
    val verifiedOnly: Boolean = false,
)
