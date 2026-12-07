package dev.junta.firmamobile.browser

import java.net.URI

/**
 * Decides whether a cold IFEF deep link needs an entity-session warm-up.
 * The policy is deliberately narrow: all other URLs retain current behavior.
 */
object IfefSessionWarmup {
    const val IFEF_HOST = "sedeelectronica.ifef.es"
    const val WARMUP_URL = "https://sedeelectronica.ifef.es/"

    private const val PORTAL_PREFIX = "/portalCiudadano/"
    private const val ENTIDADES_PATH = "/portalCiudadano/portal/entidades.do"
    private const val HTTPS_PORT = 443

    fun shouldWarmUp(targetUrl: String, alreadyWarmed: Boolean): Boolean {
        val uri = runCatching { URI(targetUrl) }.getOrNull()
        val hasEntityContext = uri?.rawQuery
            ?.split('&')
            ?.any { parameter ->
                parameter.substringBefore('=').equals("ent_id", ignoreCase = true)
            } == true

        return !alreadyWarmed &&
            uri != null &&
            isPortalOrigin(uri) &&
            uri.path?.startsWith(PORTAL_PREFIX) == true &&
            uri.path != PORTAL_PREFIX &&
            uri.path != ENTIDADES_PATH &&
            !hasEntityContext
    }

    internal fun isWarmupChainUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return isPortalOrigin(uri) &&
            (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/" || uri.rawPath == ENTIDADES_PATH)
    }

    private fun isPortalOrigin(uri: URI): Boolean =
        uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(IFEF_HOST, ignoreCase = true) &&
            uri.rawUserInfo == null && (uri.port == -1 || uri.port == HTTPS_PORT)
}

/**
 * Coordinates one optional IFEF warm-up per browser session.
 *
 * The controller owns every navigation performed for the warm-up flow. The
 * root page may redirect to `entidades.do`; both starts advance the browser
 * epoch, so completion is identified by the pending warm-up state and the
 * resulting IFEF URL rather than by one fixed epoch. Timeout fails open by
 * loading the original target once, unless the warm-up was cancelled first.
 */
class IfefSessionWarmupController(
    private val scheduleTimeout: (() -> Unit) -> Unit,
    private val loadTarget: (String) -> Unit,
) {
    private class Attempt(val target: String, epoch: Long) {
        var lastStartedUrl: String? = null
        var lastStartedEpoch: Long = epoch
    }

    private var pending: Attempt? = null

    var warmed: Boolean = false
        private set

    fun startIfEligible(targetUrl: String, navigationEpoch: Long): Boolean {
        val eligible = pending == null && navigationEpoch.isUsablePortalEpoch() &&
            IfefSessionWarmup.shouldWarmUp(targetUrl, alreadyWarmed = warmed)
        if (eligible) {
            val attempt = Attempt(targetUrl, navigationEpoch)
            pending = attempt
            scheduleTimeout { complete(attempt) }
            loadTarget(IfefSessionWarmup.WARMUP_URL)
        }
        return eligible
    }

    fun onNavigationStarted(startedUrl: String, navigationEpoch: Long) {
        val active = pending ?: return
        if (navigationEpoch >= active.lastStartedEpoch) {
            if (navigationEpoch.isUsablePortalEpoch() && IfefSessionWarmup.isWarmupChainUrl(startedUrl)) {
                active.lastStartedUrl = startedUrl
                active.lastStartedEpoch = navigationEpoch
            } else {
                pending = null
            }
        }
    }

    fun onPageFinished(finishedUrl: String, navigationEpoch: Long) {
        val active = pending ?: return
        // BrowserScreen reports starts before advancing its epoch and finishes afterwards.
        if (finishedUrl == active.lastStartedUrl && navigationEpoch.isUsablePortalEpoch() &&
            navigationEpoch in active.lastStartedEpoch..(active.lastStartedEpoch + 1)
        ) {
            complete(active)
        }
    }

    private fun complete(attempt: Attempt) {
        if (pending !== attempt) return
        pending = null
        warmed = true
        loadTarget(attempt.target)
    }
}
