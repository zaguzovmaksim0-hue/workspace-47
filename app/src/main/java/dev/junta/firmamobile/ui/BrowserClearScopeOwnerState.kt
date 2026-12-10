package dev.junta.firmamobile.ui

import androidx.compose.runtime.saveable.listSaver
import dev.junta.firmamobile.R

private const val MAX_TCP_PORT = 65_535
private const val SAVED_REVIEW_FIELDS = 5
private const val FIELD_MODE = 0
private const val FIELD_HOST = 1
private const val FIELD_PORT = 2
private const val FIELD_ORIGIN_ONLY = 3
private const val FIELD_COOKIE_SESSION = 4

/**
 * Validated owner-level persistence for an open clear-data review dialog.
 * Restores the review across Activity recreation only when the live scope,
 * canonical origin (host + effective port), and options still match.
 */
internal data class BrowserClearScopeOwnerState(
    val mode: BrowserClearScopeMode,
    val originHost: String?,
    val originPort: Int?,
    val currentOriginOnly: Boolean,
    val cookieSessionEnabled: Boolean,
) {
    init {
        require((originHost == null) == (originPort == null)) {
            "originHost and originPort must both be set or both be null"
        }
        require(originHost == null || originHost.isNotBlank()) {
            "originHost must not be blank"
        }
        require(originPort == null || originPort in 1..MAX_TCP_PORT) {
            "originPort must be in 1..$MAX_TCP_PORT"
        }
        require(
            mode != BrowserClearScopeMode.ALL_DATA ||
                (originHost == null && originPort == null && !currentOriginOnly && !cookieSessionEnabled),
        ) {
            "ALL_DATA review must not carry origin or session-scoped flags"
        }
    }

    fun matches(currentUrl: String, clearCurrentOriginOnly: Boolean, cookieSessionEnabled: Boolean): Boolean {
        if (mode == BrowserClearScopeMode.ALL_DATA) return true
        val liveOrigin = mode.reviewOrigin(currentUrl)
        val sameOrigin = liveOrigin?.host == originHost && liveOrigin?.port == originPort
        val sameCookie = this.cookieSessionEnabled == cookieSessionEnabled
        val sameOriginOnly = mode != BrowserClearScopeMode.SESSION || this.currentOriginOnly == clearCurrentOriginOnly
        return sameOrigin && sameCookie && sameOriginOnly
    }

    fun options(): BrowserClearScopeOptions = when (mode) {
        BrowserClearScopeMode.CURRENT_SITE -> BrowserClearScopeOptions(
            consequenceOverride = if (cookieSessionEnabled) R.string.browser_cookie_clear_site_copy else null,
        )
        BrowserClearScopeMode.SESSION -> BrowserClearScopeOptions(
            currentOriginOnly = currentOriginOnly,
            consequenceOverride = if (cookieSessionEnabled) R.string.browser_cookie_clear_session_copy else null,
        )
        BrowserClearScopeMode.ALL_DATA -> BrowserClearScopeOptions()
    }

    companion object {
        fun forLiveScope(
            mode: BrowserClearScopeMode,
            currentUrl: String,
            clearCurrentOriginOnly: Boolean,
            cookieSessionEnabled: Boolean,
        ): BrowserClearScopeOwnerState {
            if (mode == BrowserClearScopeMode.ALL_DATA) {
                return BrowserClearScopeOwnerState(
                    mode = mode,
                    originHost = null,
                    originPort = null,
                    currentOriginOnly = false,
                    cookieSessionEnabled = false,
                )
            }
            val origin = mode.reviewOrigin(currentUrl)
            return BrowserClearScopeOwnerState(
                mode = mode,
                originHost = origin?.host,
                originPort = origin?.port,
                currentOriginOnly = mode == BrowserClearScopeMode.SESSION && clearCurrentOriginOnly,
                cookieSessionEnabled = cookieSessionEnabled,
            )
        }
    }
}

internal val BrowserClearScopeOwnerStateSaver = listSaver<BrowserClearScopeOwnerState?, Any>(
    save = { state ->
        if (state == null) {
            emptyList()
        } else {
            listOf(
                state.mode.name,
                state.originHost.orEmpty(),
                state.originPort ?: -1,
                state.currentOriginOnly,
                state.cookieSessionEnabled,
            )
        }
    },
    restore = { saved ->
        if (saved.size != SAVED_REVIEW_FIELDS) {
            null
        } else {
            val modeName = saved[FIELD_MODE] as? String
            val mode = BrowserClearScopeMode.entries.firstOrNull { it.name == modeName }
            val rawHost = saved[FIELD_HOST] as? String
            val rawPort = saved[FIELD_PORT] as? Int
            val originOnly = saved[FIELD_ORIGIN_ONLY] as? Boolean
            val cookieSession = saved[FIELD_COOKIE_SESSION] as? Boolean
            val host = rawHost?.takeIf { it.isNotBlank() }
            val port = rawPort?.takeIf { it in 1..MAX_TCP_PORT }
            val hasMismatchedOrigin = (host == null) != (port == null)
            val hasScopedData = host != null || originOnly == true || cookieSession == true
            if (mode == null || originOnly == null || cookieSession == null) {
                null
            } else if (hasMismatchedOrigin || (mode == BrowserClearScopeMode.ALL_DATA && hasScopedData)) {
                null
            } else {
                BrowserClearScopeOwnerState(mode, host, port, originOnly, cookieSession)
            }
        }
    },
)
