package dev.junta.firmamobile.network

import android.net.Uri
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.Capability
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.util.Collections
import java.util.Locale

data class TrustedOrigin(
    val scheme: String,
    val host: String,
    val port: Int,
) {
    val serialized: String
        get() = if (scheme == HTTPS_SCHEME && port == HTTPS_PORT) {
            "$scheme://$host"
        } else {
            "$scheme://$host:$port"
        }

    private companion object {
        const val HTTPS_SCHEME = "https"
        const val HTTPS_PORT = 443
    }
}

object JuntaOriginPolicy {
    const val START_URL =
        "https://www.juntadeandalucia.es/empleoformacionytrabajoautonomo/ovorion/auth/signInAutcertjs"

    // The verified-only setting may be installed after an early origin lookup. Never
    // reuse the broader registry's host set for an active restricted registry.
    private var hostSnapshot: Pair<SiteProfileRegistry, Set<String>>? = null

    val allowedHosts: Set<String>
        get() = hostsFor(BuiltInSiteProfiles.runtimeRegistry)

    @Synchronized
    internal fun hostsFor(registry: SiteProfileRegistry): Set<String> {
        hostSnapshot?.let { (owner, hosts) -> if (owner === registry) return hosts }
        val hosts = BuiltInSiteProfiles.catalog.profiles.asSequence()
            .mapNotNull { registry.profile(it.profileId) }
            .flatMap { profile ->
                (profile.initiatorOrigins + profile.redirectOrigins + profile.trustedBrowseOrigins +
                    profile.clientAuthPolicy?.requestOrigins.orEmpty()).asSequence()
            }
            .mapTo(linkedSetOf()) { it.host }
            .let(Collections::unmodifiableSet)
        hostSnapshot = registry to hosts
        return hosts
    }

    fun browserOrigins(profileId: ProfileId): Set<ExactOrigin> {
        val profile = BuiltInSiteProfiles.runtimeRegistry.profile(profileId) ?: return emptySet()
        return profile.initiatorOrigins + profile.redirectOrigins + profile.trustedBrowseOrigins
    }

    fun browserAllowedHosts(profileId: ProfileId): Set<String> =
        browserOrigins(profileId).mapTo(linkedSetOf()) { it.host }

    fun webMessageOriginRules(profileId: ProfileId): Set<String> {
        val profile = BuiltInSiteProfiles.runtimeRegistry.profile(profileId) ?: return emptySet()
        val exposesNativeBridge = profile.capabilities.any { capability ->
            capability == Capability.SIGN ||
                capability == Capability.SELECT_CERTIFICATE ||
                capability == Capability.AFIRMA_URI
        }
        if (profile.profileId.value == EUSKADI_CLIENT_AUTH_PROFILE_ID &&
            profile.capabilities == setOf(Capability.CLIENT_TLS_AUTH) &&
            profile.redirectOrigins == setOf(ExactOrigin.parse(EUSKADI_CLIENT_AUTH_SOURCE_ORIGIN))
        ) {
            return setOf(EUSKADI_CLIENT_AUTH_SOURCE_ORIGIN)
        }
        if (!exposesNativeBridge) return emptySet()
        return profile.initiatorOrigins.mapTo(linkedSetOf()) { it.serialized }
    }

    fun isAllowed(uri: Uri): Boolean = originFor(uri) != null

    fun isAllowed(uri: Uri, profileId: ProfileId): Boolean =
        originFor(uri, profileId) != null

    fun isAllowed(origin: TrustedOrigin): Boolean =
        origin.scheme.equals(HTTPS_SCHEME, ignoreCase = true) &&
            origin.port == HTTPS_PORT &&
            normalizeHost(origin.host) in allowedHosts

    fun originFor(uri: Uri): TrustedOrigin? {
        val origin = canonicalOrigin(uri) ?: return null
        return origin.takeIf { it.host in allowedHosts }
    }

    fun originFor(uri: Uri, profileId: ProfileId): TrustedOrigin? {
        val origin = canonicalOrigin(uri) ?: return null
        val exact = ExactOrigin.fromTrusted(origin) ?: return null
        return origin.takeIf { exact in browserOrigins(profileId) }
    }

    fun signingOriginFor(uri: Uri, profileId: ProfileId): TrustedOrigin? {
        val profile = BuiltInSiteProfiles.runtimeRegistry.profile(profileId) ?: return null
        val exposesSigningProtocol = profile.capabilities.any { capability ->
            capability == Capability.SIGN ||
                capability == Capability.SELECT_CERTIFICATE ||
                capability == Capability.AFIRMA_URI
        }
        if (!exposesSigningProtocol) return null
        val origin = canonicalOrigin(uri) ?: return null
        val exact = ExactOrigin.fromTrusted(origin) ?: return null
        return origin.takeIf { exact in profile.initiatorOrigins }
    }

    private fun canonicalOrigin(uri: Uri): TrustedOrigin? {
        if (uri.isOpaque || !uri.scheme.equals(HTTPS_SCHEME, ignoreCase = true)) return null
        val host = hostFromHttpsAuthority(uri.encodedAuthority ?: return null) ?: return null
        return TrustedOrigin(HTTPS_SCHEME, host, HTTPS_PORT)
    }

    // Only the literal authority is parsed: Android Uri getters may report -1 both for
    // an omitted port and for an invalid explicit port. Never promote the latter to 443.
    internal fun hostFromHttpsAuthority(authority: String): String? {
        val port = authority.substringAfter(':', HTTPS_PORT.toString())
        if (port.trimStart('0') != HTTPS_PORT.toString()) return null
        val encoded = authority.substringBefore(':')
        val host = if ('%' in encoded) decodeHost(encoded) else encoded
        return host?.let(::normalizeHost)
    }

    private fun decodeHost(encoded: String): String? = try {
        val uri = URI("https://$encoded")
        uri.authority?.takeIf { uri.rawAuthority == encoded }
    } catch (_: URISyntaxException) {
        null
    }

    private fun normalizeHost(host: String): String? {
        if (host.isEmpty() || host.any { Character.getType(it) == Character.FORMAT.toInt() }) return null
        return try {
            IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private const val HTTPS_SCHEME = "https"
    private const val HTTPS_PORT = 443
    private const val EUSKADI_CLIENT_AUTH_PROFILE_ID = "euskadi-sede-electronica"
    private const val EUSKADI_CLIENT_AUTH_SOURCE_ORIGIN = "https://eidas.izenpe.com"
}
