package dev.junta.firmamobile.sessionwatch

import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.util.Locale

/**
 * Exact entry and sign-in origins from the public catalog and SiteProfileCatalogParser.
 * This is a timing namespace, not a trust decision. The shared Administraciones Públicas
 * origin also serves Extranjería; do not infer the particular procedure from the host.
 */
internal enum class SessionPortal(private val host: String) {
    AEAT("sede.agenciatributaria.gob.es"),
    AEAT_ACCESS("www1.agenciatributaria.gob.es"),
    SOCIAL_SECURITY("sede.seg-social.gob.es"),
    IMPORTASS("portal.seg-social.gob.es"),
    CLAVE("clave.gob.es"),
    CLAVE_GATEWAY("pasarela.clave.gob.es"),
    CLAVE_IDENTITY("pasarela-ident.clave.gob.es"),
    DGT("sede.dgt.gob.es"),
    ADMINISTRACIONES_PUBLICAS("sede.administracionespublicas.gob.es"),
    ;

    companion object {
        /** Discard the URL, including any path, query and fragment, at this boundary. */
        fun fromPage(pageUrl: String): SessionPortal? {
            val host = PublicBrowserAddress.parse(pageUrl)?.host?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.host == host }
        }
    }
}

/** Local callback identity. Never pass a server session ID, a token or the cookie value. */
internal class SessionKey(val portal: SessionPortal)

internal enum class SessionPhase { UNKNOWN, ACTIVE, WARNING_SOON, CRITICAL, EXPIRED }

internal enum class SessionBasis {
    NO_ESTIMATE, ABSOLUTE, IDLE, COOKIE, PORTAL_ENDED, INVALID_EVIDENCE, CLOCK_DISCONTINUITY,
}

/** UI lead times, not assumptions about any portal's session length. */
internal data class WarningWindow(val soonMs: Long = 120_000, val criticalMs: Long = 30_000) {
    init {
        require(criticalMs > 0 && soonMs > criticalMs)
    }

    fun phase(remainingMs: Long?): SessionPhase = when {
        remainingMs == null -> SessionPhase.UNKNOWN
        remainingMs == 0L -> SessionPhase.EXPIRED
        remainingMs <= criticalMs -> SessionPhase.CRITICAL
        remainingMs <= soonMs -> SessionPhase.WARNING_SOON
        else -> SessionPhase.ACTIVE
    }
}

/**
 * Lifetime metadata for the known session cookie only. Never derive it from the
 * Cookie request header, which does not carry lifetime attributes. No names or values.
 * RFC 6265 §§5.2.2, 5.3: Max-Age has priority. Convert Expires once on receipt using
 * a corresponding wall-clock sample, not on a later tick when civil time may jump.
 */
internal data class CookieLifetime(
    val maxAgeSeconds: Long? = null,
    val expiresAtEpochMs: Long? = null,
    val receivedEpochMs: Long? = null,
) {
    internal val hasExpiry: Boolean get() = maxAgeSeconds != null || expiresAtEpochMs != null

    internal fun durationMs(): Long? = when {
        maxAgeSeconds != null -> maxAgeSeconds.coerceAtLeast(0)
            .takeIf { it <= Long.MAX_VALUE / SECOND_MS }?.times(SECOND_MS)
        expiresAtEpochMs == null || receivedEpochMs == null || receivedEpochMs < 0 -> null
        expiresAtEpochMs <= receivedEpochMs -> 0L
        else -> expiresAtEpochMs - receivedEpochMs
    }

    private companion object {
        const val SECOND_MS = 1_000L
    }
}

/**
 * Supply only known timing evidence for this login, sampled at authentication.
 * Null means unavailable; do not apply a guessed TTL to a whole agency.
 */
internal data class SessionLimits(
    val idleTimeoutMs: Long? = null,
    val absoluteRemainingMs: Long? = null,
    val cookie: CookieLifetime? = null,
)

internal sealed interface SessionEvent {
    data object Tick : SessionEvent
    data object Pause : SessionEvent
    data object Resume : SessionEvent

    /** Only explicit end-of-session evidence, never a generic error, cookie TTL or navigation. */
    data object PortalEnded : SessionEvent

    /** Activity known to renew the portal's idle timer, not local scrolling or form edits. */
    data class AcknowledgedActivity(val observedAtMs: Long) : SessionEvent

    /** An explicit new issue for the same session cookie, not a second read of stored metadata. */
    data class CookieReissued(val observedAtMs: Long, val lifetime: CookieLifetime) : SessionEvent
}
